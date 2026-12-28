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
    private val losses: Losses,
    private val backoff: Backoff,
    private val ticks: Clock,
) {
    /** The number of batches that this exporter is done with. */
    var done = 0L

    /** Failed attempts to send the next batch. */
    @Volatile var failures = 0
        private set

    /** When the next attempt is due after a failure. */
    @Volatile var retryAt = 0L
        private set

    /** Whether the server asked for the pause, so that even a flush respects it. */
    private var isPausedByServer = false

    fun maySend(isFlush: Boolean): Boolean = failures == 0 || ticks.epochNanos() >= retryAt || (isFlush && !isPausedByServer)

    /** Returns false when [batch] has to be sent again. */
    suspend fun send(batch: Batch): Boolean {
        batch.retryAfterSeconds = 0
        val result = attempt(batch)
        if (result == ExportResult.Retry && ++failures < backoff.maxAttempts) {
            pause(batch.retryAfterSeconds)
            return false
        }
        if (result != ExportResult.Sent) losses.batch(batch, if (result == ExportResult.Retry) Losses.UNREACHABLE else Losses.REJECTED)
        failures = 0
        done++
        return true
    }

    fun skip(batch: Batch) {
        losses.batch(batch, Losses.BUFFER_FULL)
        done++
    }

    private fun pause(retryAfterSeconds: Int) {
        isPausedByServer = retryAfterSeconds > 0
        val asked = retryAfterSeconds.coerceIn(0, MAX_RETRY_AFTER_SECONDS) * NANOS_PER_SECOND
        retryAt = ticks.epochNanos() + maxOf(asked, backoff.delay(failures))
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
