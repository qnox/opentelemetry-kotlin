/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.Logger
import me.qnox.opentelemetry.kotlin.Meter
import me.qnox.opentelemetry.kotlin.Tracer
import me.qnox.opentelemetry.kotlin.spi.LogEngine
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngines
import kotlin.concurrent.Volatile
import kotlin.time.Duration

/** The [TelemetrySdk]: one engine for each scope and signal, and the [Exports] of all of them. */
internal class SdkTelemetry(
    config: TelemetryConfig = TelemetryConfig(),
) : TelemetrySdk,
    TelemetryEngines {
    private val context = SdkContext(config)
    val losses: Losses get() = context.losses
    val spans = RecordSource { spanCollectors }
    val logs = RecordSource { logCollectors }
    private val exports = Exports(config, context, this)
    private val lock = SpinLock()

    @Volatile private var meters = emptyList<Recorder<SdkMetricEngine, Meter>>()

    @Volatile private var loggers = emptyList<Recorder<SdkLogEngine, Logger>>()

    @Volatile private var tracers = emptyList<Recorder<SdkSpanEngine, Tracer>>()

    @Volatile private var logCollectors = emptyList<RecordCollector>()

    @Volatile private var spanCollectors = emptyList<RecordCollector>()

    override fun meter(
        name: String,
        version: String?,
    ): Meter = meterOf(Scope(name, version)).handle

    override fun logger(
        name: String,
        version: String?,
    ): Logger = loggerOf(Scope(name, version)).handle

    override fun tracer(
        name: String,
        version: String?,
    ): Tracer = tracerOf(Scope(name, version)).handle

    override fun metrics(scope: ScopeDescription): MetricEngine = meterOf(scope.encodable()).engine

    override fun logs(scope: ScopeDescription): LogEngine = loggerOf(scope.encodable()).engine

    override fun spans(scope: ScopeDescription): SpanEngine = tracerOf(scope.encodable()).engine

    private fun meterOf(scope: Scope): Recorder<SdkMetricEngine, Meter> =
        lock.withLock {
            meters.firstOrNull { it.scope.isSame(scope) }
                ?: SdkMetricEngine(scope, context, context.losses).let { Recorder(scope, it, Meter(it)) }.also { meters = meters + it }
        }

    private fun loggerOf(scope: Scope): Recorder<SdkLogEngine, Logger> =
        lock.withLock {
            loggers.firstOrNull { it.scope.isSame(scope) }
                ?: SdkLogEngine(scope, context).let { Recorder(scope, it, Logger(it)) }.also {
                    loggers = loggers + it
                    logCollectors = logCollectors + it.engine.collector
                }
        }

    private fun tracerOf(scope: Scope): Recorder<SdkSpanEngine, Tracer> =
        lock.withLock {
            tracers.firstOrNull { it.scope.isSame(scope) }
                ?: SdkSpanEngine(scope, context).let { Recorder(scope, it, Tracer(it)) }.also {
                    tracers = tracers + it
                    spanCollectors = spanCollectors + it.engine.collector
                }
        }

    override suspend fun export() = exports.export()

    override val nextExportIn: Duration get() = exports.nextIn()

    override fun onBufferPressure(listener: () -> Unit) {
        context.onPressure = listener
    }

    override suspend fun flush(): Boolean = exports.flush()

    override suspend fun shutdown(): Boolean {
        context.isClosed = true
        return flush()
    }

    /** Appends an OTLP metrics request. One thread at a time may call this. */
    fun collectMetrics(
        writer: ProtobufWriter,
        now: Long = context.clock.epochNanos(),
    ) {
        val meters = meters
        for (i in meters.indices) meters[i].engine.collect(now, writer)
        context.ownEngine.collect(now, writer)
    }
}

/** What records for one scope, and the handle that callers get. */
private class Recorder<E, H>(
    val scope: Scope,
    val engine: E,
    val handle: H,
)

private fun ScopeDescription.encodable(): Scope =
    Scope(name, version, schemaUrl, AttributeBuffer().also { buffer -> attributes?.invoke(buffer) })
