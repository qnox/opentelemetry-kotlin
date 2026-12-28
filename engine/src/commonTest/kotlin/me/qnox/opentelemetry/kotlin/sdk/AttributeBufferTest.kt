/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AttributeBufferTest {
    @Test
    fun `the order of the attributes does not matter`() {
        val one =
            attributes {
                set("pool", "a")
                set("status", 200L)
                set("load", 0.5)
                set("cached", true)
            }
        val other =
            attributes {
                set("cached", true)
                set("load", 0.5)
                set("status", 200L)
                set("pool", "a")
            }
        assertEquals(one.hash, other.hash)
        assertTrue(one.sameAttributes(other))
    }

    @Test
    fun `a key set twice keeps its last value`() {
        val twice =
            attributes {
                set("pool", "a")
                set("status", 1L)
                set("pool", "b")
            }
        val once =
            attributes {
                set("pool", "b")
                set("status", 1L)
            }
        assertEquals(2, twice.size)
        assertEquals("b", twice.string(0))
        assertEquals(once.hash, twice.hash)
        assertTrue(once.sameAttributes(twice))
    }

    @Test
    fun `sets that differ in a key or a value or a type are different`() {
        val base = attributes { set("a", 1L) }
        val others =
            listOf(
                attributes { },
                attributes { set("a", 2L) },
                attributes { set("b", 1L) },
                attributes { set("a", "1") },
                attributes { set("a", true) },
                attributes { set("a", Double.fromBits(1)) },
                attributes {
                    set("a", 1L)
                    set("b", 1L)
                },
            )
        others.forEach { assertFalse(base.sameAttributes(it)) }
    }

    @Test
    fun `sets with equal hashes are still compared`() {
        // "Aa" and "BB" have the same hash code
        val one = attributes { set("key", "Aa") }
        val other = attributes { set("key", "BB") }
        assertEquals(one.hash, other.hash)
        assertFalse(one.sameAttributes(other))
        assertFalse(attributes { set("Aa", 1L) }.sameAttributes(attributes { set("BB", 1L) }))
    }

    @Test
    fun `an empty key is ignored`() {
        assertEquals(0, attributes { set("", "value") }.size)
    }

    @Test
    fun `it grows and a copy keeps the values when the original is reused`() {
        val buffer = attributes { repeat(40) { set("key$it", it.toLong()) } }
        val copy = buffer.copy()
        buffer.clear()
        buffer.set("other", "x")
        assertEquals(40, copy.size)
        repeat(40) {
            assertEquals("key$it", copy.key(it))
            assertEquals(it.toLong(), copy.bits(it))
        }
    }

    @Test
    fun `scratch buffers nest`() {
        val state = ThreadState(slot = 0)
        val outer = state.acquireAttributes()
        outer.set("outer", 1L)
        state.acquireAttributes().set("inner", 2L)
        state.releaseAttributes()
        assertEquals("outer", outer.key(0))
        state.releaseAttributes()
        assertTrue(outer === state.acquireAttributes())
        assertEquals(0, outer.size)
    }

    @Test
    fun `attributes beyond the limit are dropped and long strings are cut`() {
        val buffer = AttributeBuffer()
        buffer.limit(size = 2, valueLength = 3)
        buffer.set("a", "12345")
        buffer.set("b", "12\uD83D\uDE0034")
        buffer.set("c", 1L)
        buffer.set("a", "123")
        assertEquals(2 to 1, buffer.size to buffer.dropped)
        assertEquals(listOf("123", "12\uD83D\uDE00"), listOf(buffer.string(0), buffer.string(1)))
        buffer.clear()
        repeat(9) { buffer.set("key$it", "12345") }
        assertEquals(9 to 0, buffer.size to buffer.dropped)
        assertEquals("12345", buffer.string(8))
    }
}
