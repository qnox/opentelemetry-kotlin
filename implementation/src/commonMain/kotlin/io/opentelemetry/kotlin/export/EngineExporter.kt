/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter

/** Passes the engine's batches on to something official, which [closeable] flushes and shuts down. */
internal class EngineExporter(
    closeable: TelemetryCloseable,
    override val maxConcurrentBatches: Int = 1,
    private val send: suspend (Batch) -> ExportResult,
) : Exporter, TelemetryCloseable by closeable {

    override suspend fun export(batch: Batch): ExportResult = send(batch)
}
