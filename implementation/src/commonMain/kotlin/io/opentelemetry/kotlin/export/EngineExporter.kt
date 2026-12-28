/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import kotlin.concurrent.Volatile

/** Passes the engine's batches on to something official, which [closeable] flushes and shuts down. */
internal class EngineExporter(
    private val closeable: TelemetryCloseable,
    private val send: suspend (Batch) -> ExportResult,
) : Exporter {
    @Volatile private var hasUnsent = false

    override suspend fun export(batch: Batch): ExportResult {
        // An exception leaves it at true.
        hasUnsent = true
        return send(batch).also { hasUnsent = it != ExportResult.Sent }
    }

    suspend fun forceFlush(): OperationResultCode = resultAfter(closeable.forceFlush())

    suspend fun shutdown(): OperationResultCode = resultAfter(closeable.shutdown())

    private fun resultAfter(result: OperationResultCode): OperationResultCode = when {
        hasUnsent -> OperationResultCode.Failure
        else -> result
    }
}
