/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.internal

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.DoubleObserver
import me.qnox.opentelemetry.kotlin.LongObserver
import me.qnox.opentelemetry.kotlin.Registration
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.LogEngine
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord

internal object NoopRegistration : Registration {
    override fun close() = Unit
}

internal object NoopMetricEngine : MetricEngine() {
    override fun instrument(
        kind: InstrumentKind,
        isDouble: Boolean,
        name: String,
        unit: String,
        description: String,
        boundaries: DoubleArray?,
    ): Int = 0

    override fun observable(
        kind: InstrumentKind,
        name: String,
        unit: String,
        description: String,
        long: (LongObserver.() -> Unit)?,
        double: (DoubleObserver.() -> Unit)?,
    ): Registration = NoopRegistration

    override fun onCollect(action: (now: Long) -> Unit): Registration = NoopRegistration

    override fun isEnabled(instrument: Int) = false

    override fun begin(instrument: Int): AttributeSink? = null

    override fun beginBind(instrument: Int): AttributeSink = NoopScope

    override fun end(scope: AttributeScope) = Unit

    override fun recordLong(
        instrument: Int,
        value: Long,
        attributes: AttributeScope?,
    ) = Unit

    override fun recordDouble(
        instrument: Int,
        value: Double,
        attributes: AttributeScope?,
    ) = Unit

    override fun bind(
        instrument: Int,
        attributes: AttributeScope,
    ): Long = 0

    override fun recordBoundLong(
        series: Long,
        value: Long,
    ) = Unit

    override fun recordBoundDouble(
        series: Long,
        value: Double,
    ) = Unit
}

internal object NoopScope : AttributeSink() {
    override fun set(
        key: String,
        value: String,
    ) = Unit

    override fun set(
        key: String,
        value: Long,
    ) = Unit

    override fun set(
        key: String,
        value: Double,
    ) = Unit

    override fun set(
        key: String,
        value: Boolean,
    ) = Unit

    override fun setStructured(
        key: String,
        value: Any?,
    ) = Unit
}

internal object NoopSpanEngine : SpanEngine() {
    override val isEnabled: Boolean get() = false

    override fun start(
        span: SpanRecord,
        parent: SpanRecord?,
        startEpochNanos: Long,
    ) = Unit

    override fun startDecided(
        span: SpanRecord,
        context: SpanRecord,
        parent: SpanRecord?,
        isRecorded: Boolean,
        startEpochNanos: Long,
    ) = Unit

    override fun startRemote(
        span: SpanRecord,
        traceparent: String?,
        tracestate: String?,
    ) = Unit

    override fun end(
        span: SpanRecord,
        failure: Throwable?,
        endEpochNanos: Long,
    ) = Unit

    override fun set(
        span: SpanRecord,
        key: String,
        value: String,
    ) = Unit

    override fun set(
        span: SpanRecord,
        key: String,
        value: Long,
    ) = Unit

    override fun set(
        span: SpanRecord,
        key: String,
        value: Double,
    ) = Unit

    override fun set(
        span: SpanRecord,
        key: String,
        value: Boolean,
    ) = Unit

    override fun setStructured(
        span: SpanRecord,
        key: String,
        value: Any?,
    ) = Unit

    override fun exception(
        span: SpanRecord,
        error: Throwable,
    ) = Unit

    override fun beginEvent(span: SpanRecord): AttributeSink = NoopScope

    override fun beginLink(span: SpanRecord): AttributeSink = NoopScope

    override fun end(scope: AttributeScope) = Unit

    override fun event(
        span: SpanRecord,
        name: String,
        attributes: AttributeScope?,
        epochNanos: Long,
    ) = Unit

    override fun link(
        span: SpanRecord,
        target: SpanRecord,
        attributes: AttributeScope?,
    ) = Unit

    override fun traceparent(span: SpanRecord): String? = null

    override fun writeTraceparent(
        span: SpanRecord,
        destination: ByteArray,
        offset: Int,
    ): Int = 0
}

internal object NoopLogEngine : LogEngine() {
    override fun isEnabled(severityNumber: Int) = false

    override fun begin(severityNumber: Int): AttributeSink? = null

    override fun end(scope: AttributeScope) = Unit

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
    ) = Unit
}
