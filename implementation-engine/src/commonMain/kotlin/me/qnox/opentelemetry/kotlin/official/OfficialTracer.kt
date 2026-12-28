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
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.Tracer
import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.spi.RemoteSpanRecord
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord
import kotlin.coroutines.Continuation

internal class OfficialTracer(
    private val engine: SpanEngine,
) : Tracer {
    override fun enabled(): Boolean = engine.isEnabled

    override fun startSpan(
        name: String,
        parentContext: Context?,
        spanKind: SpanKind,
        startTimestamp: Long,
        spanType: String?,
        action: (SpanCreationAction.() -> Unit)?,
    ): Span {
        val parent = spanOf(parentContext)
        if (isMissing(name)) return Span.nonRecording(SpanContext.fromContext(parentContext ?: Context.current()))
        val span = OfficialSpan(engine, name, spanKind.number(), parent.isSampled(), parent is RemoteSpanRecord)
        if (!spanType.isNullOrEmpty()) {
            if (isSpanType(spanType)) span.spanType = spanType else reportMisuse("Tracer.startSpan", "Not a span type: $spanType")
        }
        engine.start(span, parent, maxOf(startTimestamp, SpanEngine.NOW))
        if (action != null) callUser("a new span") { span.action() }
        return span
    }

    /** Null without a name. */
    fun <R> startSpan(
        name: String,
        parentContext: Context,
        spanKind: SpanKind,
        outer: Continuation<R>,
    ): CoroutineSpan<R>? {
        if (isMissing(name)) return null
        val parent = spanOf(parentContext)
        val span =
            CoroutineSpan(engine, name, spanKind.number(), parent.isSampled(), parent is RemoteSpanRecord, parentContext, outer)
        engine.start(span, parent)
        return span
    }

    private fun isMissing(name: String): Boolean {
        if (name.isNotBlank()) return false
        reportMisuse("Tracer.startSpan", "Span name must not be empty")
        return true
    }

    private fun SpanRecord?.isSampled() = this != null && recorded
}

/** The syntax of the specification: a letter, and then letters, digits, `_` and `.`, at most 255 characters. */
private fun isSpanType(text: String): Boolean =
    text.length <= MAX_SPAN_TYPE && text[0].isAsciiLetter() && text.all {
        it.isAsciiLetter() || it in '0'..'9' || it == '_' || it == '.'
    }

private fun Char.isAsciiLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

private const val MAX_SPAN_TYPE = 255

/** In OTLP. */
private fun SpanKind.number(): Int =
    when (this) {
        SpanKind.INTERNAL -> 1
        SpanKind.SERVER -> 2
        SpanKind.CLIENT -> 3
        SpanKind.PRODUCER -> 4
        SpanKind.CONSUMER -> 5
    }

internal inline fun SpanEngine.withAttributes(
    noinline attributes: (AttributesMutator.() -> Unit)?,
    action: (AttributeScope?) -> Unit,
) {
    if (attributes == null) return action(null)
    val scope = begin()
    try {
        scope.fill(attributes)
        action(scope)
    } finally {
        end(scope)
    }
}
