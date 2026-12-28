/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BackoffTest {
    @Test
    fun `pauses double up to a maximum and vary`() {
        val zero =
            object : Random() {
                override fun nextBits(bitCount: Int) = 0
            }
        assertEquals(
            listOf(100L, 200L, 400L, 800L, 1_000L, 1_000L),
            listOf(1, 2, 3, 4, 5, 100).map(Backoff(100, 1_000, random = zero)::delay),
        )
        val delays = List(100) { Backoff(100, 1_000).delay(1) }
        assertTrue(delays.all { it in 50..100 })
        assertTrue(delays.toSet().size > 1)
    }
}
