/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.coroutines.Continuation
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.nanoseconds

class ExportsTest {
    private class Sent(
        val signal: Signal,
        val items: Int,
        val bytes: List<Byte>,
    )

    /** Remembers the batches and answers with [answer]. */
    private class TestExporter : Exporter {
        val sent = mutableListOf<Sent>()
        var answer: suspend () -> ExportResult = { ExportResult.Sent }
        var retryAfter = 0

        override suspend fun export(batch: Batch): ExportResult {
            sent += Sent(batch.signal, batch.items, batch.bytes.take(batch.length))
            batch.retryAfterSeconds = retryAfter
            return answer()
        }

        fun logs(): List<List<Byte>> = sent.filter { it.signal == Signal.Logs }.map { it.bytes }

        fun signals(): List<Signal> = sent.map { it.signal }.also { sent.clear() }
    }

    private var now = 0L
    private val exporter = TestExporter()

    private fun telemetry(configure: TelemetryConfig.() -> Unit = {}) =
        TelemetrySdk {
            ticks = Clock { now }
            backoff = Backoff(initialNanos = 100, maxNanos = 100, maxAttempts = 3)
            batchDelay = 1_000.nanoseconds
            metricInterval = 5_000.nanoseconds
            export(exporter)
            configure()
        }

    private fun TelemetrySdk.exportAt(time: Long) {
        now = time
        runToEnd { export() }
    }

    private fun TelemetrySdk.recordSpan(name: String = "a") = tracer("library").withSpan(name, null) { }

    @Test
    fun `each signal is exported at its interval`() {
        val telemetry = telemetry()
        telemetry.recordSpan()
        telemetry.logger("library").info("a")
        telemetry.meter("library").longCounter("a").add(1)
        assertEquals(1_000.nanoseconds, telemetry.nextExportIn)
        telemetry.exportAt(999)
        assertEquals(emptyList(), exporter.signals())
        assertEquals(1.nanoseconds, telemetry.nextExportIn)
        telemetry.exportAt(1_000)
        assertEquals(listOf(Signal.Traces, Signal.Logs), exporter.signals())
        telemetry.exportAt(5_000)
        assertEquals(listOf(Signal.Metrics), exporter.signals())
    }

    @Test
    fun `a half full buffer is exported without delay`() {
        val telemetry = telemetry { limits.bufferedBytesPerSignal = 1_000 }
        telemetry.recordSpan()
        assertEquals(0.nanoseconds, telemetry.nextExportIn)
        telemetry.exportAt(1)
        assertEquals(listOf(Signal.Traces), exporter.signals())
        assertEquals(999.nanoseconds, telemetry.nextExportIn)
    }

    @Test
    fun `flush sends everything at once`() {
        val telemetry = telemetry()
        telemetry.recordSpan()
        telemetry.meter("library").longCounter("a").add(1)
        runToEnd { telemetry.flush() }
        assertEquals(listOf(Signal.Traces, Signal.Metrics), exporter.signals())
        runToEnd { telemetry.flush() }
        assertEquals(listOf(Signal.Metrics), exporter.signals())
    }

    @Test
    fun `a batch that can be retried is sent again unchanged and then the new records`() {
        val telemetry = telemetry()
        telemetry.recordSpan("first")
        exporter.answer = { ExportResult.Retry }
        telemetry.exportAt(1_000)
        telemetry.recordSpan("second")
        exporter.answer = { ExportResult.Sent }
        assertTrue(telemetry.nextExportIn in 50.nanoseconds..100.nanoseconds)
        telemetry.exportAt(1_049)
        assertEquals(1, exporter.sent.size)
        telemetry.exportAt(1_100)
        assertEquals(2, exporter.sent.size)
        telemetry.exportAt(2_000)
        assertEquals(3, exporter.sent.size)
        assertEquals(exporter.sent[0].bytes, exporter.sent[1].bytes)
        assertTrue(exporter.sent[1].bytes != exporter.sent[2].bytes)
    }

    @Test
    fun `only the exporter that failed gets the batch again`() {
        val other = TestExporter()
        val telemetry = telemetry { export(other) }
        telemetry.recordSpan()
        other.answer = { ExportResult.Retry }
        telemetry.exportAt(1_000)
        other.answer = { ExportResult.Sent }
        telemetry.exportAt(1_100)
        assertEquals(1 to 2, exporter.sent.size to other.sent.size)
    }

    @Test
    fun `a batch is given up when rejected or after the last attempt`() {
        val telemetry = telemetry()
        telemetry.recordSpan()
        exporter.answer = { ExportResult.Rejected }
        telemetry.exportAt(1_000)
        telemetry.exportAt(2_000)
        assertEquals(1, exporter.sent.size)
        telemetry.recordSpan()
        exporter.answer = { throw IllegalStateException("not reached") }
        listOf(3_000L, 3_100L, 3_200L, 3_300L).forEach { telemetry.exportAt(it) }
        assertEquals(4, exporter.sent.size)
    }

    @Test
    fun `failed metrics are collected again`() {
        val telemetry = telemetry()
        val counter = telemetry.meter("library").longCounter("a")
        counter.add(1)
        exporter.answer = { ExportResult.Retry }
        telemetry.exportAt(5_000)
        counter.add(1)
        exporter.answer = { ExportResult.Sent }
        telemetry.exportAt(5_100)
        assertEquals(2, exporter.sent.size)
        assertTrue(exporter.sent[0].bytes != exporter.sent[1].bytes)
    }

    @Test
    fun `a cancelled export keeps its batch for the next one`() {
        val telemetry = telemetry()
        telemetry.recordSpan()
        exporter.answer = { throw CancellationException() }
        assertFailsWith<CancellationException> { telemetry.exportAt(1_000) }
        exporter.answer = { ExportResult.Sent }
        telemetry.exportAt(2_000)
        assertEquals(exporter.sent[0].bytes, exporter.sent[1].bytes)
    }

    @Test
    fun `many records are split over batches of limited size`() {
        val telemetry = telemetry { limits.batchBytes = 6_500 }
        listOf("first", "first", "second").forEach { telemetry.logger(it).info("a".repeat(3_000)) }
        telemetry.exportAt(1_000)
        assertEquals(listOf(2, 1), exporter.sent.map { it.items })
    }

    @Test
    fun `one full buffer is split over batches of limited size`() {
        val telemetry = telemetry { limits.batchBytes = 1_000 }
        repeat(100) { telemetry.logger("a").info("a".repeat(100)) }
        telemetry.logger("a").info("a".repeat(3_000))
        telemetry.exportAt(1_000)
        assertEquals(101, exporter.sent.sumOf { it.items })
        assertTrue(exporter.sent.dropLast(1).all { it.bytes.size <= 1_100 })
        assertTrue(exporter.sent.dropLast(2).all { it.bytes.size >= 700 })
        assertEquals(1, exporter.sent.last().items)
    }

    @Test
    fun `an exporter that fails does not hold up the others and catches up`() {
        val other = TestExporter()
        val telemetry = telemetry { export(other) }
        exporter.answer = { ExportResult.Retry }
        for (time in 1_000L..3_000L step 1_000) {
            telemetry.recordSpan("at $time")
            if (time == 3_000L) exporter.answer = { ExportResult.Sent }
            telemetry.exportAt(time)
        }
        assertEquals(3, other.sent.size)
        assertEquals(other.sent.map { it.bytes }, exporter.sent.drop(2).map { it.bytes })
    }

    @Test
    fun `an exporter that is far behind loses its oldest batches`() {
        val other = TestExporter()
        val telemetry =
            telemetry {
                export(other)
                limits.bufferedBytesPerSignal = 20_000
            }
        exporter.answer = { ExportResult.Retry }
        for (i in 1..10L) {
            telemetry.logger("a").info("a".repeat(3_000))
            // Each time before the pause after the first failure ends.
            exporter.retryAfter = 1
            telemetry.exportAt(i * 1_000)
        }
        val sent = other.logs()
        assertEquals(10, sent.size)
        exporter.answer = { ExportResult.Sent }
        exporter.sent.clear()
        telemetry.exportAt(2_000_000_000)
        assertEquals(sent.takeLast(4), exporter.logs())
    }

    @Test
    fun `a pause that the server asks for is kept even by a flush`() {
        val telemetry = telemetry()
        telemetry.recordSpan()
        exporter.answer = { ExportResult.Retry }
        exporter.retryAfter = 2
        telemetry.exportAt(1_000)
        val traces = { exporter.sent.count { it.signal == Signal.Traces } }
        now = 2_000_000_999
        runToEnd { telemetry.flush() }
        assertEquals(1, traces())
        exporter.retryAfter = 1_000
        telemetry.exportAt(2_000_001_000)
        assertEquals(2, traces())
        telemetry.exportAt(302_000_000_999)
        assertEquals(2, traces())
        telemetry.exportAt(302_000_001_000)
        assertEquals(3, traces())
    }

    @Test
    fun `the listener hears once per export that a buffer fills up`() {
        val telemetry = telemetry { limits.bufferedBytesPerSignal = 10_000 }
        var calls = 0
        telemetry.onBufferPressure { calls++ }
        val logger = telemetry.logger("a")
        logger.info("a".repeat(1_000))
        assertEquals(0, calls)
        repeat(20) { logger.info("a".repeat(1_000)) }
        assertEquals(1, calls)
        telemetry.exportAt(1)
        repeat(20) { logger.info("a".repeat(1_000)) }
        assertEquals(2, calls)
    }

    @Test
    fun `a buffer that is full again during its export is not forgotten`() {
        val telemetry = telemetry { limits.bufferedBytesPerSignal = 10_000 }
        var calls = 0
        telemetry.onBufferPressure { calls++ }
        val logger = telemetry.logger("a")

        fun fill() = repeat(6) { logger.info("a".repeat(1_000)) }
        fill()
        exporter.answer = {
            exporter.answer = { ExportResult.Sent }
            fill()
            ExportResult.Sent
        }
        telemetry.exportAt(1)
        assertTrue(telemetry.nextExportIn > 0.nanoseconds)
        val before = calls
        fill()
        assertEquals(before + 1, calls)
    }

    @Test
    fun `a busy scope does not keep the others out of the batches`() {
        val telemetry = telemetry { limits.batchBytes = 1_000 }
        exporter.answer = {
            telemetry.logger("busy").info("a".repeat(2_000))
            ExportResult.Sent
        }
        telemetry.logger("busy").info("a".repeat(2_000))
        telemetry.logger("busy").info("a".repeat(2_000))
        telemetry.logger("quiet").info("here")
        telemetry.exportAt(1_000)
        val quiet = "quiet".encodeToByteArray().toList()
        assertTrue(exporter.sent.take(3).any { quiet in it.bytes.windowed(quiet.size) })
    }

    @Test
    fun `one export runs at a time and flush waits for it`() {
        val telemetry = telemetry()
        telemetry.recordSpan("first")
        var sending: Continuation<ExportResult>? = null
        exporter.answer = { suspendCoroutine { sending = it } }
        now = 1_000
        val isExported = start { telemetry.export() }
        exporter.answer = { ExportResult.Sent }
        telemetry.recordSpan("second")
        telemetry.exportAt(9_000)
        val isFlushed = start { telemetry.flush() }
        assertEquals(1, exporter.sent.size)
        assertFalse(isExported() || isFlushed())
        sending!!.resume(ExportResult.Sent)
        assertTrue(isExported() && isFlushed())
        assertEquals(2, exporter.sent.size)
    }

    @Test
    fun `after a shutdown nothing is recorded`() {
        val telemetry = telemetry()
        val counter = telemetry.meter("library").longCounter("a")
        val bound = counter.bind { set("k", 1) }
        val gauge = telemetry.meter("library").doubleGauge("b")
        val boundGauge = gauge.bind { }
        counter.add(1)
        telemetry.recordSpan()
        val open = telemetry.tracer("library").startSpan("open", null)
        runToEnd { telemetry.shutdown() }
        assertEquals(listOf(Signal.Traces, Signal.Metrics), exporter.sent.map { it.signal })
        counter.add(1)
        counter.add(1) { error("must not run") }
        bound.add(1)
        gauge.record(1.0)
        boundGauge.record(1.0)
        open.end()
        telemetry.recordSpan()
        telemetry.logger("library").error("a")
        assertFalse(counter.isEnabled)
        val metrics = exporter.sent.last().size()
        runToEnd { telemetry.flush() }
        assertEquals(3, exporter.sent.size)
        assertEquals(metrics, exporter.sent.last().size())
    }

    private fun Sent.size(): Int = bytes.size
}
