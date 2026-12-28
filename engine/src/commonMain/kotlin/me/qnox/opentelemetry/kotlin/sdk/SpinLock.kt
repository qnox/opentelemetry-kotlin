/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.concurrent.atomics.AtomicIntArray

/**
 * For critical sections of well under a microsecond. It allocates nothing after construction, and its
 * state shares no cache line with other objects.
 */
internal class SpinLock {
    private val state = AtomicIntArray(PADDED_INTS)

    fun lock() {
        var attempts = 0
        while (!state.compareAndSetAt(PADDED_INDEX, FREE, HELD)) {
            if (++attempts % ATTEMPTS_BEFORE_YIELD == 0) yieldThread()
        }
    }

    fun unlock() {
        state.storeAt(PADDED_INDEX, FREE)
    }

    inline fun <T> withLock(action: () -> T): T {
        lock()
        try {
            return action()
        } finally {
            unlock()
        }
    }

    private companion object {
        const val FREE = 0
        const val HELD = 1
        const val ATTEMPTS_BEFORE_YIELD = 64
    }
}

/** An `Int` at [PADDED_INDEX] of an array of this size has its cache line to itself (64-byte lines). */
internal const val PADDED_INTS = 32
internal const val PADDED_INDEX = 16
