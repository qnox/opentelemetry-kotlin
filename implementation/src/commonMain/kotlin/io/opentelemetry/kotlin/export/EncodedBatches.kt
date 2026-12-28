/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import kotlinx.coroutines.withTimeoutOrNull
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import me.qnox.opentelemetry.kotlin.sdk.Signal
import me.qnox.opentelemetry.kotlin.sdk.TelemetryConfig
import me.qnox.opentelemetry.kotlin.spi.EncodedBatches

/**
 * Exports to [exporter] with the settings of [batches]. The engine counts bytes instead of records, so the number of
 * records is converted: the default queue of 2048 becomes 4 MiB, and the default batch of 512 becomes 512 KiB.
 * The exporter gets only [signal], not the engine's metrics of its own losses.
 */
internal fun TelemetryConfig.exportTo(exporter: Exporter, batches: EncodedBatches, signal: Signal) {
    batchDelay = batches.delay
    limits.bufferedBytesPerSignal = bytes(batches.queueSize, QUEUED_BYTES_PER_RECORD)
    limits.batchBytes = bytes(batches.batchSize, SENT_BYTES_PER_RECORD)
    export { batch ->
        when (batch.signal) {
            signal -> withTimeoutOrNull(batches.exportTimeout) { exporter.export(batch) } ?: ExportResult.Retry
            else -> ExportResult.Sent
        }
    }
}

private fun bytes(records: Int, bytesPerRecord: Int): Int =
    (records.toLong() * bytesPerRecord).coerceIn(SMALLEST_BUFFER, LARGEST_BUFFER).toInt()

private const val QUEUED_BYTES_PER_RECORD = 2048
private const val SENT_BYTES_PER_RECORD = 1024
private const val SMALLEST_BUFFER = 64L shl 10
private const val LARGEST_BUFFER = 1L shl 30
