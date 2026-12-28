// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.logging.export

import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.OtlpClient
import io.opentelemetry.kotlin.export.TelemetryExporter
import io.opentelemetry.kotlin.export.toExportResult
import io.opentelemetry.kotlin.ioDispatcher
import io.opentelemetry.kotlin.logging.data.LogRecordData
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import kotlin.coroutines.CoroutineContext
import kotlin.time.TimeSource

internal class OtlpHttpLogRecordExporter(
    private val otlpClient: OtlpClient,
    private val maxConcurrentRequests: Int,
    initialDelayMs: Long,
    maxAttemptIntervalMs: Long,
    maxAttempts: Int,
    sdkErrorHandler: SdkErrorHandler,
    coroutineContext: CoroutineContext = ioDispatcher,
    timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : LogRecordExporter, Exporter {

    private val exporter = TelemetryExporter(
        initialDelayMs,
        maxAttemptIntervalMs,
        maxAttempts,
        sdkErrorHandler,
        coroutineContext,
        timeSource,
        workerCount = maxConcurrentRequests,
    ) {
        otlpClient.exportLogs(it)
    }

    override suspend fun export(telemetry: List<LogRecordData>): OperationResultCode {
        return exporter.export(telemetry)
    }

    override val maxConcurrentBatches: Int get() = maxConcurrentRequests

    /** Sends a request that the SDK's engine encoded. The engine repeats it when that can help, so this tries only once. */
    override suspend fun export(batch: Batch): ExportResult =
        otlpClient.exportEncodedLogs(batch.bytes.copyOf(batch.length)).toExportResult(batch)

    override suspend fun forceFlush(): OperationResultCode = exporter.forceFlush()

    override suspend fun shutdown(): OperationResultCode = try {
        exporter.shutdown()
    } finally {
        otlpClient.release()
    }
}
