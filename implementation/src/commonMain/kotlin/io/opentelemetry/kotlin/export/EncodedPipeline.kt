/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.attributes.fill
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.guardOrDefault
import io.opentelemetry.kotlin.resource.Resource
import kotlinx.coroutines.withTimeoutOrNull
import me.qnox.opentelemetry.kotlin.Severity
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Limits
import me.qnox.opentelemetry.kotlin.sdk.Sampler
import me.qnox.opentelemetry.kotlin.sdk.Signal
import me.qnox.opentelemetry.kotlin.sdk.TelemetryConfig
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.BatchingProcessor
import me.qnox.opentelemetry.kotlin.spi.LogEngine
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import kotlin.time.Duration.Companion.days
import me.qnox.opentelemetry.kotlin.sdk.Clock as EngineClock

/**
 * Encodes the spans or log records of one provider in the call that completes them, and sends them as the batch
 * processor of the provider would. The engine counts bytes instead of records, so the number of records is converted:
 * the default queue of 2048 becomes 4 MiB, and the default batch of 512 becomes 512 KiB.
 */
internal class EncodedPipeline private constructor(
    private val sdk: TelemetrySdk,
    exports: ExportLoop,
) : TelemetryCloseable by exports {

    fun spans(library: InstrumentationScopeInfo): SpanEngine = sdk.engines.spans(library.description())

    fun logs(library: InstrumentationScopeInfo): LogEngine = sdk.engines.logs(library.description())

    /** What the pipelines of both signals need from their provider. */
    class Settings(
        val resource: Resource,
        val clock: Clock,
        val sdkErrorHandler: SdkErrorHandler,
        /** Counts what is lost. */
        val metrics: TelemetrySdk?,
        val limits: Limits.() -> Unit,
        /** Null when the engine is not to decide about sampling. */
        val sampler: Sampler? = null,
    ) {
        private val engineClock = clock.guarded(sdkErrorHandler)

        /** An SDK that records as these settings say, and exports as [exports] says. */
        fun sdk(exports: TelemetryConfig.() -> Unit): TelemetrySdk = TelemetrySdk {
            resource(resource.schemaUrl) { fill(resource.attributes) }
            clock = engineClock
            this@Settings.sampler?.let { sampler = it }
            // Each logger has a minimum of its own.
            minimumSeverity = Severity.Trace
            limits.apply(this@Settings.limits)
            exports()
        }
    }

    companion object {
        /** Null when [processor] needs more than encoded batches. */
        fun create(processor: TelemetryCloseable?, signal: Signal, settings: Settings): EncodedPipeline? {
            val batches = (processor as? BatchingProcessor)?.encodedBatches ?: return null
            val exporter = EngineExporter(processor, batches.exporter.maxConcurrentBatches) { batch ->
                when (batch.signal) {
                    signal -> withTimeoutOrNull(batches.exportTimeout) { batches.exporter.export(batch) } ?: ExportResult.Retry
                    // Without [Settings.metrics] these count what is lost, and nobody wants them.
                    else -> ExportResult.Sent
                }
            }
            val sdk = settings.sdk {
                limits.bufferedBytesPerSignal = bytes(batches.queueSize, QUEUED_BYTES_PER_RECORD)
                limits.batchBytes = bytes(batches.batchSize, SENT_BYTES_PER_RECORD)
                batchDelay = batches.delay
                // This SDK gets no metrics, so it need not wake up for them.
                metricInterval = NEVER
                settings.metrics?.let(::reportLossesTo)
                export(exporter)
            }
            return EncodedPipeline(sdk, ExportLoop(signal.name, sdk, listOf(exporter), settings.sdkErrorHandler))
        }

        private fun bytes(records: Int, bytesPerRecord: Int): Int =
            (records.toLong() * bytesPerRecord).coerceIn(SMALLEST_BUFFER, LARGEST_BUFFER).toInt()

        private const val QUEUED_BYTES_PER_RECORD = 2048
        private const val SENT_BYTES_PER_RECORD = 1024
        private const val SMALLEST_BUFFER = 64L shl 10
        private const val LARGEST_BUFFER = 1L shl 30
        private val NEVER = 10_000.days
    }
}

/** This scope for the engine. */
internal fun InstrumentationScopeInfo.description() =
    ScopeDescription(name, version, schemaUrl) { fill(attributes) }

/** This clock for the engine. When it throws, the time is unknown, but the telemetry is kept. */
internal fun Clock.guarded(sdkErrorHandler: SdkErrorHandler): EngineClock =
    EngineClock { sdkErrorHandler.guardOrDefault(0L, "Clock.now failed") { now() } }
