// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.tracing.export

import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.export.BatchTelemetryConfig
import io.opentelemetry.kotlin.export.BatchTelemetryDefaults
import io.opentelemetry.kotlin.export.BatchTelemetryProcessor
import io.opentelemetry.kotlin.export.MutableShutdownState
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.and
import io.opentelemetry.kotlin.export.encodedBatches
import io.opentelemetry.kotlin.export.guardExporterCode
import io.opentelemetry.kotlin.ioDispatcher
import io.opentelemetry.kotlin.tracing.model.ReadWriteSpan
import io.opentelemetry.kotlin.tracing.model.ReadableSpan
import kotlinx.coroutines.CoroutineDispatcher
import me.qnox.opentelemetry.kotlin.spi.BatchingProcessor
import me.qnox.opentelemetry.kotlin.spi.EncodedBatches
import kotlin.time.Duration

internal class BatchSpanProcessorImpl(
    private val exporter: SpanExporter,
    maxQueueSize: Int,
    scheduleDelay: Duration,
    exportTimeout: Duration,
    maxExportBatchSize: Int,
    private val sdkErrorHandler: SdkErrorHandler,
    dispatcher: CoroutineDispatcher = ioDispatcher,
) : SpanProcessor, BatchingProcessor {

    private val shutdownState: MutableShutdownState = MutableShutdownState()
    private val config = BatchTelemetryConfig(
        maxQueueSize = maxQueueSize,
        scheduleDelay = scheduleDelay,
        exportTimeout = exportTimeout,
        maxExportBatchSize = maxExportBatchSize,
        sdkErrorHandler = sdkErrorHandler,
    )
    override val encodedBatches: EncodedBatches? = config.encodedBatches(exporter)
    private val processor =
        BatchTelemetryProcessor(
            config = config,
            dispatcher = dispatcher,
            flushAction = exporter::forceFlush,
            exportAction = exporter::export,
        )

    override fun onEnd(span: ReadableSpan) {
        if (!span.spanContext.traceFlags.isSampled) {
            return
        }
        shutdownState.execute { processor.processTelemetry(span) }
    }

    override fun isStartRequired(): Boolean = false
    override fun isEndRequired(): Boolean = true
    override fun isOnEndingRequired(): Boolean = false

    override fun onStart(
        span: ReadWriteSpan,
        parentContext: Context
    ) {
    }

    override fun onEnding(span: ReadWriteSpan) {
    }

    override suspend fun forceFlush(): OperationResultCode = processor.forceFlush()

    override suspend fun shutdown(): OperationResultCode =
        shutdownState.shutdown(BatchTelemetryDefaults.SHUTDOWN_TIMEOUT_MS) {
            processor.shutdown() and sdkErrorHandler.guardExporterCode("Exporter shutdown failed") {
                exporter.shutdown()
            }
        }
}
