/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Clock

class ClockTest {
    @Test
    fun `the clock reads the current time`() {
        val expected = Clock.System.now().toEpochMilliseconds()
        assertTrue(abs(systemEpochNanos() / 1_000_000 - expected) < 60_000)
    }

    @Test
    fun `the monotonic clock does not go back`() {
        var last = monotonicNanos()
        repeat(10_000) {
            val now = monotonicNanos()
            assertTrue(now >= last)
            last = now
        }
    }
}
