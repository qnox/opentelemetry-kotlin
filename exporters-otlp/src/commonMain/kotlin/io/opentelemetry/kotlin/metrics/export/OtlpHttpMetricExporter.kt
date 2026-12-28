// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.metrics.export

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.OtlpClient
import io.opentelemetry.kotlin.export.TelemetryExporter
import io.opentelemetry.kotlin.export.toExportResult
import io.opentelemetry.kotlin.ioDispatcher
import io.opentelemetry.kotlin.metrics.data.AggregationTemporality
import io.opentelemetry.kotlin.metrics.data.MetricData
import io.opentelemetry.kotlin.metrics.instrument.InstrumentKind
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

@OptIn(ExperimentalApi::class)
internal class OtlpHttpMetricExporter(
    private val otlpClient: OtlpClient,
    private val temporalityPreference: OtlpMetricTemporalityPreference,
    private val defaultHistogramAggregation: OtlpDefaultHistogramAggregation,
    initialDelayMs: Long,
    maxAttemptIntervalMs: Long,
    maxAttempts: Int,
    sdkErrorHandler: SdkErrorHandler,
    coroutineContext: CoroutineContext = ioDispatcher,
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : MetricExporter, Exporter {

    private val exporter = TelemetryExporter(
        initialDelayMs,
        maxAttemptIntervalMs,
        maxAttempts,
        sdkErrorHandler,
        coroutineContext,
        timeSource,
    ) {
        otlpClient.exportMetrics(it)
    }

    override suspend fun export(telemetry: List<MetricData>): OperationResultCode =
        exporter.export(telemetry)

    /** Sends a request that the SDK's engine encoded. The engine repeats it when that can help, so this tries only once. */
    override suspend fun export(batch: Batch): ExportResult =
        otlpClient.exportEncodedMetrics(batch.bytes.copyOf(batch.length)).toExportResult(batch)

    override suspend fun forceFlush(): OperationResultCode = exporter.forceFlush()

    override suspend fun shutdown(): OperationResultCode = try {
        exporter.shutdown()
    } finally {
        otlpClient.release()
    }

    override fun aggregationTemporality(instrumentKind: InstrumentKind): AggregationTemporality =
        temporalityPreference.aggregationTemporality(instrumentKind)

    override fun defaultAggregation(instrumentKind: InstrumentKind): DefaultAggregation =
        when (instrumentKind) {
            InstrumentKind.HISTOGRAM -> when (defaultHistogramAggregation) {
                OtlpDefaultHistogramAggregation.EXPLICIT_BUCKET_HISTOGRAM ->
                    DefaultAggregation.EXPLICIT_BUCKET_HISTOGRAM
                OtlpDefaultHistogramAggregation.BASE2_EXPONENTIAL_BUCKET_HISTOGRAM ->
                    DefaultAggregation.BASE2_EXPONENTIAL_BUCKET_HISTOGRAM
            }
            InstrumentKind.COUNTER,
            InstrumentKind.UP_DOWN_COUNTER,
            InstrumentKind.GAUGE,
            InstrumentKind.OBSERVABLE_COUNTER,
            InstrumentKind.OBSERVABLE_UP_DOWN_COUNTER,
            InstrumentKind.OBSERVABLE_GAUGE,
            -> DefaultAggregation.DEFAULT
        }
}
