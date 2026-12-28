/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.LogEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord

/** Encodes the log records of one scope in the call that writes them. */
internal class SdkLogEngine(
    scope: Scope,
    private val context: SdkContext,
) : LogEngine() {
    val collector = RecordCollector(scope, context.resource, context.logBudget)
    private val queue = collector.queue

    override fun isEnabled(severityNumber: Int): Boolean =
        (severityNumber == 0 || severityNumber >= context.minimumSeverity.number) && !context.isClosed

    override fun begin(severityNumber: Int): AttributeSink? =
        if (isEnabled(severityNumber)) context.acquire(context.attributesPerLogRecord) else null

    override fun end(scope: AttributeScope) = context.release(scope)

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
        // Before the queue is locked, because a stack trace takes long to print.
        val failure = if (error != null) context.acquire(context.attributesPerLogRecord) else null
        try {
            if (error != null) failure?.describe(error, context.stackTraceLength)
            append(severityNumber, body, span, failure, attributes, severityText, eventName, epochNanos, observedEpochNanos)
        } finally {
            if (failure != null) context.release(failure)
        }
    }

    private fun append(
        severityNumber: Int,
        body: Any?,
        span: SpanRecord?,
        failure: AttributeBuffer?,
        attributes: AttributeScope?,
        severityText: String?,
        eventName: String?,
        epochNanos: Long,
        observedEpochNanos: Long,
    ) {
        val state = (attributes as AttributeBuffer?)?.owner ?: threadState()
        val recorded =
            queue.append(state.slot) { writer ->
                val now = context.clock.epochNanos()
                val time = if (epochNanos == NOW) now else epochNanos
                LogFields.description(writer, time, if (observedEpochNanos > 0) observedEpochNanos else now, severityNumber, body)
                severityText?.let { writer.string(LogFields.SEVERITY_TEXT, it) }
                eventName?.let { writer.string(LogFields.EVENT_NAME, it) }
                if (span != null && span.id != 0L) {
                    LogFields.identity(writer, span.traceHigh, span.traceLow, span.id, if (span.recorded) 1 else 0)
                }
                if (attributes != null) {
                    writer.attributes(LogFields.ATTRIBUTES, attributes)
                    if (attributes.dropped > 0) writer.varint(LogFields.DROPPED_ATTRIBUTES, attributes.dropped.toLong())
                }
                if (failure != null) writer.attributes(LogFields.ATTRIBUTES, failure)
            }
        queue.reportPressure()
        if (!recorded) context.losses.log()
    }
}
