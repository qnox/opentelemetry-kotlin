/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.nanoseconds

/** An exporter that takes several batches at the same time. */
@OptIn(ExperimentalCoroutinesApi::class)
class ConcurrentExportsTest {
    /** Each request waits until the test answers it. */
    private class Request(
        val batch: Batch,
        val content: List<Byte>,
    ) {
        val answer = CompletableDeferred<ExportResult>()
        val isUnchanged get() = batch.bytes.take(batch.length) == content
    }

    private class WaitingExporter(
        override val maxConcurrentBatches: Int,
    ) : Exporter {
        val requests = mutableListOf<Request>()
        val open get() = requests.filter { !it.answer.isCompleted }

        override suspend fun export(batch: Batch): ExportResult {
            if (batch.signal != Signal.Logs) return ExportResult.Sent
            val request = Request(batch, batch.bytes.take(batch.length))
            requests += request
            return request.answer.await()
        }

        fun answerAll(result: ExportResult) = open.forEach { it.answer.complete(result) }
    }

    private var now = 0L
    private val exporter = WaitingExporter(maxConcurrentBatches = 3)

    /** Each record makes a batch. */
    private fun telemetry(configure: TelemetryConfig.() -> Unit = {}) =
        TelemetrySdk {
            ticks = Clock { now }
            backoff = Backoff(initialNanos = 100, maxNanos = 100, maxAttempts = 3)
            batchDelay = 1_000.nanoseconds
            limits.batchBytes = 1_000
            export(exporter)
            configure()
        }

    private fun TelemetrySdk.record(count: Int) =
        repeat(count) { logger("library").info("$it".padEnd(1_000)) }

    private fun TestScope.exportAt(
        time: Long,
        telemetry: TelemetrySdk,
    ) = launch { telemetry.export() }.also {
        now = time
        runCurrent()
    }

    @Test
    fun `a new batch is sent as soon as one of the largest number is done`() =
        runTest {
            val telemetry = telemetry()
            telemetry.record(5)
            val export = exportAt(1_000, telemetry)
            assertEquals(3, exporter.requests.size)
            exporter.requests[1].answer.complete(ExportResult.Sent)
            runCurrent()
            assertEquals(4, exporter.requests.size)
            exporter.requests[3].answer.complete(ExportResult.Sent)
            runCurrent()
            assertEquals(5, exporter.requests.size)
            assertEquals(3, exporter.open.size)
            assertTrue(exporter.open.all { it.isUnchanged })
            exporter.answerAll(ExportResult.Sent)
            runCurrent()
            assertTrue(export.isCompleted)
            assertEquals(5, exporter.requests.map { it.content }.toSet().size)
        }

    @Test
    fun `only the batches that failed are repeated and the first one alone`() =
        runTest {
            val telemetry = telemetry()
            telemetry.record(3)
            val export = exportAt(1_000, telemetry)
            val (first, second, third) = exporter.requests.toList()
            second.answer.complete(ExportResult.Sent)
            first.answer.complete(ExportResult.Retry)
            third.answer.complete(ExportResult.Retry)
            runCurrent()
            assertTrue(export.isCompleted)
            exportAt(1_040, telemetry)
            assertEquals(3, exporter.requests.size)
            exportAt(1_100, telemetry)
            assertEquals(first.content, exporter.open.single().content)
            exporter.answerAll(ExportResult.Sent)
            runCurrent()
            assertEquals(third.content, exporter.open.single().content)
            exporter.answerAll(ExportResult.Sent)
            runCurrent()
            assertEquals(5, exporter.requests.size)
        }

    @Test
    fun `requests that fail together count as one failed attempt`() =
        runTest {
            val telemetry = telemetry()
            telemetry.record(3)
            exportAt(1_000, telemetry)
            exporter.answerAll(ExportResult.Retry)
            runCurrent()
            exportAt(1_100, telemetry)
            exporter.answerAll(ExportResult.Retry)
            runCurrent()
            exportAt(1_200, telemetry)
            // The third attempt is the last one of the first batch. The others go on.
            exporter.answerAll(ExportResult.Retry)
            runCurrent()
            assertEquals(7, exporter.requests.size)
            assertEquals(exporter.requests.subList(1, 3).map { it.content }, exporter.open.map { it.content })
            exporter.answerAll(ExportResult.Sent)
        }

    @Test
    fun `a cancelled export sends its batches again`() =
        runTest {
            val telemetry = telemetry()
            telemetry.record(2)
            exportAt(1_000, telemetry).cancelAndJoin()
            val cancelled = exporter.requests.toList()
            exporter.requests.clear()
            exportAt(2_000, telemetry)
            assertEquals(cancelled.map { it.content }, exporter.requests.map { it.content })
            exporter.answerAll(ExportResult.Sent)
        }

    @Test
    fun `an exporter that cancels itself has failed`() =
        runTest {
            val telemetry = telemetry()
            telemetry.record(1)
            val export = exportAt(1_000, telemetry)
            exporter.requests.single().answer.completeExceptionally(CancellationException("stop"))
            runCurrent()
            assertTrue(export.isCompleted)
            exportAt(1_100, telemetry)
            assertEquals(1, exporter.open.size)
            exporter.answerAll(ExportResult.Sent)
        }

    @Test
    fun `a batch on its way is not given up when the buffer is full`() =
        runTest {
            val telemetry = telemetry { limits.bufferedBytesPerSignal = 5_000 }
            telemetry.record(3)
            exportAt(1_000, telemetry)
            val before = exporter.requests.size
            assertTrue(before in 1..3)
            assertTrue(exporter.open.all { it.isUnchanged })
            while (exporter.open.isNotEmpty()) {
                exporter.open.last().answer.complete(ExportResult.Sent)
                runCurrent()
                assertTrue(exporter.open.all { it.isUnchanged })
            }
            assertEquals(3, exporter.requests.map { it.content }.toSet().size)
        }

    @Test
    fun `a slow exporter does not hold up another one`() =
        runTest {
            val other = WaitingExporter(maxConcurrentBatches = 1)
            val telemetry = telemetry { export(other) }
            telemetry.record(3)
            exportAt(1_000, telemetry)
            repeat(3) {
                other.answerAll(ExportResult.Sent)
                runCurrent()
            }
            assertEquals(3, other.requests.size)
            assertEquals(3, exporter.open.size)
            exporter.answerAll(ExportResult.Sent)
        }

    @Test
    fun `flush says whether everything was sent`() =
        runTest {
            for ((result, isSent) in listOf(ExportResult.Sent to true, ExportResult.Rejected to false, ExportResult.Retry to false)) {
                val telemetry = telemetry()
                telemetry.record(2)
                var flushed: Boolean? = null
                launch { flushed = telemetry.flush() }
                runCurrent()
                exporter.open.first().answer.complete(result)
                exporter.answerAll(ExportResult.Sent)
                runCurrent()
                assertEquals(isSent, flushed)
            }
            assertFalse(exporter.requests.isEmpty())
        }
}
