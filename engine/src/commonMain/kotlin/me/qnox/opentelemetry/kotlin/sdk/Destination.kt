/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException

/** Sends the batches of one signal to one exporter, and remembers how far it got. */
internal class Destination(
    private val exporter: Exporter,
    val concurrency: Int,
    private val losses: Losses,
    private val backoff: Backoff,
    private val ticks: Clock,
) {
    /** The number of batches that this exporter is done with, not counting those after one that it still needs. */
    var done = 0L
        private set

    /** Batches from [done] on that are being sent. */
    private val sending = mutableSetOf<Long>()

    /** Batches after [done] that were finished before it. */
    private val finishedEarly = mutableSetOf<Long>()

    /** Changes with each failure, so that requests that were sent together count as one failure. */
    private var failure = 0

    /** The number of batches that this exporter did not take, for good. */
    var lost = 0L
        private set

    /** Failed attempts to send the next batch. */
    @Volatile var failures = 0
        private set

    /** When the next attempt is due after a failure. */
    @Volatile var retryAt = 0L
        private set

    /** Whether the server asked for the pause, so that even a flush respects it. */
    private var isPausedByServer = false

    fun maySend(isFlush: Boolean): Boolean = failures == 0 || ticks.epochNanos() >= retryAt || (isFlush && !isPausedByServer)

    /** Sends batch number [done]. Returns false when [batch] has to be sent again. */
    suspend fun send(batch: Batch): Boolean {
        batch.retryAfterSeconds = 0
        return complete(done, batch, attempt(batch), failure)
    }

    /** The number of the next batch before [end] to send, or -1. After a failure one batch tries whether it works again. */
    fun next(end: Long): Long {
        if (sending.size >= (if (failures == 0) concurrency else 1)) return -1
        for (number in done until end) if (number !in sending && number !in finishedEarly) return number
        return -1
    }

    /** Whether this exporter could take a batch with the number [end] now. */
    fun hasRoom(end: Long): Boolean = next(end + 1) == end

    fun isSending(number: Long): Boolean = number in sending

    /** The caller passes the result to [Attempt.finish], on the coroutine that owns this. */
    fun begin(
        number: Long,
        batch: Batch,
    ): Attempt {
        sending += number
        // Others may be sending the same bytes, and each has its own answer.
        return Attempt(number, Batch(batch.signal, batch.request).also { it.items = batch.items }, failure)
    }

    inner class Attempt(
        private val number: Long,
        private val batch: Batch,
        private val failureBefore: Int,
    ) {
        private var result = ExportResult.Retry

        suspend fun send() {
            result = attempt(batch)
        }

        fun finish() {
            sending -= number
            complete(number, batch, result, failureBefore)
        }
    }

    /** Forgets the attempts that were cancelled, so that their batches are sent again. */
    fun abandonAttempts() = sending.clear()

    private fun complete(
        number: Long,
        batch: Batch,
        result: ExportResult,
        failureBefore: Int,
    ): Boolean {
        val isFirstFailure = failureBefore == failure
        if (result == ExportResult.Retry) {
            if (isFirstFailure) {
                failure++
                failures++
            }
            if (failures < backoff.maxAttempts) {
                if (isFirstFailure || batch.retryAfterSeconds > 0) pause(batch.retryAfterSeconds)
                return false
            }
        }
        if (result != ExportResult.Sent) lose(batch, if (result == ExportResult.Retry) Losses.UNREACHABLE else Losses.REJECTED)
        // An answer to a request from before the failure does not mean that the server works again.
        if (isFirstFailure || result == ExportResult.Retry) failures = 0
        finished(number)
        return true
    }

    /** Gives up batch number [done], which must not be on its way. */
    fun skip(batch: Batch) {
        lose(batch, Losses.BUFFER_FULL)
        finished(done)
    }

    private fun lose(
        batch: Batch,
        reason: String,
    ) {
        lost++
        losses.batch(batch, reason)
    }

    private fun finished(number: Long) {
        if (number != done) {
            finishedEarly += number
            return
        }
        done++
        while (finishedEarly.remove(done)) done++
    }

    private fun pause(retryAfterSeconds: Int) {
        isPausedByServer = retryAfterSeconds > 0
        val asked = retryAfterSeconds.coerceIn(0, MAX_RETRY_AFTER_SECONDS) * NANOS_PER_SECOND
        retryAt = maxOf(retryAt, ticks.epochNanos() + maxOf(asked, backoff.delay(failures)))
    }

    private suspend fun attempt(batch: Batch): ExportResult =
        runCatching { exporter.export(batch) }.getOrElse {
            if (it is CancellationException || it is Error) throw it
            ExportResult.Retry
        }

    private companion object {
        const val MAX_RETRY_AFTER_SECONDS = 300
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}
