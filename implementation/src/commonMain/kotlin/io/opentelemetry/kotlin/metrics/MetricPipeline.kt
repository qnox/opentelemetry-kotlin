/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.metrics

import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.error.sdkGuardOrDefaultSuspend
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.TelemetryCloseable
import io.opentelemetry.kotlin.export.telemetryExceptionHandler
import io.opentelemetry.kotlin.init.config.MetricsConfig
import io.opentelemetry.kotlin.ioDispatcher
import io.opentelemetry.kotlin.metrics.export.MetricReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import me.qnox.opentelemetry.kotlin.sdk.Clock
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds

/** Records the metrics of one meter provider and sends them to its exporters at their intervals. */
internal class MetricPipeline(
    private val config: MetricsConfig,
) : TelemetryCloseable {
    private val readers = config.exports.map { MetricReader(it, config) }
    private val sdk = TelemetrySdk {
        resource(config.resource.schemaUrl) { fill(config.resource.attributes) }
        clock = Clock { config.clock.now() }
        limits.attributesPerMeasurement = ATTRIBUTES_PER_MEASUREMENT
        // This SDK gets no spans or logs, so it need not wake up for them.
        batchDelay = NEVER
        readers.forEach { exportMetrics(it.interval, it) }
    }
    private val scope = CoroutineScope(
        SupervisorJob() + ioDispatcher + telemetryExceptionHandler("Metric export", config.sdkErrorHandler)
    )
    private val exports: Job? = if (readers.isEmpty()) null else scope.launch { exportPeriodically() }

    fun engineOf(library: InstrumentationScopeInfo): MetricEngine = sdk.engines.metrics(
        ScopeDescription(library.name, library.version, library.schemaUrl) { fill(library.attributes) }
    )

    private suspend fun CoroutineScope.exportPeriodically() {
        while (isActive) {
            delay(sdk.nextExportIn.coerceAtLeast(SHORTEST_PAUSE))
            config.sdkErrorHandler.sdkGuardOrDefaultSuspend(Unit, "Metric export failed") { sdk.export() }
        }
    }

    override suspend fun forceFlush(): OperationResultCode {
        if (!scope.isActive || readers.isEmpty()) {
            return OperationResultCode.Success
        }
        sdk.flush()
        return readers.map { it.forceFlush() }.combined()
    }

    /** Goes on in the background when the caller stops waiting, so that the exporters are always shut down. */
    override suspend fun shutdown(): OperationResultCode {
        if (readers.isEmpty()) {
            sdk.shutdown()
            scope.cancel()
            return OperationResultCode.Success
        }
        val result = scope.async {
            sdk.shutdown()
            exports?.cancelAndJoin()
            readers.map { it.shutdown() }.combined()
        }
        result.invokeOnCompletion { scope.cancel() }
        return result.await()
    }

    private fun List<OperationResultCode>.combined(): OperationResultCode =
        firstOrNull { it != OperationResultCode.Success } ?: OperationResultCode.Success

    private companion object {
        /** The specification exempts measurements from the attribute limits. This bounds their memory. */
        const val ATTRIBUTES_PER_MEASUREMENT = 128
        val NEVER = 10_000.days
        val SHORTEST_PAUSE = 1.milliseconds
    }
}
