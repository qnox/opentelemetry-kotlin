/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanCreationAction
import io.opentelemetry.kotlin.tracing.StatusData
import io.opentelemetry.kotlin.tracing.TraceFlags
import io.opentelemetry.kotlin.tracing.TraceState
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord

/** A span, its context and its creation scope in one object, so that a span costs one allocation. */
internal open class OfficialSpan(
    protected val source: SpanSource,
    name: String,
    kindNumber: Int,
) : SpanRecord(name, kindNumber),
    Span,
    SpanContext,
    SpanCreationAction,
    StructuredAttributes {
    private val engine: SpanEngine get() = source.engine
    private var hasReportedDrop = false

    /** Whether the calling thread may change the span. */
    protected open val takesData: Boolean get() = active

    /** What the children of this span get to know about it. */
    open val record: SpanRecord get() = this
    override val spanContext: SpanContext get() = this
    override val traceId: String get() = hex(traceHigh) + hex(traceLow)
    override val traceIdBytes: ByteArray get() = bytes(traceHigh) + bytes(traceLow)
    override val spanId: String get() = hex(id)
    override val spanIdBytes: ByteArray get() = bytes(id)
    override val traceFlags: TraceFlags get() = traceFlagsOf(flags)
    override val isSampled: Boolean get() = sampled
    override val isValid: Boolean get() = id != 0L && (traceHigh or traceLow) != 0L
    override val isRemote: Boolean get() = false
    override val traceState: TraceState get() = traceStateOf(traceStateHeader)

    /** This context without the span. */
    fun detached(): SpanContext = spanContext(traceIdBytes, spanIdBytes, flags, remote = false, traceStateHeader)

    /** Made from its parts instead of kept, so that a chain of spans does not stay in memory. */
    override val parent: SpanContext
        get() =
            if (parentId == 0L) {
                SpanContext.invalid
            } else {
                val sampled = if (flags and PARENT_IS_SAMPLED != 0) SAMPLED else 0
                val isRemote = flags and PARENT_IS_REMOTE != 0
                spanContext(traceIdBytes, bytes(parentId), flags and RANDOM_TRACE_ID or sampled, isRemote, traceStateHeader)
            }

    override fun isRecording(): Boolean = active

    override fun setName(name: String) {
        if (name.isBlank()) return source.errors.reportMisuse("Span.setName", "Span name must be non-empty")
        rename(name)
    }

    protected open fun rename(name: String) {
        if (active) spanName = name
    }

    override fun setStatus(status: StatusData) = status(status.statusCode.ordinal, status.description)

    override fun end() = end(SpanEngine.NOW)

    override fun end(timestamp: Long) {
        if (!ended) engine.end(this, null, maxOf(timestamp, SpanEngine.NOW))
    }

    /** Records why the span failed, and ends it. */
    open fun endWith(failure: Throwable) {
        if (!ended) engine.end(this, failure)
    }

    override fun addEvent(
        name: String,
        timestamp: Long,
        attributes: (AttributesMutator.() -> Unit)?,
    ) {
        if (!takesData) return
        reportingDrops("Span.addEvent", "Event") {
            withAttributes(attributes, { engine.beginEvent(this) }, "Span.addEvent", "Event attribute") {
                engine.event(this, name, it, if (timestamp > 0) timestamp else source.now())
            }
        }
    }

    override fun addLink(
        spanContext: SpanContext,
        attributes: (AttributesMutator.() -> Unit)?,
    ) {
        if (!takesData) return
        reportingDrops("Span.addLink", "Link") {
            val target = spanContext.recordOrZero()
            withAttributes(attributes, { engine.beginLink(this) }, "Span.addLink", "Link attribute") {
                // The specification wants a link without a target only for what else it says.
                val isEmpty = target.id == 0L && target.traceStateHeader == null && it?.isEmpty != false
                if (!isEmpty) engine.link(this, target, it)
            }
        }
    }

    /** Runs [action], which may call code of the program, and reports when something does not fit. */
    private inline fun reportingDrops(
        api: String,
        what: String,
        action: () -> Unit,
    ) {
        val hadDropped = hasDropped
        source.errors.callUser(api, action)
        if (!hadDropped && hasDropped) reportDrop(api, what)
    }

    /** The specification asks for one message for each span. */
    fun reportDrop(
        api: String,
        what: String,
    ) {
        if (hasReportedDrop) return
        hasReportedDrop = true
        source.errors.reportMisuse(api, "$what dropped because a span limit was reached. Later drops on this span are not reported.")
    }

    private inline fun withAttributes(
        noinline attributes: (AttributesMutator.() -> Unit)?,
        /** Null when the span has no room. */
        begin: () -> AttributeSink?,
        api: String,
        what: String,
        action: (AttributeSink?) -> Unit,
    ) {
        if (attributes == null) return action(null)
        val scope = begin() ?: return
        try {
            scope.fill(attributes, source.errors, "Span attributes")
            if (scope.dropped > 0) reportDrop(api, what)
            action(scope)
        } finally {
            engine.end(scope)
        }
    }

    override fun setStringAttribute(
        key: String,
        value: String,
    ) {
        if (takesData) reportingDrops(SET_ATTRIBUTE, "Attribute") { engine.set(this, key, value) }
    }

    override fun setLongAttribute(
        key: String,
        value: Long,
    ) {
        if (takesData) reportingDrops(SET_ATTRIBUTE, "Attribute") { engine.set(this, key, value) }
    }

    override fun setDoubleAttribute(
        key: String,
        value: Double,
    ) {
        if (takesData) reportingDrops(SET_ATTRIBUTE, "Attribute") { engine.set(this, key, value) }
    }

    override fun setBooleanAttribute(
        key: String,
        value: Boolean,
    ) {
        if (takesData) reportingDrops(SET_ATTRIBUTE, "Attribute") { engine.set(this, key, value) }
    }

    override fun setAnyValue(
        key: String,
        value: AnyValue,
    ) {
        if (takesData) reportingDrops(SET_ATTRIBUTE, "Attribute") { engine.setStructured(this, key, value.content()) }
    }

    override fun setStructured(
        key: String,
        value: Any?,
    ) {
        if (takesData) reportingDrops(SET_ATTRIBUTE, "Attribute") { engine.setStructured(this, key, value) }
    }
}

private const val SET_ATTRIBUTE = "Span.setAttribute"

/** What the spans of one tracer share. */
internal class SpanSource(
    val engine: SpanEngine,
    val errors: SdkErrorHandler,
    /** Null for the engine's own. */
    private val clock: Clock?,
) {
    fun now(): Long = clock?.now() ?: SpanEngine.NOW
}

/** The span of [context] in a form that an engine reads. Null without a valid one. */
internal fun spanOf(context: Context): SpanRecord? {
    val span = Span.fromContext(context)
    return if (span is OfficialSpan) span.record else span.spanContext.record()
}
