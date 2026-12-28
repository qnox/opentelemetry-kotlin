/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanCreationAction
import io.opentelemetry.kotlin.tracing.StatusData
import io.opentelemetry.kotlin.tracing.TraceFlags
import io.opentelemetry.kotlin.tracing.TraceState
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord

/** A span, its context and its creation scope in one object, so that a span costs one allocation. */
internal open class OfficialSpan(
    private val engine: SpanEngine,
    name: String,
    kindNumber: Int,
    /** Not the parent itself, so that a chain of spans does not stay in memory. */
    private val parentIsSampled: Boolean,
    private val parentIsRemote: Boolean,
) : SpanRecord(name, kindNumber),
    Span,
    SpanContext,
    SpanCreationAction,
    StructuredAttributes {
    override val spanContext: SpanContext get() = this
    override val traceId: String get() = hex(traceHigh) + hex(traceLow)
    override val traceIdBytes: ByteArray get() = bytes(traceHigh) + bytes(traceLow)
    override val spanId: String get() = hex(id)
    override val spanIdBytes: ByteArray get() = bytes(id)
    override val traceFlags: TraceFlags get() = if (recorded) SAMPLED else NOT_SAMPLED
    override val isSampled: Boolean get() = recorded
    override val isValid: Boolean get() = id != 0L
    override val isRemote: Boolean get() = false
    override val traceState: TraceState get() = traceStateOf(traceStateHeader)

    override val parent: SpanContext
        get() =
            if (parentId == 0L) {
                SpanContext.invalid
            } else {
                spanContext(traceIdBytes, bytes(parentId), parentIsSampled, parentIsRemote, traceStateHeader)
            }

    override fun isRecording(): Boolean = active

    override fun setName(name: String) {
        if (active) spanName = name
    }

    override fun setStatus(status: StatusData) = status(status.statusCode.ordinal, status.description)

    override fun end() = end(SpanEngine.NOW)

    override fun end(timestamp: Long) {
        if (!ended) engine.end(this, null, maxOf(timestamp, SpanEngine.NOW))
    }

    /** Records why the span failed, and ends it. */
    fun endWith(failure: Throwable) {
        if (!ended) engine.end(this, failure)
    }

    override fun addEvent(
        name: String,
        timestamp: Long,
        attributes: (AttributesMutator.() -> Unit)?,
    ) {
        if (active) engine.withAttributes(attributes) { engine.event(this, name, it, maxOf(timestamp, SpanEngine.NOW)) }
    }

    override fun addLink(
        spanContext: SpanContext,
        attributes: (AttributesMutator.() -> Unit)?,
    ) {
        val target = spanContext.record() ?: return
        if (active) engine.withAttributes(attributes) { engine.link(this, target, it) }
    }

    override fun setStringAttribute(
        key: String,
        value: String,
    ) {
        if (active) engine.set(this, key, value)
    }

    override fun setLongAttribute(
        key: String,
        value: Long,
    ) {
        if (active) engine.set(this, key, value)
    }

    override fun setDoubleAttribute(
        key: String,
        value: Double,
    ) {
        if (active) engine.set(this, key, value)
    }

    override fun setBooleanAttribute(
        key: String,
        value: Boolean,
    ) {
        if (active) engine.set(this, key, value)
    }

    override fun setStructured(
        key: String,
        value: Any?,
    ) {
        if (active) engine.setStructured(this, key, value)
    }
}

/** The span of [context], or of the current context, in a form that an engine reads. Null without a valid one. */
internal fun spanOf(context: Context?): SpanRecord? {
    val span = Span.fromContext(context ?: Context.current())
    return span as? OfficialSpan ?: span.spanContext.record()
}
