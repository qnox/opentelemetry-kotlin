/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.concurrent.atomics.AtomicInt

/**
 * The bytes that all queues of one signal may hold together, and the batches that are not sent yet. A slot takes
 * them in steps, so that threads rarely meet here.
 */
internal class ByteBudget(
    val bytes: Int = DEFAULT_BYTES,
    /** Called at most once between two calls of [relax], when the queues fill half of what the batches leave them. */
    private val onPressure: () -> Unit = {},
) {
    private val used = AtomicInt(0)
    private val pressure = AtomicInt(CALM)
    private val inBatches = AtomicInt(0)

    /** Bytes of collected batches. */
    val held: Int get() = inBatches.load()

    val isHalfUsed: Boolean
        get() {
            val held = held
            return used.load() - held >= (bytes - held) / 2
        }

    /** Returns the number of bytes taken, or 0 when nothing is left. */
    fun take(): Int {
        while (true) {
            val before = used.load()
            val taken = minOf(STEP, bytes - before).coerceAtLeast(0)
            if (taken == 0 || used.compareAndSet(before, before + taken)) {
                if (isHalfUsed) pressure.compareAndSet(CALM, PRESSED)
                return taken
            }
        }
    }

    fun giveBack(bytes: Int) {
        used.fetchAndAdd(-bytes)
    }

    /** Counts a collected batch, whether there is room or not. A negative number ends that. */
    fun hold(bytes: Int) {
        used.fetchAndAdd(bytes)
        inBatches.fetchAndAdd(bytes)
    }

    /** Recording threads call this while they hold no lock, because the listener is foreign code. */
    fun reportPressure() {
        if (pressure.load() == PRESSED && pressure.compareAndSet(PRESSED, REPORTED)) onPressure()
    }

    fun relax() = pressure.store(CALM)

    companion object {
        const val DEFAULT_BYTES = 4 shl 20
        private const val STEP = 4 shl 10
        private const val CALM = 0
        private const val PRESSED = 1
        private const val REPORTED = 2
    }
}
