/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.random.Random

/** Waiting times between attempts: they double from [initialNanos] to [maxNanos], minus up to a half at random. */
internal class Backoff(
    private val initialNanos: Long = 1_000_000_000,
    private val maxNanos: Long = 30_000_000_000,
    /** A batch is given up after this many attempts, by default three to five minutes. */
    val maxAttempts: Int = 14,
    private val random: Random = Random,
) {
    fun delay(failures: Int): Long {
        val full = minOf(initialNanos shl (failures - 1).coerceIn(0, MAX_DOUBLINGS), maxNanos)
        return full - random.nextLong(full / 2 + 1)
    }

    private companion object {
        /** Keeps the shift from overflowing. */
        const val MAX_DOUBLINGS = 20
    }
}
