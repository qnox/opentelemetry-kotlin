/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

import me.qnox.opentelemetry.kotlin.AttributeScope

/** What a [me.qnox.opentelemetry.kotlin.Tracer] records into. It must not keep a reference to a span after the call that got it. */
@TelemetryEngineApi
public abstract class SpanEngine {
    /** False when no span would be recorded, whatever its parent. */
    public abstract val isEnabled: Boolean

    /** Gives the span its ids and start time with [started], and decides whether it is recorded. */
    public abstract fun start(
        span: SpanRecord,
        parent: SpanRecord?,
        startEpochNanos: Long = NOW,
    )

    /**
     * Starts a span with the identity and the trace flags of [context], for an API that decides them itself. The span
     * takes data if [isRecorded], and is exported if it is sampled too.
     */
    public abstract fun startDecided(
        span: SpanRecord,
        context: SpanRecord,
        parent: SpanRecord?,
        isRecorded: Boolean,
        startEpochNanos: Long = NOW,
    )

    public abstract fun startRemote(
        span: SpanRecord,
        traceparent: String?,
        tracestate: String?,
    )

    /** Hands the span over for export and calls [ended]. [failure] is what its block threw. */
    public abstract fun end(
        span: SpanRecord,
        failure: Throwable?,
        endEpochNanos: Long = NOW,
    )

    public abstract fun set(
        span: SpanRecord,
        key: String,
        value: String,
    )

    public abstract fun set(
        span: SpanRecord,
        key: String,
        value: Long,
    )

    public abstract fun set(
        span: SpanRecord,
        key: String,
        value: Double,
    )

    public abstract fun set(
        span: SpanRecord,
        key: String,
        value: Boolean,
    )

    /** For the values that [AttributeSink.setStructured] takes. */
    public abstract fun setStructured(
        span: SpanRecord,
        key: String,
        value: Any?,
    )

    public abstract fun exception(
        span: SpanRecord,
        error: Throwable,
    )

    /**
     * An empty scope for the attributes of an event, which the caller gives back with [end]. Scopes nest. Null when the
     * span has no room for another event, which then counts as dropped.
     */
    public abstract fun beginEvent(span: SpanRecord): AttributeSink?

    /** Like [beginEvent] for a link. */
    public abstract fun beginLink(span: SpanRecord): AttributeSink?

    public abstract fun end(scope: AttributeScope)

    public abstract fun event(
        span: SpanRecord,
        name: String,
        attributes: AttributeScope?,
        epochNanos: Long = NOW,
    )

    public abstract fun link(
        span: SpanRecord,
        target: SpanRecord,
        attributes: AttributeScope?,
    )

    /** Null when the span has no trace, as in the no-op. */
    public abstract fun traceparent(span: SpanRecord): String?

    public abstract fun writeTraceparent(
        span: SpanRecord,
        destination: ByteArray,
        offset: Int,
    ): Int

    protected fun started(
        span: SpanRecord,
        traceIdHigh: Long,
        traceIdLow: Long,
        spanId: Long,
        parentSpanId: Long,
        flags: Int = SpanRecord.SAMPLED,
    ) {
        span.traceHigh = traceIdHigh
        span.traceLow = traceIdLow
        span.id = spanId
        span.parentId = parentSpanId
        span.flags = flags
    }

    protected fun recording(
        span: SpanRecord,
        startEpochNanos: Long,
    ) {
        span.startNanos = startEpochNanos
        span.recorded = true
    }

    protected fun traceState(
        span: SpanRecord,
        value: String?,
    ) {
        span.traceStateHeader = value
    }

    protected fun ended(span: SpanRecord) {
        span.ended = true
        span.data = null
        span.dataSize = 0
    }

    /** Keeps [data] in the span until the next call or [ended]. */
    protected fun store(
        span: SpanRecord,
        data: ByteArray,
        size: Int,
    ) {
        span.data = data
        span.dataSize = size
    }

    public companion object {
        /** Instead of a time: the engine reads its clock. */
        public const val NOW: Long = 0
    }
}
