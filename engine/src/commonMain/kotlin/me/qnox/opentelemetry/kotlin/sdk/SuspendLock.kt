/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

/** A lock whose holder may suspend. A waiting coroutine reacts to its cancellation only once it has the lock. */
internal class SuspendLock {
    private val guard = SpinLock()
    private var isLocked = false
    private val waiting = ArrayDeque<Continuation<Unit>>()

    fun tryLock(): Boolean =
        guard.withLock {
            val free = !isLocked
            isLocked = true
            free
        }

    suspend fun lock() {
        if (tryLock()) return
        suspendCoroutine { continuation ->
            val free =
                guard.withLock {
                    val free = !isLocked
                    if (free) isLocked = true else waiting += continuation
                    free
                }
            if (free) continuation.resume(Unit)
        }
    }

    /** Hands the lock to the coroutine that has waited longest. */
    fun unlock() {
        val next =
            guard.withLock {
                waiting.removeFirstOrNull().also { if (it == null) isLocked = false }
            }
        next?.resume(Unit)
    }
}
