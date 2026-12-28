/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord
import kotlin.coroutines.cancellation.CancellationException

/** Encodes the spans of one scope when they end. An open span is held by the code that started it, and not here. */
internal class SdkSpanEngine(
    scope: Scope,
    private val context: SdkContext,
) : SpanEngine() {
    val collector = RecordCollector(scope, context.resource, context.spanBudget)
    private val queue = collector.queue
    override val isEnabled: Boolean get() = !context.isClosed

    /** Guard the data of spans that several threads write to. Spans share them, so a span needs no lock of its own. */
    private val locks = Array(LOCKS) { SpinLock() }

    private inline fun <T> SpanRecord.locked(action: () -> T): T = locks[id.toInt() and (LOCKS - 1)].withLock(action)

    override fun start(
        span: SpanRecord,
        parent: SpanRecord?,
        startEpochNanos: Long,
    ) {
        if (parent == null || parent.id == 0L) {
            startRoot(span, startEpochNanos)
        } else {
            started(span, parent.traceHigh, parent.traceLow, threadState().ids.next(), parent.id)
            traceState(span, parent.traceStateHeader)
            startRecording(span, context.sampler.samplesChild(parent.recorded, span.traceLow), startEpochNanos)
        }
    }

    override fun startRemote(
        span: SpanRecord,
        traceparent: String?,
        tracestate: String?,
    ) {
        val parent = traceparent?.let(TraceContext::parse) ?: return startRoot(span)
        started(span, parent.traceIdHigh, parent.traceIdLow, threadState().ids.next(), parent.spanId)
        traceState(span, tracestate)
        startRecording(span, context.sampler.samplesChild(parent.sampled, span.traceLow))
    }

    private fun startRoot(
        span: SpanRecord,
        startEpochNanos: Long = NOW,
    ) {
        val ids = threadState().ids
        started(span, ids.nextHigh(), ids.next(), ids.next(), 0)
        startRecording(span, context.sampler.samplesRoot(span.traceLow), startEpochNanos)
    }

    private fun startRecording(
        span: SpanRecord,
        sampled: Boolean,
        startEpochNanos: Long = NOW,
    ) {
        if (sampled && !context.isClosed) recording(span, timeOf(startEpochNanos))
    }

    private fun timeOf(epochNanos: Long): Long = if (epochNanos == NOW) context.clock.epochNanos() else epochNanos

    override fun end(
        span: SpanRecord,
        failure: Throwable?,
        endEpochNanos: Long,
    ) {
        if (failure != null && span.recorded) describe(span, failure)
        val state = threadState()
        val recorded =
            span.locked {
                if (span.ended) return
                val recorded = !span.recorded || context.isClosed || queue.append(state.slot) { encode(span, endEpochNanos, it) }
                val data = span.data
                ended(span)
                // Under the lock, and only once the span has let go of it: no late call can reach the array.
                if (data != null) state.recycleSpanBuffer(data)
                recorded
            }
        queue.reportPressure()
        if (!recorded) context.losses.span()
    }

    /** A cancelled coroutine has not failed. */
    private fun describe(
        span: SpanRecord,
        failure: Throwable,
    ) {
        if (failure is CancellationException) {
            set(span, "coroutine.cancelled", true)
        } else {
            exception(span, failure)
            span.status(SpanRecord.ERROR, failure.message)
        }
    }

    private fun encode(
        span: SpanRecord,
        endEpochNanos: Long,
        writer: ProtobufWriter,
    ) {
        SpanFields.identity(writer, span.traceHigh, span.traceLow, span.id, span.parentId)
        span.traceStateHeader?.let { writer.string(SpanFields.TRACE_STATE, it) }
        // A clock that was set back must not make the span end before it started.
        val end = maxOf(timeOf(endEpochNanos), span.startNanos)
        SpanFields.description(writer, span.spanName, span.kindNumber, span.startNanos, end)
        span.data?.let { writer.raw(it, span.dataSize) }
        if (span.statusNumber != 0) SpanFields.status(writer, span.statusNumber, span.statusMessage?.ifEmpty { null })
        writer.fixed32(SpanFields.FLAGS, SAMPLED)
        span.spanType?.let { writer.string(SpanFields.TYPE, it) }
    }

    override fun set(
        span: SpanRecord,
        key: String,
        value: String,
    ) = attribute(span, key) { attribute(SpanFields.ATTRIBUTES, key, context.cut(value)) }

    override fun set(
        span: SpanRecord,
        key: String,
        value: Long,
    ) = attribute(span, key) { attribute(SpanFields.ATTRIBUTES, key, value) }

    override fun set(
        span: SpanRecord,
        key: String,
        value: Double,
    ) = attribute(span, key) { attribute(SpanFields.ATTRIBUTES, key, value) }

    override fun set(
        span: SpanRecord,
        key: String,
        value: Boolean,
    ) = attribute(span, key) { attribute(SpanFields.ATTRIBUTES, key, value) }

    override fun setStructured(
        span: SpanRecord,
        key: String,
        value: Any?,
    ) = attribute(span, key) { structuredAttribute(SpanFields.ATTRIBUTES, key, value, context.attributeValueLength) }

    /** Encodes the attribute outside the span first, because its key may replace an earlier one. */
    private inline fun attribute(
        span: SpanRecord,
        key: String,
        encode: ProtobufWriter.() -> Unit,
    ) {
        if (key.isEmpty()) return
        val state = threadState()
        val entry = state.writer
        entry.clear()
        entry.encode()
        val fits = span.locked { span.ended || put(span, state, entry) }
        if (!fits) context.losses.attributes(1)
    }

    /** Returns false when the span has too many attributes. */
    private fun put(
        span: SpanRecord,
        state: ThreadState,
        entry: ProtobufWriter,
    ): Boolean {
        var size = span.dataSize
        val data = SpanData.withRoom(state, span.data, size, entry.size)
        val position = SpanData.position(data, size, entry, context.attributesPerSpan)
        if (position < 0) {
            store(span, data, size)
            return false
        }
        if (position < size) size = SpanData.remove(data, size, position)
        append(span, data, size, entry)
        return true
    }

    private fun append(
        span: SpanRecord,
        data: ByteArray,
        size: Int,
        entry: ProtobufWriter,
    ) {
        entry.buffer.copyInto(data, size, 0, entry.size)
        store(span, data, size + entry.size)
    }

    override fun exception(
        span: SpanRecord,
        error: Throwable,
    ) {
        val attributes = context.acquire(context.attributesPerSpan)
        try {
            event(span, "exception", attributes.describe(error, context.stackTraceLength))
        } finally {
            context.release(attributes)
        }
    }

    override fun begin(): AttributeSink = context.acquire(context.attributesPerSpan)

    override fun end(scope: AttributeScope) = context.release(scope)

    override fun event(
        span: SpanRecord,
        name: String,
        attributes: AttributeScope?,
        epochNanos: Long,
    ) = addOneOf(span, context.eventsPerSpan) {
        SpanFields.event(it, timeOf(epochNanos), name, attributes as AttributeBuffer?)
    }

    override fun link(
        span: SpanRecord,
        target: SpanRecord,
        attributes: AttributeScope?,
    ) = addOneOf(span, context.linksPerSpan) { SpanFields.link(it, target, attributes as AttributeBuffer?) }

    /** Adds the field that [encode] writes, unless the span has [limit] of them. */
    private inline fun addOneOf(
        span: SpanRecord,
        limit: Int,
        encode: (ProtobufWriter) -> Unit,
    ) {
        val state = threadState()
        val entry = state.writer
        entry.clear()
        encode(entry)
        span.locked {
            if (span.ended) return
            val size = span.dataSize
            val data = SpanData.withRoom(state, span.data, size, entry.size)
            if (SpanData.count(data, size, entry) < limit) append(span, data, size, entry) else store(span, data, size)
        }
    }

    override fun traceparent(span: SpanRecord): String {
        val bytes = ByteArray(TraceContext.LENGTH)
        TraceContext.write(span, bytes, 0)
        return bytes.decodeToString()
    }

    override fun writeTraceparent(
        span: SpanRecord,
        destination: ByteArray,
        offset: Int,
    ): Int {
        TraceContext.write(span, destination, offset)
        return TraceContext.LENGTH
    }

    private companion object {
        const val LOCKS = 64
        const val SAMPLED = 1
    }
}
