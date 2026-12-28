/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanCreationAction
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.Tracer
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import kotlin.concurrent.Volatile
import kotlin.coroutines.Continuation

internal class OfficialTracer(
    private val engine: SpanEngine,
    private val name: String,
    private val errors: SdkErrorHandler = ProcessErrors,
    /** Null when the engine decides. */
    private val decider: SpanDecider? = null,
) : Tracer {
    private val source = SpanSource(engine, errors)

    @Volatile private var hasReportedSpanType = false

    override fun enabled(): Boolean = engine.isEnabled

    override fun startSpan(
        name: String,
        parentContext: Context?,
        spanKind: SpanKind,
        startTimestamp: Long,
        spanType: String?,
        action: (SpanCreationAction.() -> Unit)?,
    ): Span {
        errors.callUser("Tracer.startSpan") {
            val context = parentContext ?: Context.current()
            if (!canStart(name)) return withoutRecording(context)
            val startNanos = maxOf(startTimestamp, SpanEngine.NOW)
            if (decider != null) return decided(decider, name, context, spanKind, startNanos, spanType, action)
            val span = OfficialSpan(source, name, spanKind.number())
            span.spanType = checkedSpanType(spanType)
            engine.start(span, spanOf(context), startNanos)
            if (action != null) errors.callUser("a new span") { span.action() }
            return span
        }
        return withoutRecording(Context.root())
    }

    private fun decided(
        decider: SpanDecider,
        name: String,
        context: Context,
        spanKind: SpanKind,
        startNanos: Long,
        spanType: String?,
        action: (SpanCreationAction.() -> Unit)?,
    ): Span {
        val parent = SpanContext.fromContext(context)
        val checkedType = checkedSpanType(spanType)
        val decision = decider.decide(name, context, parent, spanKind, action)
        if (!decision.isRecorded) return Span.nonRecording(decision.context, parent)
        val span = DecidedSpan(source, name, spanKind.number(), parent)
        span.spanType = checkedType
        engine.startDecided(span, decision.context.recordOrZero(), parent.record(), true, startNanos)
        span.droppedAttributes = decision.droppedAttributes
        span.droppedLinks = decision.droppedLinks
        if (span.hasDropped) span.reportDrop("Tracer.startSpan", if (span.droppedAttributes > 0) "Attribute" else "Link")
        decision.describe(span)
        return span
    }

    /** Null when no span can start. */
    fun <R> startSpan(
        name: String,
        parentContext: Context,
        spanKind: SpanKind,
        outer: Continuation<R>,
    ): CoroutineSpan<R>? {
        if (decider != null || !canStart(name)) return null
        val span = CoroutineSpan(source, name, spanKind.number(), parentContext, outer)
        engine.start(span, spanOf(parentContext))
        return span
    }

    private fun canStart(name: String): Boolean {
        if (!engine.isEnabled) return false
        if (name.isBlank()) errors.reportMisuse("Tracer.startSpan", "Span name must be non-empty")
        return name.isNotBlank()
    }

    /** The parent goes on in place of the span that cannot start. */
    private fun withoutRecording(context: Context): Span = Span.nonRecording(SpanContext.fromContext(context))

    private fun checkedSpanType(spanType: String?): String? {
        if (spanType.isNullOrEmpty() || isSpanType(spanType)) return spanType?.ifEmpty { null }
        if (!hasReportedSpanType) {
            hasReportedSpanType = true
            val start = spanType.take(MAX_REPORTED_SPAN_TYPE)
            errors.reportMisuse(
                "Tracer.startSpan",
                "Span type '$start' from tracer '$name' is invalid; creating the span without a span type. $SPAN_TYPE_SYNTAX " +
                    "Later invalid span types from this tracer are not reported.",
            )
        }
        return null
    }
}

/** A span whose parent may differ from it in more than its id, because the program decided about its context. */
private class DecidedSpan(
    source: SpanSource,
    name: String,
    kindNumber: Int,
    override val parent: SpanContext,
) : OfficialSpan(source, name, kindNumber)

/** The syntax of the specification: a letter, and then letters, digits, `_` and `.`, at most 255 characters. */
private fun isSpanType(text: String): Boolean =
    text.length <= MAX_SPAN_TYPE && text[0].isAsciiLetter() && text.all {
        it.isAsciiLetter() || it in '0'..'9' || it == '_' || it == '.'
    }

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

private const val MAX_SPAN_TYPE = 255
private const val MAX_REPORTED_SPAN_TYPE = 64
private const val SPAN_TYPE_SYNTAX =
    "Span types must be 1-$MAX_SPAN_TYPE ASCII characters, start with a letter, and contain only ASCII letters, digits, '_', and '.'."

/** In OTLP. */
private fun SpanKind.number(): Int =
    when (this) {
        SpanKind.INTERNAL -> 1
        SpanKind.SERVER -> 2
        SpanKind.CLIENT -> 3
        SpanKind.PRODUCER -> 4
        SpanKind.CONSUMER -> 5
    }
