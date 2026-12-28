/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.spi.SpanEngine

/** Starts the spans of one library. The parent of a span is always visible in the call. */
public class Tracer(
    @PublishedApi internal val engine: SpanEngine,
) {
    /**
     * Runs [block] in a new span and ends the span with it, however the block ends.
     * [parent] has no default on purpose: pass the enclosing span, or `null` to start a new trace.
     */
    public inline fun <R> withSpan(
        name: String,
        parent: Span?,
        kind: SpanKind = SpanKind.Internal,
        block: (Span) -> R,
    ): R {
        val span = Span(engine, name, kind)
        engine.start(span, parent)
        return engine.run(span, block)
    }

    /** A span whose parent comes from incoming headers. [header] returns the value of a header, or null. */
    public inline fun <R> withSpan(
        name: String,
        header: (name: String) -> String?,
        kind: SpanKind = SpanKind.Server,
        block: (Span) -> R,
    ): R {
        val span = Span(engine, name, kind)
        engine.startRemote(span, header("traceparent"), header("tracestate"))
        return engine.run(span, block)
    }

    /** For a lifetime that a block cannot express. The caller must call [Span.end]. */
    public fun startSpan(
        name: String,
        parent: Span?,
        kind: SpanKind = SpanKind.Internal,
    ): Span {
        val span = Span(engine, name, kind)
        engine.start(span, parent)
        return span
    }
}

@PublishedApi
internal inline fun <R> SpanEngine.run(
    span: Span,
    block: (Span) -> R,
): R {
    var failure: Throwable? = null
    try {
        return block(span)
    } catch (error: Throwable) {
        failure = error
        throw error
    } finally {
        end(span, failure)
    }
}
