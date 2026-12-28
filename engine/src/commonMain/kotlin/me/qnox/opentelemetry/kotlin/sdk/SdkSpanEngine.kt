/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanKeeper
import me.qnox.opentelemetry.kotlin.spi.SpanRecord
import kotlin.coroutines.cancellation.CancellationException

/** Encodes the spans of one scope when they end. An open span is held by the code that started it, and not here. */
internal class SdkSpanEngine(
    scope: Scope,
    private val context: SdkContext,
) : SpanEngine(),
    SpanKeeper {
    val collector = RecordCollector(scope, context.resource, context.spanBudget)
    private val queue = collector.queue
    override val isEnabled: Boolean get() = !context.isClosed

    /** Guard the data of spans that several threads write to. Spans share them, so a span needs no lock of its own. */
    private val locks = Array(LOCKS) { SpinLock() }

    private fun lockOf(span: SpanRecord): SpinLock = locks[span.id.toInt() and (LOCKS - 1)]

    private inline fun <T> SpanRecord.locked(action: () -> T): T = lockOf(this).withLock(action)

    override fun start(
        span: SpanRecord,
        parent: SpanRecord?,
        startEpochNanos: Long,
    ) {
        if (parent == null || parent.id == 0L) {
            startRoot(span, startEpochNanos)
        } else {
            startChild(span, parent.traceHigh, parent.traceLow, parent.id, parent.flags, parent.isRemote, startEpochNanos)
            traceState(span, parent.traceStateHeader)
        }
    }

    override fun startRemote(
        span: SpanRecord,
        traceparent: String?,
        tracestate: String?,
    ) {
        val parent = traceparent?.let(TraceContext::parse) ?: return startRoot(span)
        startChild(span, parent.traceIdHigh, parent.traceIdLow, parent.spanId, parent.flags, true)
        traceState(span, tracestate)
    }

    override fun startDecided(
        span: SpanRecord,
        context: SpanRecord,
        parent: SpanRecord?,
        isRecorded: Boolean,
        startEpochNanos: Long,
    ) {
        val hasParent = parent != null && parent.id != 0L
        val traceFlags = context.flags and SpanRecord.TRACE_FLAGS
        val flags = if (hasParent) childFlags(traceFlags, parent.sampled, parent.isRemote) else traceFlags
        started(span, context.traceHigh, context.traceLow, context.id, if (hasParent) parent.id else 0, flags)
        traceState(span, context.traceStateHeader)
        if (isRecorded && !this.context.isClosed) recording(span, timeOf(startEpochNanos))
    }

    private fun startRoot(
        span: SpanRecord,
        startEpochNanos: Long = NOW,
    ) {
        val ids = threadState().ids
        val high = ids.nextHigh()
        val low = ids.next()
        val sampled = context.sampler.samplesRoot(low)
        started(span, high, low, ids.next(), 0, SpanRecord.RANDOM_TRACE_ID or if (sampled) SpanRecord.SAMPLED else 0)
        startRecording(span, startEpochNanos)
    }

    private fun startChild(
        span: SpanRecord,
        traceHigh: Long,
        traceLow: Long,
        parentId: Long,
        parentFlags: Int,
        parentIsRemote: Boolean,
        startEpochNanos: Long = NOW,
    ) {
        val parentIsSampled = parentFlags and SpanRecord.SAMPLED != 0
        val sampled = if (context.sampler.samplesChild(parentIsSampled, traceLow)) SpanRecord.SAMPLED else 0
        val traceFlags = parentFlags and SpanRecord.RANDOM_TRACE_ID or sampled
        val flags = childFlags(traceFlags, parentIsSampled, parentIsRemote)
        started(span, traceHigh, traceLow, threadState().ids.next(), parentId, flags)
        startRecording(span, startEpochNanos)
    }

    private fun childFlags(
        traceFlags: Int,
        parentIsSampled: Boolean,
        parentIsRemote: Boolean,
    ): Int {
        val remote = if (parentIsRemote) SpanRecord.PARENT_IS_REMOTE else 0
        val sampled = if (parentIsSampled) SpanRecord.PARENT_IS_SAMPLED else 0
        return traceFlags or SpanRecord.HAS_PARENT or remote or sampled
    }

    private fun startRecording(
        span: SpanRecord,
        startEpochNanos: Long,
    ) {
        if (span.sampled && !context.isClosed) recording(span, timeOf(startEpochNanos))
    }

    private fun timeOf(epochNanos: Long): Long = if (epochNanos == NOW) context.clock.epochNanos() else epochNanos

    override fun end(
        span: SpanRecord,
        failure: Throwable?,
        endEpochNanos: Long,
    ) {
        if (failure != null && span.recorded) describe(span, failure)
        val state = threadState()
        // A clock that was set back must not make the span end before it started.
        val end = if (endEpochNanos == NOW) maxOf(timeOf(NOW), span.startNanos) else endEpochNanos
        val recorded =
            span.locked {
                if (span.ended) return
                val isLost = span.recorded && span.sampled && !context.isClosed && !queue.append(state.slot) { encode(span, end, it) }
                val data = span.data
                ended(span)
                // Under the lock, and only once the span has let go of it: no late call can reach the array.
                if (data != null) state.recycleSpanBuffer(data)
                !isLost
            }
        queue.reportPressure()
        if (!recorded) context.losses.span()
    }

    override fun close(span: SpanRecord) {
        val state = threadState()
        span.locked {
            if (span.ended) return
            val data = span.data
            val content = content(data, span.dataSize)
            ended(span)
            if (content != null) store(span, content, content.size)
            if (data != null) state.recycleSpanBuffer(data)
        }
    }

    override fun content(span: SpanRecord): ByteArray? =
        span.locked { if (span.ended) span.data else content(span.data, span.dataSize) }

    private fun content(
        data: ByteArray?,
        size: Int,
    ): ByteArray? = if (size == 0) null else data?.copyOf(size)

    override fun lock(span: SpanRecord) = lockOf(span).lock()

    override fun unlock(span: SpanRecord) = lockOf(span).unlock()

    override fun currentThread(): Any = threadState()

    /** A cancelled coroutine has not failed. */
    override fun describe(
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
        end: Long,
        writer: ProtobufWriter,
    ) {
        SpanFields.identity(writer, span.traceHigh, span.traceLow, span.id, span.parentId)
        span.traceStateHeader?.let { writer.string(SpanFields.TRACE_STATE, it) }
        SpanFields.description(writer, span.spanName, span.kindNumber, span.startNanos, end)
        span.data?.let { writer.raw(it, span.dataSize) }
        if (span.statusNumber != 0) SpanFields.status(writer, span.statusNumber, span.statusMessage?.ifEmpty { null })
        writer.count(SpanFields.DROPPED_ATTRIBUTES, span.droppedAttributes)
        writer.count(SpanFields.DROPPED_EVENTS, span.droppedEvents)
        writer.count(SpanFields.DROPPED_LINKS, span.droppedLinks)
        writer.fixed32(SpanFields.FLAGS, span.flags and SpanRecord.OTLP_FLAGS)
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
            span.droppedAttributes++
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
        val attributes = context.acquire(context.attributesPerEvent)
        try {
            event(span, "exception", attributes.describe(error, context.stackTraceLength))
        } finally {
            context.release(attributes)
        }
    }

    override fun beginEvent(span: SpanRecord): AttributeSink? {
        if (!hasRoom(span, SpanFields.EVENTS, context.eventsPerSpan) { span.droppedEvents++ }) return null
        return context.acquire(context.attributesPerEvent)
    }

    override fun beginLink(span: SpanRecord): AttributeSink? {
        if (!hasRoom(span, SpanFields.LINKS, context.linksPerSpan) { span.droppedLinks++ }) return null
        return context.acquire(context.attributesPerLink)
    }

    private inline fun hasRoom(
        span: SpanRecord,
        field: Int,
        limit: Int,
        onFull: () -> Unit,
    ): Boolean =
        span.locked {
            val data = span.data
            val isFull = !span.ended && data != null && SpanData.count(data, span.dataSize, SpanData.firstByte(field)) >= limit
            if (isFull) onFull()
            !isFull
        }

    override fun end(scope: AttributeScope) = context.release(scope)

    override fun event(
        span: SpanRecord,
        name: String,
        attributes: AttributeScope?,
        epochNanos: Long,
    ) = addOneOf(span, context.eventsPerSpan, { span.droppedEvents++ }) {
        SpanFields.event(it, timeOf(epochNanos), name, attributes as AttributeBuffer?)
    }

    override fun link(
        span: SpanRecord,
        target: SpanRecord,
        attributes: AttributeScope?,
    ) = addOneOf(span, context.linksPerSpan, { span.droppedLinks++ }) {
        SpanFields.link(it, target, attributes as AttributeBuffer?)
    }

    /** Adds the field that [encode] writes, or calls [onFull] when the span has [limit] of them. */
    private inline fun addOneOf(
        span: SpanRecord,
        limit: Int,
        onFull: () -> Unit,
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
            if (SpanData.count(data, size, entry.buffer[0]) < limit) {
                append(span, data, size, entry)
            } else {
                store(span, data, size)
                onFull()
            }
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
    }
}
