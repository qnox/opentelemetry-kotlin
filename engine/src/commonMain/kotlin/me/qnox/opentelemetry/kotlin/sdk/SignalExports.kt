/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.concurrent.Volatile

/** Exports one signal to all exporters, at an interval and again after failures. */
internal abstract class SignalExports(
    protected val destinations: List<Destination>,
    private val interval: Long,
    now: Long,
) {
    @Volatile private var collectAt = now + interval

    /** Whether new telemetry is to be collected before the interval has passed. */
    protected abstract val isUrgent: Boolean

    /** Nanoseconds until an export has something to do, 0 or less when it has. */
    fun dueIn(now: Long): Long {
        var due = if (destinations.isEmpty()) collectIn(now) else Long.MAX_VALUE
        for (i in destinations.indices) {
            val destination = destinations[i]
            due = minOf(due, if (destination.failures == 0) collectIn(now) else destination.retryAt - now)
        }
        return due
    }

    protected fun collectIn(now: Long): Long = if (isUrgent) 0 else collectAt - now

    protected fun collected(now: Long) {
        collectAt = now + interval
    }

    /** Sends what is due, or everything for a flush. */
    abstract suspend fun export(
        now: Long,
        isFlush: Boolean,
    )
}

/** Metrics are cumulative, so a later collection replaces one that was not sent. */
internal class MetricExports(
    destinations: List<Destination>,
    interval: Long,
    now: Long,
    private val collect: (ProtobufWriter) -> Unit,
) : SignalExports(destinations, interval, now) {
    private val batch = Batch(Signal.Metrics)

    override val isUrgent get() = false

    override suspend fun export(
        now: Long,
        isFlush: Boolean,
    ) {
        val isDue = isFlush || collectIn(now) <= 0
        if (isDue) collected(now)
        if (destinations.isEmpty()) return
        batch.request.clear()
        collect(batch.request)
        if (batch.length == 0) return
        for (i in destinations.indices) {
            val destination = destinations[i]
            if ((isDue || destination.failures > 0) && destination.maySend(isFlush)) destination.send(batch)
        }
    }
}

/**
 * Spans or log records. A batch is kept until every exporter is done with it. While one exporter fails, the others
 * get new batches. While all fail, the records stay in their queues.
 */
internal class RecordExports(
    private val signal: Signal,
    destinations: List<Destination>,
    interval: Long,
    now: Long,
    private val source: RecordSource,
    private val budget: ByteBudget,
    private val batchBytes: Int,
) : SignalExports(destinations, interval, now) {
    private val batches = ArrayDeque<Batch>()
    private val unused = ArrayDeque<Batch>()

    /** The number of batches before those in [batches]. */
    private var finished = 0L

    override val isUrgent get() = budget.isHalfUsed

    override suspend fun export(
        now: Long,
        isFlush: Boolean,
    ) {
        val isDue = isFlush || collectIn(now) <= 0
        try {
            send(isFlush)
            if (isDue) sendNew(now)
        } finally {
            // At the end, because recording goes on meanwhile. The caller looks at [dueIn] before it waits for a signal.
            budget.relax()
        }
    }

    private suspend fun sendNew(now: Long) {
        var bytes = 0L
        var hasMore = true
        // Records that keep coming must not hold up the other signals forever.
        while (hasMore && bytes < 2L * budget.bytes && hasReadyDestination()) {
            collected(now)
            makeRoom()
            bytes += collect()
            send(isFlush = false)
            hasMore = source.hasMore
        }
    }

    private fun hasReadyDestination(): Boolean {
        for (i in destinations.indices) if (destinations[i].done == finished + batches.size) return true
        return destinations.isEmpty()
    }

    /** Adds a batch if there are new records, and returns its size. */
    private fun collect(): Int {
        val batch = unused.removeLastOrNull() ?: Batch(signal)
        batch.request.clear()
        batch.items = source.fill(batch.request, batchBytes)
        if (batch.items == 0) {
            unused += batch
        } else {
            budget.hold(batch.length)
            batches += batch
        }
        return batch.length
    }

    /** Gives up the oldest batches of an exporter that is far behind, so that the others have half of the budget. */
    private fun makeRoom() {
        while (batches.size > 1 && budget.held > budget.bytes / 2) {
            for (i in destinations.indices) if (destinations[i].done == finished) destinations[i].skip(batches.first())
            removeFinished()
        }
    }

    private suspend fun send(isFlush: Boolean) {
        for (i in destinations.indices) {
            val destination = destinations[i]
            while (destination.done < finished + batches.size && destination.maySend(isFlush)) {
                if (!destination.send(batches[(destination.done - finished).toInt()])) break
            }
        }
        removeFinished()
    }

    private fun removeFinished() {
        while (batches.isNotEmpty()) {
            for (i in destinations.indices) if (destinations[i].done == finished) return
            val batch = batches.removeFirst()
            budget.hold(-batch.length)
            unused += batch
            finished++
        }
    }
}
