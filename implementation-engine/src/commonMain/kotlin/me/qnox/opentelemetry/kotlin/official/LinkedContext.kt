/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.context.ContextKey
import io.opentelemetry.kotlin.context.CurrentContextStorage
import io.opentelemetry.kotlin.context.Scope

/**
 * A [Context] that is one object for each value, where the official one copies a map. It is its own element of a
 * coroutine context, which saves another object.
 */
internal class LinkedContext private constructor(
    private val name: ContextKey<*>?,
    private val value: Any?,
    /** Null for the first one. */
    private val next: LinkedContext?,
    /** What to ask for keys that no link has. */
    private val base: Context,
    /** Where [attach] makes this current, or null for the installed storage. */
    private val storage: CurrentContextStorage?,
) : Context,
    OpenTelemetryContextElement {
    override val openTelemetryContext: Context get() = this

    override fun <T> set(
        key: ContextKey<T>,
        value: T?,
    ): Context = LinkedContext(key, value, without(key), base, storage)

    /** So that a chain never holds a value that no one can read, nor grows with it. */
    private fun without(key: ContextKey<*>): LinkedContext? =
        when {
            name == null -> null
            name == key -> next
            next == null -> this
            else -> next.without(key).let { if (it === next) this else LinkedContext(name, value, it, base, storage) }
        }

    @Suppress("UNCHECKED_CAST") // the key fixes the type of its value
    override fun <T> get(key: ContextKey<T>): T? {
        var link: LinkedContext? = this
        while (link != null) {
            if (link.name == key) return link.value as T?
            link = link.next
        }
        return base.get(key)
    }

    override fun attach(): Scope = if (storage != null) storage.attach(this) else copyTo(base).attach()

    @Suppress("UNCHECKED_CAST") // the key fixes the type of its value
    private fun copyTo(target: Context): Context {
        val rest = next?.copyTo(target) ?: target
        return if (name == null) rest else rest.set(name as ContextKey<Any>, value)
    }

    companion object {
        fun root(storage: CurrentContextStorage?) = LinkedContext(null, null, null, Context.root(), storage)

        private val UNSTORED = root(null)

        /** [context] with one more value, for a context that is of another class. */
        fun <T> onTopOf(
            context: Context,
            key: ContextKey<T>,
            value: T?,
        ) = LinkedContext(key, value, null, context, null)

        fun of(context: Context): LinkedContext =
            when {
                context is LinkedContext -> context
                context === Context.root() -> UNSTORED
                else -> LinkedContext(null, null, null, context, null)
            }
    }
}
