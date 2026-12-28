/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.context.ContextKey
import io.opentelemetry.kotlin.context.Scope
import io.opentelemetry.kotlin.tracing.Span
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext

/**
 * The span of a [withSpan]. It is also the context that makes itself current, the element that carries this context
 * with the coroutine, and what the coroutine calls at the end, so that all of them are one object.
 */
internal class CoroutineSpan<R>(
    engine: SpanEngine,
    name: String,
    kindNumber: Int,
    parentIsSampled: Boolean,
    parentIsRemote: Boolean,
    parentContext: Context,
    outer: Continuation<R>,
) : OfficialSpan(engine, name, kindNumber, parentIsSampled, parentIsRemote),
    Context,
    OpenTelemetryContextElement,
    Continuation<R> {
    /** Everything but the span. It skips the parent, so that nested spans do not keep each other in memory. */
    private val base: Context = if (parentContext is CoroutineSpan<*>) parentContext.base else parentContext

    /** Null after the end. */
    private var outer: Continuation<R>? = outer

    override val openTelemetryContext: Context get() = this
    override val context: CoroutineContext = outer.context + this

    override fun resumeWith(result: Result<R>) {
        val next = checkNotNull(outer) { "resumed twice" }
        complete(result.exceptionOrNull())
        next.resumeWith(result)
    }

    /** Ends the span when its block does. */
    fun complete(failure: Throwable?) {
        outer = null
        end(failure)
    }

    @Suppress("UNCHECKED_CAST") // the key fixes the type of its value
    override fun <T> get(key: ContextKey<T>): T? = if (key === spanKey) this as T else base.get(key)

    override fun <T> set(
        key: ContextKey<T>,
        value: T?,
    ): Context = if (key === spanKey) base.set(key, value) else LinkedContext.onTopOf(this, key, value)

    override fun attach(): Scope = Span.storeInContext(base, this).attach()
}

/** The key of the span in a context. The official API keeps it to itself, but shows it to a context. */
private val spanKey: ContextKey<*> =
    KeyProbe().run {
        Span.storeInContext(this, Span.fromContext(Context.root()))
        checkNotNull(key)
    }

private class KeyProbe : Context {
    var key: ContextKey<*>? = null

    override fun <T> set(
        key: ContextKey<T>,
        value: T?,
    ): Context {
        this.key = key
        return this
    }

    @Suppress("UNCHECKED_CAST") // the key fixes the type of its value
    override fun <T> get(key: ContextKey<T>): T? = null

    override fun attach(): Scope = Context.root().attach()
}
