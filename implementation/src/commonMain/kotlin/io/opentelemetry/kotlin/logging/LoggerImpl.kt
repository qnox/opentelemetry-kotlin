// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.logging

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.ReportOnce
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.attributes.addExceptionAttributes
import io.opentelemetry.kotlin.attributes.reportLimitDrop
import io.opentelemetry.kotlin.attributes.setExceptionAttributes
import io.opentelemetry.kotlin.behavior.AttributeLimitsBehavior
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.guard
import io.opentelemetry.kotlin.error.guardOrDefault
import io.opentelemetry.kotlin.error.sdkGuard
import io.opentelemetry.kotlin.error.sdkGuardOrDefault
import io.opentelemetry.kotlin.error.userCode
import io.opentelemetry.kotlin.export.ShutdownState
import io.opentelemetry.kotlin.logging.export.LogRecordProcessor
import io.opentelemetry.kotlin.logging.model.LogRecordModel
import io.opentelemetry.kotlin.resource.Resource
import io.opentelemetry.kotlin.tracing.SpanContext
import me.qnox.opentelemetry.kotlin.official.asMutator
import me.qnox.opentelemetry.kotlin.official.toEngineValue
import me.qnox.opentelemetry.kotlin.official.toSpanRecord
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.LogEngine

internal class LoggerImpl(
    private val clock: Clock,
    private val processor: LogRecordProcessor?,
    private val key: InstrumentationScopeInfo,
    private val resource: Resource,
    private val logRecordLimits: AttributeLimitsBehavior,
    private val shutdownState: ShutdownState,
    private val loggerConfig: LoggerConfig = LoggerConfigImpl(),
    private val sdkErrorHandler: SdkErrorHandler,
    /** Encodes the records itself, instead of the processor. */
    private val engine: LogEngine? = null,
) : Logger {

    private val root = Context.root()
    private val invalidSpanContext = SpanContext.invalid

    override fun enabled(
        context: Context?,
        severityNumber: SeverityNumber?,
        eventName: String?,
    ): Boolean =
        sdkErrorHandler.sdkGuardOrDefault(false, "Logger.enabled failed") {
            if (shutdownState.isShutdown || processor == null) {
                false
            } else {
                val ctx = context ?: Context.current()
                when {
                    !allowedByConfig(severityNumber, spanContextFrom(ctx)) -> false
                    else -> sdkErrorHandler.guardOrDefault(true) {
                        processor.enabled(ctx, key, severityNumber, eventName)
                    }
                }
            }
        }

    override fun emit(
        body: Any?,
        eventName: String?,
        timestamp: Long,
        observedTimestamp: Long,
        context: Context?,
        severityNumber: SeverityNumber?,
        severityText: String?,
        exception: Throwable?,
        attributes: (AttributesMutator.() -> Unit)?
    ) {
        processTelemetry(
            context = context,
            timestamp = timestamp,
            observedTimestamp = observedTimestamp,
            body = body,
            eventName = eventName,
            severityText = severityText,
            severityNumber = severityNumber,
            exception = exception,
            attributes = attributes
        )
    }

    private fun processTelemetry(
        context: Context?,
        timestamp: Long,
        observedTimestamp: Long,
        body: Any?,
        eventName: String?,
        severityText: String?,
        severityNumber: SeverityNumber?,
        exception: Throwable?,
        attributes: (AttributesMutator.() -> Unit)?
    ) {
        sdkErrorHandler.sdkGuard("Logger.emit failed") {
            shutdownState.execute {
                val ctx = context ?: Context.current()
                val spanContext = spanContextFrom(ctx)

                if (!allowedByConfig(severityNumber, spanContext)) {
                    return@execute
                }

                if (engine != null) {
                    emitEncoded(
                        engine,
                        severityNumber ?: SeverityNumber.UNKNOWN,
                        body,
                        spanContext,
                        exception,
                        attributes,
                        severityText,
                        eventName,
                        timestamp,
                        observedTimestamp,
                    )
                    return@execute
                }

                val log = LogRecordModel(
                    resource = resource,
                    instrumentationScopeInfo = key,
                    // the spec leaves timestamp unset when unknown, but fills in observedTimestamp
                    timestamp = timestamp.takeIf { it > 0 },
                    observedTimestamp = when {
                        observedTimestamp > 0 -> observedTimestamp
                        else -> userCode { clock.now() }
                    },
                    body = body,
                    severityText = severityText,
                    severityNumber = severityNumber ?: SeverityNumber.UNKNOWN,
                    spanContext = spanContext,
                    logRecordLimits = logRecordLimits,
                    eventName = eventName,
                    sdkErrorHandler = sdkErrorHandler,
                )
                if (attributes != null || exception != null) {
                    log.expectAttributes()
                }
                // Process user attributes first so they take precedence for attribute count limit
                // and are not overwritten by exception-derived attributes.
                if (attributes != null) {
                    sdkErrorHandler.guard("Logger.emit attributes failed") {
                        attributes(log)
                    }
                }
                // Add exception-derived attributes only for keys not already set by user attributes.
                if (exception != null) {
                    sdkErrorHandler.guard("LogRecord.exception attributes failed") {
                        log.setExceptionAttributes(exception)
                    }
                }
                sdkErrorHandler.guard {
                    processor?.onEmit(log, ctx)
                }
            }
        }
    }

    @Suppress("LongParameterList") // an object for them would be an allocation for each record
    private fun emitEncoded(
        engine: LogEngine,
        severityNumber: SeverityNumber,
        body: Any?,
        spanContext: SpanContext,
        exception: Throwable?,
        attributes: (AttributesMutator.() -> Unit)?,
        severityText: String?,
        eventName: String?,
        timestamp: Long,
        observedTimestamp: Long,
    ) {
        val severity = severityNumber.value
        val scope = when {
            attributes == null && exception == null -> null
            else -> engine.begin(severity) ?: return
        }
        try {
            if (scope != null) {
                fill(scope, attributes, exception)
            }
            engine.emit(
                severityNumber = severity,
                body = encodable(body),
                span = spanContext.toSpanRecord(),
                error = null,
                attributes = scope,
                severityText = severityText,
                eventName = eventName,
                epochNanos = timestamp.orIfUnset(LogEngine.UNKNOWN),
                observedEpochNanos = observedTimestamp.orIfUnset(LogEngine.NOW),
            )
        } finally {
            if (scope != null) {
                engine.end(scope)
            }
        }
    }

    private fun Long.orIfUnset(default: Long): Long = when {
        this > 0 -> this
        else -> default
    }

    private fun fill(scope: AttributeSink, attributes: (AttributesMutator.() -> Unit)?, exception: Throwable?) {
        if (attributes != null) {
            sdkErrorHandler.guard("Logger.emit attributes failed") {
                scope.asMutator().attributes()
            }
        }
        if (exception != null) {
            sdkErrorHandler.guard("LogRecord.exception attributes failed") {
                scope.addExceptionAttributes(exception)
            }
        }
        if (scope.dropped > 0) {
            sdkErrorHandler.reportLimitDrop(ReportOnce(), "LogRecord.setAttribute", "log record", "Attribute")
        }
    }

    private fun encodable(body: Any?): Any? = when (body) {
        null, is String -> body
        else -> sdkErrorHandler.guardOrDefault(null, "LogRecord.body failed") {
            when (val normalized = normalizeLogBody(body)) {
                is AnyValue -> normalized.toEngineValue()
                else -> normalized
            }
        }
    }

    private fun spanContextFrom(ctx: Context): SpanContext = when (ctx) {
        root -> invalidSpanContext
        else -> SpanContext.fromContext(ctx)
    }

    /**
     * Whether [loggerConfig] permits a log record with the given severity and span context to be
     * processed.
     */
    private fun allowedByConfig(
        severityNumber: SeverityNumber?,
        spanContext: SpanContext,
    ): Boolean {
        val severity = severityNumber ?: SeverityNumber.UNKNOWN
        val belowMinimumSeverity = severity != SeverityNumber.UNKNOWN &&
            severity.value < loggerConfig.minimumSeverity.value
        if (belowMinimumSeverity) {
            return false
        }
        val unsampledTrace = spanContext.isValid && !spanContext.traceFlags.isSampled
        return !(loggerConfig.traceBased && unsampledTrace)
    }
}
