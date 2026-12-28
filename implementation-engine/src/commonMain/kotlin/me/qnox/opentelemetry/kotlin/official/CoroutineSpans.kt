/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.StatusData
import io.opentelemetry.kotlin.tracing.Tracer
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/** For `withContext` and `launch`: [currentContext] returns this context inside them. */
public fun Context.asCoroutineContextElement(): OpenTelemetryContextElement = LinkedContext.of(this)

/**
 * The context of the running coroutine. Use it in suspending code instead of `Context.current()`, which belongs to
 * the thread. Outside of any [withSpan] the two are the same.
 */
public suspend inline fun currentContext(): Context =
    coroutineContext[OpenTelemetryContextElement]?.openTelemetryContext ?: Context.current()

/** The span of the running coroutine. */
public suspend inline fun currentSpan(): Span = Span.fromContext(currentContext())

/**
 * Runs [block] in a new span, whose parent is the span of the coroutine and which is the coroutine's span inside
 * the block. The span ends with the block. An exception that ends the block is recorded, and a cancellation is not
 * an error.
 */
public suspend fun <R> Tracer.withSpan(
    name: String,
    spanKind: SpanKind = SpanKind.INTERNAL,
    block: suspend (Span) -> R,
): R =
    suspendCoroutineUninterceptedOrReturn { outer ->
        val parent = outer.context[OpenTelemetryContextElement]?.openTelemetryContext ?: Context.current()
        val ours = (this as? OfficialTracer)?.startSpan(name, parent, spanKind, outer)
        if (ours != null) {
            block.start(ours, ours, ours::complete)
        } else {
            val span = startSpan(name, parent, spanKind)
            val context = outer.context + Span.storeInContext(LinkedContext.of(parent), span).asCoroutineContextElement()
            block.start(span, SpanContinuation(outer, span, context), span::end)
        }
    }

/** Calls [ended] when the block is over before it suspends. Otherwise [completion] hears of the end. */
private inline fun <R> (suspend (Span) -> R).start(
    span: Span,
    completion: Continuation<R>,
    ended: (Throwable?) -> Unit,
): Any? {
    val result =
        try {
            startCoroutineUninterceptedOrReturn(span, completion)
        } catch (error: Throwable) {
            ended(error)
            throw error
        }
    if (result !== COROUTINE_SUSPENDED) ended(null)
    return result
}

/** Like [withSpan] for a span that has none below it: [currentSpan] does not change, which costs less. */
public suspend inline fun <R> Tracer.withLeafSpan(
    name: String,
    spanKind: SpanKind = SpanKind.INTERNAL,
    block: (Span) -> R,
): R {
    val span = startSpan(name, currentContext(), spanKind)
    var failure: Throwable? = null
    try {
        return block(span)
    } catch (error: Throwable) {
        failure = error
        throw error
    } finally {
        span.end(failure)
    }
}

private class SpanContinuation<R>(
    private val outer: Continuation<R>,
    private val span: Span,
    override val context: CoroutineContext,
) : Continuation<R> {
    override fun resumeWith(result: Result<R>) {
        span.end(result.exceptionOrNull())
        outer.resumeWith(result)
    }
}

@PublishedApi
internal fun Span.end(failure: Throwable?) {
    if (failure == null || this !is OfficialSpan) {
        if (failure != null) setStatus(StatusData.Error(failure.message))
        end()
    } else {
        endWith(failure)
    }
}
