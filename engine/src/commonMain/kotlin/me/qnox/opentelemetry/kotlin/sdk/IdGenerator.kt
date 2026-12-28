/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/** Random ids for the spans of one thread, from two SplitMix64 generators. Ids are unique, not secret. */
internal class IdGenerator(
    private var high: Long,
    private var low: Long,
) {
    /** The specification forbids an id of zero. */
    fun next(): Long {
        while (true) {
            low += GAMMA
            val id = mix(low)
            if (id != 0L) return id
        }
    }

    fun nextHigh(): Long {
        high += GAMMA
        return mix(high)
    }

    private fun mix(state: Long): Long {
        val first = (state xor (state ushr 30)) * -0x40a7b892e31b1a47
        val second = (first xor (first ushr 27)) * -0x6b2fb644ecceee15
        return second xor (second ushr 31)
    }

    private companion object {
        const val GAMMA = -0x61c8864680b583ebL
    }
}
