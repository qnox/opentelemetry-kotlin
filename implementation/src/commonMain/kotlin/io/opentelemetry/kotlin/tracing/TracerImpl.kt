// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.ReportOnce
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.guard
import io.opentelemetry.kotlin.error.reportError
import io.opentelemetry.kotlin.error.sdkGuardOrDefault
import io.opentelemetry.kotlin.error.userCode
import io.opentelemetry.kotlin.export.ShutdownState
import io.opentelemetry.kotlin.factory.IdGenerator
import io.opentelemetry.kotlin.init.config.SpanLimitConfig
import io.opentelemetry.kotlin.resource.Resource
import io.opentelemetry.kotlin.tracing.export.SpanProcessor
import io.opentelemetry.kotlin.tracing.model.SpanModel
import io.opentelemetry.kotlin.tracing.sampling.AlwaysOnSampler
import io.opentelemetry.kotlin.tracing.sampling.Sampler

internal class TracerImpl(
    private val clock: Clock,
    private val processor: SpanProcessor?,
    idGenerator: IdGenerator,
    private val scope: InstrumentationScopeInfo,
    private val resource: Resource,
    private val spanLimitConfig: SpanLimitConfig,
    private val shutdownState: ShutdownState,
    sampler: Sampler = AlwaysOnSampler,
    private val sdkErrorHandler: SdkErrorHandler,
) : Tracer {

    private val propagatingNoopTracer = PropagatingNoopTracer(sdkErrorHandler)
    private val root = Context.root()
    private val invalidSpanContext = SpanContext.invalid
    private val invalidSpan = Span.nonRecording(invalidSpanContext)
    private val invalidSpanType = ReportOnce()
    private val decisions = SpanDecisions(idGenerator, sampler, spanLimitConfig, sdkErrorHandler)

    override fun enabled(): Boolean =
        sdkErrorHandler.sdkGuardOrDefault(false, "Tracer.enabled failed") {
            !shutdownState.isShutdown && processor != null
        }

    override fun startSpan(
        name: String,
        parentContext: Context?,
        spanKind: SpanKind,
        startTimestamp: Long,
        spanType: String?,
        action: (SpanCreationAction.() -> Unit)?
    ): Span =
        sdkErrorHandler.sdkGuardOrDefault(invalidSpan, "Tracer.startSpan failed") {
            if (shutdownState.isShutdown) {
                return@sdkGuardOrDefault propagatingNoopTracer.startSpan(
                    name = name,
                    parentContext = parentContext,
                    spanKind = spanKind,
                    startTimestamp = startTimestamp,
                    spanType = spanType,
                    action = action,
                )
            }
            val ctx = parentContext ?: Context.current()

            val parentSpanContext = when (ctx) {
                root -> invalidSpanContext
                else -> SpanContext.fromContext(ctx)
            }
            if (name.isBlank()) {
                // the name is required but the parent must not be dropped, so propagate it
                sdkErrorHandler.reportError(
                    SdkError.ApiMisuse(
                        api = "Tracer.startSpan",
                        message = "Span name must be non-empty",
                        severity = SdkErrorSeverity.WARNING,
                    )
                )
                return@sdkGuardOrDefault Span.nonRecording(parentSpanContext)
            }

            val validSpanType = validateSpanType(spanType)
            val decided = decisions.decide(name, ctx, parentSpanContext, spanKind, action)
            if (!decided.isRecorded) {
                return@sdkGuardOrDefault Span.nonRecording(decided.context, parent = parentSpanContext)
            }

            val spanModel = SpanModel(
                clock = clock,
                processor = processor,
                name = name,
                spanKind = spanKind,
                spanType = validSpanType,
                startTimestamp = when {
                    startTimestamp > 0 -> startTimestamp
                    else -> userCode { clock.now() }
                },
                instrumentationScopeInfo = scope,
                resource = resource,
                parent = parentSpanContext,
                spanContext = decided.context,
                spanLimitConfig = spanLimitConfig,
                initialLinks = decided.links,
                initialDroppedAttributesCount = decided.droppedAttributes,
                initialDroppedLinksCount = decided.droppedLinks,
                sdkErrorHandler = sdkErrorHandler
            )
            decided.describeWithoutLinks(spanModel)
            sdkErrorHandler.guard {
                processor?.takeIf(SpanProcessor::isStartRequired)
                    ?.onStart(spanModel.readWriteSpan, ctx)
            }
            spanModel.createdSpan
        }

    /**
     * Returns [spanType] if it matches the
     * [span type syntax](https://opentelemetry.io/docs/specs/otel/trace/api/#span-type-syntax), or null
     * otherwise. An empty value means no span type. An invalid value is reported the first time only,
     * and the span is created as if no span type had been provided.
     */
    private fun validateSpanType(spanType: String?): String? {
        if (spanType.isNullOrEmpty()) {
            return null
        }
        if (SPAN_TYPE.matches(spanType)) {
            return spanType
        }
        if (invalidSpanType.tryAcquire()) {
            sdkErrorHandler.reportError(
                SdkError.ApiMisuse(
                    api = "Tracer.startSpan",
                    message = "Span type '${spanType.take(MAX_REPORTED_SPAN_TYPE_CHARS)}' from tracer " +
                        "'${scope.name}' is invalid; creating the span without a span type. " +
                        "Span types must be 1-$MAX_SPAN_TYPE_CHARS ASCII characters, start with a letter, " +
                        "and contain only ASCII letters, digits, '_', and '.'. " +
                        "Later invalid span types from this tracer are not reported.",
                    severity = SdkErrorSeverity.WARNING,
                )
            )
        }
        return null
    }

    private companion object {
        const val MAX_SPAN_TYPE_CHARS = 255
        const val MAX_REPORTED_SPAN_TYPE_CHARS = 64
        val SPAN_TYPE = Regex("^[A-Za-z][A-Za-z0-9_.]{0,254}$")
    }
}
