// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.logging

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.NoopOpenTelemetry
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.behavior.AttributeLimitsBehavior
import io.opentelemetry.kotlin.behavior.logging.LogRecordLimitsBehavior
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.guardOrDefault
import io.opentelemetry.kotlin.error.reportError
import io.opentelemetry.kotlin.error.sdkGuardOrDefault
import io.opentelemetry.kotlin.error.sdkGuardOrDefaultSuspend
import io.opentelemetry.kotlin.export.BatchTelemetryDefaults
import io.opentelemetry.kotlin.export.CompositeTelemetryCloseable
import io.opentelemetry.kotlin.export.MutableShutdownState
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.TelemetryCloseable
import io.opentelemetry.kotlin.export.runWithTimeout
import io.opentelemetry.kotlin.init.config.LoggingConfig
import io.opentelemetry.kotlin.provider.ApiProviderImpl
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.spi.BatchingProcessor

internal class LoggerProviderImpl(
    private val clock: Clock,
    loggingConfig: LoggingConfig,
    private val attributeLimits: AttributeLimitsBehavior,
    private val logRecordLimits: LogRecordLimitsBehavior,
    metrics: TelemetrySdk? = null,
) : LoggerProvider, TelemetryCloseable {

    private val sdkErrorHandler = loggingConfig.sdkErrorHandler
    private val shutdownState: MutableShutdownState = MutableShutdownState()

    /** Null when the processor needs more than encoded batches. */
    private val pipeline: LogPipeline? = (loggingConfig.processor as? BatchingProcessor)?.encodedBatches?.let {
        LogPipeline.create(it, loggingConfig, clock, logRecordLimits, metrics)
    }
    private val closeable: TelemetryCloseable = pipeline ?: CompositeTelemetryCloseable(
        loggingConfig.processor?.let { listOf(it) } ?: emptyList(),
        sdkErrorHandler,
    )
    private val noopLogger = NoopOpenTelemetry.loggerProvider.getLogger("")
    private val defaultLoggerConfig = LoggerConfigImpl()

    private val apiProvider by lazy {
        ApiProviderImpl { key ->
            if (loggingConfig.processor == null) {
                return@ApiProviderImpl noopLogger
            }
            // A throwing configurator falls back to the default config, so the logger is still
            // cached and the configurator does not run again for this scope.
            val loggerConfig = sdkErrorHandler.guardOrDefault(
                defaultLoggerConfig,
                "Failed to compute logger config, using default",
            ) {
                loggingConfig.loggerConfigurator.loggerConfig(key)
            }
            if (!loggerConfig.enabled) {
                noopLogger
            } else {
                LoggerImpl(
                    clock,
                    loggingConfig.processor,
                    key,
                    loggingConfig.resource,
                    logRecordLimits,
                    shutdownState,
                    loggerConfig,
                    loggingConfig.sdkErrorHandler,
                    pipeline?.engineOf(key),
                )
            }
        }
    }

    override fun getLogger(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?
    ): Logger =
        sdkErrorHandler.sdkGuardOrDefault(noopLogger, "LoggerProvider.getLogger failed") {
            shutdownState.ifActiveOrElse(noopLogger) {
                if (name.isEmpty()) {
                    sdkErrorHandler.reportError(
                        SdkError.ApiMisuse(
                            api = "LoggerProvider.getLogger",
                            message = "Logger requested without instrumentation scope name",
                            severity = SdkErrorSeverity.WARNING,
                        )
                    )
                }
                val key = apiProvider.createInstrumentationScopeInfo(
                    name,
                    version,
                    schemaUrl,
                    attributes,
                    attributeLimits,
                )
                apiProvider.getOrCreate(key)
            }
        }

    override suspend fun forceFlush(): OperationResultCode =
        sdkErrorHandler.sdkGuardOrDefaultSuspend(OperationResultCode.Failure, "LoggerProvider.forceFlush failed") {
            runWithTimeout(BatchTelemetryDefaults.FORCE_FLUSH_TIMEOUT_MS, closeable::forceFlush)
        }

    override suspend fun shutdown(): OperationResultCode =
        sdkErrorHandler.sdkGuardOrDefaultSuspend(OperationResultCode.Failure, "LoggerProvider.shutdown failed") {
            shutdownState.shutdown(BatchTelemetryDefaults.SHUTDOWN_TIMEOUT_MS, closeable::shutdown)
        }
}
