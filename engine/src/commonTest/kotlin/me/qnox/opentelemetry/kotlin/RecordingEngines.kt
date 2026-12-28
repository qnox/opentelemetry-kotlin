/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.LogEngine
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord

/** Lists the attributes it receives, like `a=1 b=x`. */
class RecordingScope : AttributeSink() {
    private val attributes = mutableListOf<String>()

    override fun set(
        key: String,
        value: String,
    ) {
        attributes += "$key=$value"
    }

    override fun set(
        key: String,
        value: Long,
    ) {
        attributes += "$key=$value"
    }

    override fun set(
        key: String,
        value: Double,
    ) {
        attributes += "$key=${value}d"
    }

    override fun set(
        key: String,
        value: Boolean,
    ) {
        attributes += "$key=$value"
    }

    override fun setStructured(
        key: String,
        value: Any?,
    ) {
        attributes += "$key=$value"
    }

    override fun toString(): String = attributes.joinToString(" ", "{", "}")
}

/** Writes every call that matters into [calls]. */
class RecordingMetricEngine(
    private val calls: MutableList<String>,
    private val enabled: Boolean = true,
) : MetricEngine() {
    private var instruments = 0

    override fun instrument(
        kind: InstrumentKind,
        isDouble: Boolean,
        name: String,
        unit: String,
        description: String,
        boundaries: DoubleArray?,
    ): Int {
        calls += listOf("create", kind, if (isDouble) "double" else "long", name, unit, description, boundaries?.toList()).joinToString(" ")
        return ++instruments
    }

    override fun observable(
        kind: InstrumentKind,
        name: String,
        unit: String,
        description: String,
        long: (LongObserver.() -> Unit)?,
        double: (DoubleObserver.() -> Unit)?,
    ): Registration {
        calls += listOf("observe", kind, if (long != null) "long" else "double", name, unit, description).joinToString(" ")
        check((long == null) != (double == null))
        return Registration { calls += "close $name" }
    }

    override fun onCollect(action: (now: Long) -> Unit): Registration = Registration { }

    override fun isEnabled(instrument: Int): Boolean = enabled

    override fun begin(instrument: Int): AttributeSink? = if (enabled) RecordingScope() else null

    override fun beginBind(instrument: Int): AttributeSink = RecordingScope()

    override fun end(scope: AttributeScope) {
        calls += "end"
    }

    override fun recordLong(
        instrument: Int,
        value: Long,
        attributes: AttributeScope?,
    ) {
        calls += "$instrument: $value $attributes"
    }

    override fun recordDouble(
        instrument: Int,
        value: Double,
        attributes: AttributeScope?,
    ) {
        calls += "$instrument: ${value}d $attributes"
    }

    override fun bind(
        instrument: Int,
        attributes: AttributeScope,
    ): Long {
        calls += "bind $instrument $attributes"
        return instrument * 100L
    }

    override fun recordBoundLong(
        series: Long,
        value: Long,
    ) {
        calls += "series $series: $value"
    }

    override fun recordBoundDouble(
        series: Long,
        value: Double,
    ) {
        calls += "series $series: ${value}d"
    }
}

class RecordingLogEngine(
    private val calls: MutableList<String>,
) : LogEngine() {
    override fun isEnabled(severityNumber: Int): Boolean = severityNumber >= Severity.Debug.number

    override fun begin(severityNumber: Int): AttributeSink? = if (isEnabled(severityNumber)) RecordingScope() else null

    override fun end(scope: AttributeScope) {
        calls += "end"
    }

    override fun emit(
        severityNumber: Int,
        body: Any?,
        span: SpanRecord?,
        error: Throwable?,
        attributes: AttributeScope?,
        severityText: String?,
        eventName: String?,
        epochNanos: Long,
        observedEpochNanos: Long,
    ) {
        calls += "${Severity.entries.first { it.number == severityNumber }} $body span=${span?.id} error=${error?.message} $attributes"
    }
}

class RecordingSpanEngine(
    private val calls: MutableList<String>,
    private val sampled: Boolean = true,
) : SpanEngine() {
    override val isEnabled: Boolean get() = sampled
    private var spans = 0L

    override fun start(
        span: SpanRecord,
        parent: SpanRecord?,
        startEpochNanos: Long,
    ) {
        calls += "start ${span.spanName} parent=${parent?.id} ${(span as Span).kind}"
        started(span, 1, 2, ++spans, parent?.id ?: 0)
        if (sampled) recording(span, 10)
    }

    override fun startDecided(
        span: SpanRecord,
        context: SpanRecord,
        parent: SpanRecord?,
        isRecorded: Boolean,
        startEpochNanos: Long,
    ) = start(span, parent, startEpochNanos)

    override fun startRemote(
        span: SpanRecord,
        traceparent: String?,
        tracestate: String?,
    ) {
        calls += "start ${span.spanName} remote=$traceparent,$tracestate ${(span as Span).kind}"
        started(span, 1, 2, ++spans, 0)
        traceState(span, tracestate)
        if (sampled) recording(span, 10)
    }

    override fun end(
        span: SpanRecord,
        failure: Throwable?,
        endEpochNanos: Long,
    ) {
        calls += "end ${span.id} failure=${failure?.message}"
        ended(span)
    }

    override fun set(
        span: SpanRecord,
        key: String,
        value: String,
    ) {
        calls += "${span.id} $key=$value"
    }

    override fun set(
        span: SpanRecord,
        key: String,
        value: Long,
    ) {
        calls += "${span.id} $key=$value"
    }

    override fun set(
        span: SpanRecord,
        key: String,
        value: Double,
    ) {
        calls += "${span.id} $key=${value}d"
    }

    override fun set(
        span: SpanRecord,
        key: String,
        value: Boolean,
    ) {
        calls += "${span.id} $key=$value"
    }

    override fun setStructured(
        span: SpanRecord,
        key: String,
        value: Any?,
    ) {
        calls += "${span.id} $key=$value"
    }

    override fun exception(
        span: SpanRecord,
        error: Throwable,
    ) {
        calls += "${span.id} exception ${error.message}"
    }

    override fun beginEvent(span: SpanRecord): AttributeSink = RecordingScope()

    override fun beginLink(span: SpanRecord): AttributeSink = RecordingScope()

    override fun end(scope: AttributeScope) {
        calls += "end event"
    }

    override fun event(
        span: SpanRecord,
        name: String,
        attributes: AttributeScope?,
        epochNanos: Long,
    ) {
        calls += "${span.id} event $name $attributes"
    }

    override fun link(
        span: SpanRecord,
        target: SpanRecord,
        attributes: AttributeScope?,
    ) {
        calls += "${span.id} link ${target.id} $attributes"
    }

    override fun traceparent(span: SpanRecord): String? = if (span.recorded) "parent-${span.id}" else null

    override fun writeTraceparent(
        span: SpanRecord,
        destination: ByteArray,
        offset: Int,
    ): Int {
        destination[offset] = span.id.toByte()
        return 1
    }
}
