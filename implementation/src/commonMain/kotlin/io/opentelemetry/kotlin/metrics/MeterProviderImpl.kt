// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.metrics

import io.opentelemetry.kotlin.NoopOpenTelemetry
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.behavior.AttributeLimitsBehavior
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.reportError
import io.opentelemetry.kotlin.error.sdkGuardOrDefault
import io.opentelemetry.kotlin.error.sdkGuardOrDefaultSuspend
import io.opentelemetry.kotlin.export.BatchTelemetryDefaults
import io.opentelemetry.kotlin.export.MutableShutdownState
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.TelemetryCloseable
import io.opentelemetry.kotlin.export.runWithTimeout
import io.opentelemetry.kotlin.init.config.MetricsConfig
import io.opentelemetry.kotlin.provider.ApiProviderImpl
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk

internal class MeterProviderImpl(
    metricsConfig: MetricsConfig,
    private val attributeLimits: AttributeLimitsBehavior,
) : MeterProvider, TelemetryCloseable {

    private val sdkErrorHandler = metricsConfig.sdkErrorHandler
    private val shutdownState: MutableShutdownState = MutableShutdownState()
    private val pipeline = MetricPipeline(metricsConfig)

    /** The SDK that the other signals report their losses to. */
    val sdk: TelemetrySdk get() = pipeline.sdk
    private val closeable: TelemetryCloseable = pipeline
    private val noopMeter = NoopOpenTelemetry.meterProvider.getMeter("")

    private val apiProvider by lazy {
        ApiProviderImpl<Meter> { key ->
            MeterImpl(
                instrumentationScopeInfo = key,
                resource = metricsConfig.resource,
                sdkErrorHandler = sdkErrorHandler,
                engine = pipeline.engineOf(key),
            )
        }
    }

    override fun getMeter(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?,
    ): Meter =
        sdkErrorHandler.sdkGuardOrDefault(noopMeter, "MeterProvider.getMeter failed") {
            shutdownState.ifActiveOrElse(noopMeter) {
                if (name.isEmpty()) {
                    sdkErrorHandler.reportError(
                        SdkError.ApiMisuse(
                            api = "MeterProvider.getMeter",
                            message = "Meter requested without instrumentation scope name",
                            severity = SdkErrorSeverity.WARNING,
                        )
                    )
                }
                val key = apiProvider.createInstrumentationScopeInfo(
                    name,
                    version,
                    schemaUrl,
                    attributes,
                    attributeLimits
                )
                apiProvider.getOrCreate(key)
            }
        }

    override suspend fun forceFlush(): OperationResultCode =
        sdkErrorHandler.sdkGuardOrDefaultSuspend(OperationResultCode.Failure, "MeterProvider.forceFlush failed") {
            runWithTimeout(BatchTelemetryDefaults.FORCE_FLUSH_TIMEOUT_MS, closeable::forceFlush)
        }

    override suspend fun shutdown(): OperationResultCode =
        sdkErrorHandler.sdkGuardOrDefaultSuspend(OperationResultCode.Failure, "MeterProvider.shutdown failed") {
            shutdownState.shutdown(BatchTelemetryDefaults.SHUTDOWN_TIMEOUT_MS, closeable::shutdown)
        }
}
