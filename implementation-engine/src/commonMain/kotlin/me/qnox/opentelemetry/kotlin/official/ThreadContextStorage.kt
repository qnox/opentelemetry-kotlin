/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.context.CurrentContextStorage
import io.opentelemetry.kotlin.context.Scope

/**
 * Keeps the official implicit context of each thread, for code that blocks. Install it once at the start of the
 * program: `installContextStorage(ThreadContextStorage)`. Coroutines need [currentContext] and [withSpan] instead,
 * because they share threads and move between them.
 */
public object ThreadContextStorage : CurrentContextStorage {
    private val root = LinkedContext.root(this)

    override fun current(): Context = currentThreadContext() ?: root

    override fun attach(context: Context): Scope {
        val previous = currentThreadContext()
        setCurrentThreadContext(context)
        return ThreadScope(previous, context)
    }
}

private class ThreadScope(
    private val previous: Context?,
    private val attached: Context,
) : Scope {
    private var isDetached = false

    override fun detach(): Boolean {
        if (isDetached) {
            reportMisuse("Scope.detach", "The scope was already detached")
            return false
        }
        isDetached = true
        val inOrder = currentThreadContext() === attached
        if (!inOrder) reportMisuse("Scope.detach", "Another context is current. Detach scopes in the reverse order, on their own thread")
        setCurrentThreadContext(previous)
        return inOrder
    }
}

/** Null when nothing is attached on the calling thread. */
internal expect fun currentThreadContext(): Context?

internal expect fun setCurrentThreadContext(context: Context?)
