/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class InstrumentsTest {
    @Test
    fun `a sum adds the slots up`() {
        val sum = LongSum("requests", monotonic = true)
        val series = sum.series.unattributed()
        repeat(threadSlots) { slot -> sum.add(slot, series, slot + 1L) }
        assertEquals(threadSlots * (threadSlots + 1L) / 2, sum.value(series))
    }

    @Test
    fun `only a monotonic sum ignores negative values`() {
        val counter = LongSum("counter", monotonic = true)
        counter.add(0, 0, 5)
        counter.add(0, 0, -3)
        assertEquals(5, counter.value(0))
        val upDown = LongSum("upDown", monotonic = false)
        upDown.add(0, 0, 5)
        upDown.add(1, 0, -8)
        assertEquals(-3, upDown.value(0))
    }

    @Test
    fun `a double sum ignores NaN`() {
        val counter = DoubleSum("counter", monotonic = true)
        counter.add(0, 0, 0.5)
        counter.add(1, 0, 0.25)
        counter.add(0, 0, Double.NaN)
        counter.add(0, 0, -1.0)
        assertEquals(0.75, counter.value(0))
        val upDown = DoubleSum("upDown", monotonic = false)
        upDown.add(0, 0, -1.5)
        assertEquals(-1.5, upDown.value(0))
    }

    @Test
    fun `series are independent across memory chunks`() {
        val sum = LongSum("requests", monotonic = true)
        val series = List(300) { i -> sum.series.indexOf(attributes { set("id", i.toLong()) }) }
        series.forEachIndexed { i, index -> sum.add(i % threadSlots, index, i.toLong()) }
        series.forEachIndexed { i, index -> assertEquals(i.toLong(), sum.value(index)) }
    }

    @Test
    fun `a gauge keeps the last value`() {
        val longs = LongGauge("long")
        longs.set(0, 1)
        longs.set(0, -7)
        assertEquals(-7, longs.value(0))
        val doubles = DoubleGauge("double")
        doubles.set(0, 1.5)
        doubles.set(0, 2.5)
        assertEquals(2.5, doubles.value(0))
    }

    @Test
    fun `a histogram counts a bound in the bucket below it`() {
        val histogram = Histogram("latency", bounds = doubleArrayOf(1.0, 2.0))
        listOf(0.5, 1.0, 1.5, 2.0, 9.0, Double.NaN, Double.POSITIVE_INFINITY).forEachIndexed { i, value ->
            histogram.record(i % threadSlots, 0, value)
        }
        val snapshot = histogram.newSnapshot()
        histogram.read(0, snapshot)
        assertContentEquals(longArrayOf(2, 2, 1), snapshot.counts)
        assertEquals(5, snapshot.count)
        assertEquals(14.0, snapshot.sum)
        assertEquals(0.5, snapshot.min)
        assertEquals(9.0, snapshot.max)
    }

    @Test
    fun `many bounds give the same buckets as a plain scan`() {
        val bounds = DoubleArray(37) { it * 1.5 }
        val histogram = Histogram("latency", bounds = bounds)
        val expected = LongArray(bounds.size + 1)
        for (step in -4..240) {
            val value = step * 0.25
            histogram.record(0, 0, value)
            expected[bounds.count { value > it }]++
        }
        assertContentEquals(expected, histogram.newSnapshot().also { histogram.read(0, it) }.counts)
    }

    @Test
    fun `unordered or infinite bounds are rejected`() {
        assertFailsWith<IllegalArgumentException> { Histogram("h", bounds = doubleArrayOf(1.0, 1.0)) }
        assertFailsWith<IllegalArgumentException> { Histogram("h", bounds = doubleArrayOf(1.0, Double.POSITIVE_INFINITY)) }
    }

    @Test
    fun `there is a slot for every core up to a limit`() {
        assertEquals(listOf(4, 4, 8, 16, 64, 64), listOf(1, 2, 3, 8, 32, 500).map(::slotsFor))
    }
}
