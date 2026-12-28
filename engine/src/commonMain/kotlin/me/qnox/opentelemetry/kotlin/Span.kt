/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord

public enum class SpanKind { Internal, Server, Client, Producer, Consumer }

public enum class StatusCode { Unset, Ok, Error }

/**
 * One operation of a trace: an ordinary object that owns its data. Nothing else holds it. The engine reads it
 * when it ends and keeps no reference, so a compiler can keep a span off the heap that does not leave the
 * function that started it. Calls after the end are ignored.
 */
public class Span
@PublishedApi
internal constructor(
    @PublishedApi internal val engine: SpanEngine,
    public val name: String,
    public val kind: SpanKind,
) : SpanRecord(name, kind.ordinal + 1) {
    public val traceIdHigh: Long get() = traceHigh
    public val traceIdLow: Long get() = traceLow
    public val spanId: Long get() = id

    /** 0 for the first span of a trace. */
    public val parentSpanId: Long get() = parentId
    public val startEpochNanos: Long get() = startNanos

    /** The `tracestate` header that came with the trace. */
    public val traceState: String? get() = traceStateHeader

    /** False when the span is not sampled. It still has ids for propagation, and its setters do nothing. */
    public val isRecording: Boolean get() = recorded
    public val isEnded: Boolean get() = ended
    public val statusCode: StatusCode get() = StatusCode.entries[statusNumber]
    public val statusDescription: String get() = statusMessage.orEmpty()

    @PublishedApi
    internal val isActive: Boolean get() = active

    public fun set(
        key: String,
        value: String,
    ) {
        if (isActive) engine.set(this, key, value)
    }

    public fun set(
        key: String,
        value: Long,
    ) {
        if (isActive) engine.set(this, key, value)
    }

    public fun set(
        key: String,
        value: Int,
    ) {
        if (isActive) engine.set(this, key, value.toLong())
    }

    public fun set(
        key: String,
        value: Double,
    ) {
        if (isActive) engine.set(this, key, value)
    }

    public fun set(
        key: String,
        value: Boolean,
    ) {
        if (isActive) engine.set(this, key, value)
    }

    /** `Ok` is final. `Error` replaces `Unset`, and only it has a [description]. */
    public fun setStatus(
        code: StatusCode,
        description: String = "",
    ) {
        status(code.ordinal, description)
    }

    public fun recordException(error: Throwable) {
        if (isActive) engine.exception(this, error)
    }

    public fun event(name: String) {
        if (isActive) engine.event(this, name, null)
    }

    public inline fun event(
        name: String,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        if (!isActive) return
        val scope = engine.beginEvent(this) ?: return
        try {
            scope.attributes()
            engine.event(this, name, scope)
        } finally {
            engine.end(scope)
        }
    }

    /** For outgoing requests: calls [setHeader] with each W3C propagation header. Does nothing without a trace. */
    public inline fun inject(setHeader: (name: String, value: String) -> Unit) {
        val traceparent = engine.traceparent(this) ?: return
        setHeader("traceparent", traceparent)
        val state = traceState
        if (state != null) setHeader("tracestate", state)
    }

    /** Writes the 55 ASCII bytes of `traceparent` without creating a string. Returns the count, or 0 without a trace. */
    public fun writeTraceparent(
        destination: ByteArray,
        offset: Int = 0,
    ): Int = engine.writeTraceparent(this, destination, offset)

    /** Only for spans from [Tracer.startSpan]. */
    public fun end() {
        if (!isEnded) engine.end(this, null)
    }
}
