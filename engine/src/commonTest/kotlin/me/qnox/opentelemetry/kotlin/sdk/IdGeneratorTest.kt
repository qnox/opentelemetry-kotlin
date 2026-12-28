/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class IdGeneratorTest {
    @Test
    fun `ids follow the published SplitMix64 sequence`() {
        val ids = IdGenerator(high = 0, low = 1234567)
        assertEquals(listOf(6457827717110365317, 3203168211198807973), listOf(ids.next(), ids.next()))
        assertEquals(-2152535657050944081, ids.nextHigh())
    }

    @Test
    fun `an id is never zero`() {
        // The state that comes before 0, for which the generator returns 0.
        val ids = IdGenerator(high = 0, low = 0x61c8864680b583eb)
        assertNotEquals(0, ids.next())
    }
}
