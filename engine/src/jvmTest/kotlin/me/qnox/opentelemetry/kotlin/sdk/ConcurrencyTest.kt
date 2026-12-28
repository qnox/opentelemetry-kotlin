/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** More threads than slots, so that threads also share slots. */
class ConcurrencyTest {
    private val threads = threadSlots * 2 + 1

    private fun onAllThreads(action: (thread: Int) -> Unit) {
        val start = CountDownLatch(1)
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val running =
            List(threads) { number ->
                thread {
                    start.await()
                    runCatching { action(number) }.onFailure(failures::add)
                }
            }
        start.countDown()
        running.forEach(Thread::join)
        failures.firstOrNull()?.let { throw it }
    }

    @Test
    fun `no recording is lost, even from threads that have ended`() {
        val sum = LongSum("requests", monotonic = true)
        val doubles = DoubleSum("load", monotonic = true)
        val histogram = Histogram("latency", bounds = doubleArrayOf(100.0))
        onAllThreads {
            repeat(PER_THREAD) { i ->
                val state = threadState()
                val buffer = state.acquireAttributes()
                buffer.set("id", i % 100L)
                sum.add(state.slot, sum.series.indexOf(buffer), 1)
                doubles.add(state.slot, doubles.series.indexOf(buffer), 0.5)
                histogram.record(state.slot, histogram.series.indexOf(buffer), 1.0)
                state.releaseAttributes()
            }
        }
        val total = threads * PER_THREAD.toLong()
        assertEquals(100, sum.series.all().size)
        assertEquals(total, sum.series.all().sumOf { sum.value(it.index) })
        assertEquals(total * 0.5, doubles.series.all().sumOf { doubles.value(it.index) })
        val snapshot = histogram.newSnapshot()
        val counts =
            histogram.series.all().sumOf {
                histogram.read(it.index, snapshot)
                assertEquals(snapshot.count.toDouble(), snapshot.sum)
                snapshot.count
            }
        assertEquals(total, counts)
    }

    @Test
    fun `a collection never sees a sum go back`() {
        val sum = LongSum("requests", monotonic = true)
        val done = AtomicBoolean()
        val collector =
            thread {
                var last = 0L
                while (!done.get()) {
                    val value = sum.value(sum.series.unattributed())
                    if (value < last) error("$last then $value")
                    last = value
                }
            }
        var failure: Throwable? = null
        collector.setUncaughtExceptionHandler { _, thrown -> failure = thrown }
        onAllThreads { repeat(PER_THREAD) { sum.add(threadState().slot, 0, 1) } }
        done.set(true)
        collector.join()
        failure?.let { throw it }
    }

    @Test
    fun `exports during recording get every record exactly once`() {
        val queue = RecordQueue()
        val done = AtomicBoolean()
        val target = ProtobufWriter()
        var exported = 0
        val exporter =
            thread {
                while (!done.get()) exported += queue.drainTo(target)
            }
        onAllThreads { repeat(PER_THREAD) { assertTrue(queue.append(threadState().slot) { it.varint(1, 1) }) } }
        done.set(true)
        exporter.join()
        exported += queue.drainTo(target)
        assertEquals(threads * PER_THREAD, exported)
        assertEquals(threads * PER_THREAD * 4, target.size)
    }

    private companion object {
        const val PER_THREAD = 20_000
    }
}
