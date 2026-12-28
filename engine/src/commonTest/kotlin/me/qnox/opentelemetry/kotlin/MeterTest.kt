/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MeterTest {
    private val calls = mutableListOf<String>()
    private val meter = Meter(RecordingMetricEngine(calls))

    private fun assertCalls(vararg expected: String) {
        assertEquals(expected.toList(), calls)
        calls.clear()
    }

    @Test
    fun `instruments pass on what they are`() {
        meter.longCounter("a", "By", "Bytes")
        meter.doubleCounter("b")
        meter.longUpDownCounter("c")
        meter.doubleUpDownCounter("d")
        meter.longHistogram("e", boundaries = doubleArrayOf(1.5))
        meter.doubleHistogram("f")
        meter.longGauge("g")
        meter.doubleGauge("h")
        assertCalls(
            "create Counter long a By Bytes null",
            "create Counter double b   null",
            "create UpDownCounter long c   null",
            "create UpDownCounter double d   null",
            "create Histogram long e   [1.5]",
            "create Histogram double f   null",
            "create Gauge long g   null",
            "create Gauge double h   null",
        )
    }

    @Test
    fun `long counters record with and without attributes`() {
        val instrument = meter.longCounter("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.add(1)
        instrument.add(2) { set("k", 1) }
        instrument.bind { set("k", "v") }.add(3)
        assertCalls("1: 1 null", "1: 2 {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3")
    }

    @Test
    fun `long up-down counters record with and without attributes`() {
        val instrument = meter.longUpDownCounter("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.add(1)
        instrument.add(2) { set("k", 1) }
        instrument.bind { set("k", "v") }.add(3)
        assertCalls("1: 1 null", "1: 2 {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3")
    }

    @Test
    fun `long histograms record with and without attributes`() {
        val instrument = meter.longHistogram("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.record(1)
        instrument.record(2) { set("k", 1) }
        instrument.bind { set("k", "v") }.record(3)
        assertCalls("1: 1 null", "1: 2 {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3")
    }

    @Test
    fun `long gauges record with and without attributes`() {
        val instrument = meter.longGauge("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.record(1)
        instrument.record(2) { set("k", 1) }
        instrument.bind { set("k", "v") }.record(3)
        assertCalls("1: 1 null", "1: 2 {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3")
    }

    @Test
    fun `double counters record with and without attributes`() {
        val instrument = meter.doubleCounter("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.add(1.5)
        instrument.add(2.5) { set("k", 1) }
        instrument.bind { set("k", "v") }.add(3.5)
        assertCalls("1: 1.5d null", "1: 2.5d {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3.5d")
    }

    @Test
    fun `double up-down counters record with and without attributes`() {
        val instrument = meter.doubleUpDownCounter("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.add(1.5)
        instrument.add(2.5) { set("k", 1) }
        instrument.bind { set("k", "v") }.add(3.5)
        assertCalls("1: 1.5d null", "1: 2.5d {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3.5d")
    }

    @Test
    fun `double histograms record with and without attributes`() {
        val instrument = meter.doubleHistogram("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.record(1.5)
        instrument.record(2.5) { set("k", 1) }
        instrument.bind { set("k", "v") }.record(3.5)
        assertCalls("1: 1.5d null", "1: 2.5d {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3.5d")
    }

    @Test
    fun `double gauges record with and without attributes`() {
        val instrument = meter.doubleGauge("a")
        calls.clear()
        assertTrue(instrument.isEnabled)
        instrument.record(1.5)
        instrument.record(2.5) { set("k", 1) }
        instrument.bind { set("k", "v") }.record(3.5)
        assertCalls("1: 1.5d null", "1: 2.5d {k=1}", "end", "bind 1 {k=v}", "end", "series 100: 3.5d")
    }

    @Test
    fun `an attribute block that throws records nothing and gives its scope back`() {
        val counter = meter.longCounter("a")
        calls.clear()
        assertFailsWith<IllegalStateException> { counter.add(1) { error("no value") } }
        assertCalls("end")
    }

    @Test
    fun `the attribute block of a disabled instrument does not run`() {
        val counter = Meter(RecordingMetricEngine(calls, enabled = false)).longCounter("a")
        calls.clear()
        counter.add(1) { error("must not run") }
        assertFalse(counter.isEnabled)
        assertCalls()
    }

    @Test
    fun `observable instruments register until they are closed`() {
        meter.observableLongGauge("a", "By", "Bytes") { observe(1) }.close()
        meter.observableDoubleGauge("b") { observe(1.0) }
        meter.observableLongCounter("c") { observe(1) }
        meter.observableLongUpDownCounter("d") { observe(1) }
        assertCalls(
            "observe Gauge long a By Bytes",
            "close a",
            "observe Gauge double b  ",
            "observe Counter long c  ",
            "observe UpDownCounter long d  ",
        )
    }
}
