// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.behavior.AttributeLimitsBehavior
import io.opentelemetry.kotlin.behavior.tracing.SpanLimitsBehavior
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.guardOrDefault
import io.opentelemetry.kotlin.error.reportError
import io.opentelemetry.kotlin.error.sdkGuardOrDefault
import io.opentelemetry.kotlin.error.sdkGuardOrDefaultSuspend
import io.opentelemetry.kotlin.export.BatchTelemetryDefaults
import io.opentelemetry.kotlin.export.CompositeTelemetryCloseable
import io.opentelemetry.kotlin.export.EncodedPipeline
import io.opentelemetry.kotlin.export.MutableShutdownState
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.TelemetryCloseable
import io.opentelemetry.kotlin.export.runWithTimeout
import io.opentelemetry.kotlin.factory.IdGenerator
import io.opentelemetry.kotlin.factory.IdGeneratorImpl
import io.opentelemetry.kotlin.init.config.DefaultSampler
import io.opentelemetry.kotlin.init.config.SpanLimitConfig
import io.opentelemetry.kotlin.init.config.TracingConfig
import io.opentelemetry.kotlin.provider.ApiProviderImpl
import io.opentelemetry.kotlin.tracing.sampling.SamplerCloseable
import io.opentelemetry.kotlin.tracing.sampling.guarded
import io.opentelemetry.kotlin.tracing.sampling.toEngineSampler
import me.qnox.opentelemetry.kotlin.official.asTracer
import me.qnox.opentelemetry.kotlin.sdk.Signal
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk

internal class TracerProviderImpl(
    private val clock: Clock,
    tracingConfig: TracingConfig,
    private val idGenerator: IdGenerator,
    private val attributeLimits: AttributeLimitsBehavior,
    spanLimits: SpanLimitsBehavior,
    metrics: TelemetrySdk? = null,
) : TracerProvider, TelemetryCloseable {

    private val sdkErrorHandler = tracingConfig.sdkErrorHandler
    private val shutdownState: MutableShutdownState = MutableShutdownState()
    private val configuredSampler =
        sdkErrorHandler.guardOrDefault(DefaultSampler, "Failed to create sampler, using default") {
            tracingConfig.samplerFactory()
        }
    private val sampler = configuredSampler.guarded(sdkErrorHandler)
    private val spanLimitConfig = SpanLimitConfig(spanLimits)

    /** Null when the engine cannot make the ids or the sampling decisions. */
    private val engineSampler = configuredSampler.toEngineSampler().takeIf { idGenerator is IdGeneratorImpl }

    /** Null when the processor needs more than encoded batches. */
    private val pipeline: EncodedPipeline? = EncodedPipeline.create(
        tracingConfig.processor,
        Signal.Traces,
        EncodedPipeline.Settings(
            resource = tracingConfig.resource,
            clock = clock,
            sdkErrorHandler = sdkErrorHandler,
            metrics = metrics,
            sampler = engineSampler,
            limits = {
                attributesPerSpan = spanLimitConfig.attributeCountLimit
                eventsPerSpan = spanLimitConfig.eventCountLimit
                linksPerSpan = spanLimitConfig.linkCountLimit
                attributesPerEvent = spanLimitConfig.attributeCountPerEventLimit
                attributesPerLink = spanLimitConfig.attributeCountPerLinkLimit
                attributeValueLength = spanLimitConfig.attributeValueLengthLimit
            },
        ),
    )

    // Processors shut down first so that any spans still in flight finish before the sampler
    // releases its resources.
    private val closeable: TelemetryCloseable = CompositeTelemetryCloseable(
        listOfNotNull(pipeline ?: tracingConfig.processor, SamplerCloseable(sampler)),
        sdkErrorHandler,
    )
    private val noopTracer = PropagatingNoopTracer(sdkErrorHandler)
    private val defaultTracerConfig = TracerConfigImpl(true)

    private val apiProvider = ApiProviderImpl<Tracer> { key ->
        if (tracingConfig.processor == null) {
            return@ApiProviderImpl noopTracer
        }
        // A throwing configurator falls back to the default config, so the tracer is still cached
        // and the configurator does not run again for this scope.
        val tracerConfig = sdkErrorHandler.guardOrDefault(
            defaultTracerConfig,
            "Failed to compute tracer config, using default",
        ) {
            tracingConfig.tracerConfigurator.tracerConfig(key)
        }
        when {
            !tracerConfig.enabled -> noopTracer
            pipeline != null -> pipeline.spans(key).asTracer(
                name = key.name,
                errors = sdkErrorHandler,
                decider = when (engineSampler) {
                    null -> SpanDecisions(idGenerator, sampler, spanLimitConfig, sdkErrorHandler)
                    else -> null
                },
            )
            else -> TracerImpl(
                clock = clock,
                processor = tracingConfig.processor,
                scope = key,
                resource = tracingConfig.resource,
                spanLimitConfig = spanLimitConfig,
                idGenerator = idGenerator,
                shutdownState = shutdownState,
                sampler = sampler,
                sdkErrorHandler = tracingConfig.sdkErrorHandler,
            )
        }
    }

    override fun getTracer(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?
    ): Tracer =
        sdkErrorHandler.sdkGuardOrDefault(noopTracer, "TracerProvider.getTracer failed") {
            shutdownState.ifActiveOrElse(noopTracer) {
                if (name.isEmpty()) {
                    sdkErrorHandler.reportError(
                        SdkError.ApiMisuse(
                            api = "TracerProvider.getTracer",
                            message = "Tracer requested without instrumentation scope name",
                            severity = SdkErrorSeverity.WARNING,
                        )
                    )
                }
                val key = apiProvider.createInstrumentationScopeInfo(
                    name = name,
                    version = version,
                    schemaUrl = schemaUrl,
                    attributes = attributes,
                    attributeLimits = attributeLimits,
                )
                apiProvider.getOrCreate(key)
            }
        }

    override suspend fun forceFlush(): OperationResultCode =
        sdkErrorHandler.sdkGuardOrDefaultSuspend(OperationResultCode.Failure, "TracerProvider.forceFlush failed") {
            runWithTimeout(BatchTelemetryDefaults.FORCE_FLUSH_TIMEOUT_MS, closeable::forceFlush)
        }

    override suspend fun shutdown(): OperationResultCode =
        sdkErrorHandler.sdkGuardOrDefaultSuspend(OperationResultCode.Failure, "TracerProvider.shutdown failed") {
            shutdownState.shutdown(BatchTelemetryDefaults.SHUTDOWN_TIMEOUT_MS, closeable::shutdown)
        }
}
