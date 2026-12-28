/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import me.qnox.opentelemetry.kotlin.sdk.Signal
import kotlin.concurrent.Volatile

/**
 * Keeps in memory what an SDK exports, for tests:
 *
 * ```
 * val exported = InMemoryTelemetry()
 * val telemetry = TelemetrySdk { export(exported) }
 * // run the code under test
 * telemetry.flush()
 * assertEquals(mapOf(mapOf("pool" to "a") to 2L), exported.metric("requests")?.values)
 * ```
 *
 * It reads the exported bytes, so a test sees what a collector would.
 */
public class InMemoryTelemetry : Exporter {
    /** Of the last export only, because metrics are reported as totals. */
    @Volatile
    public var metrics: List<RecordedMetric> = emptyList()
        private set

    /** In the order of their export: the records of one logger are together. */
    @Volatile
    public var logs: List<RecordedLog> = emptyList()
        private set

    /** In the order of their export: the ended spans of one tracer are together. */
    @Volatile
    public var spans: List<RecordedSpan> = emptyList()
        private set

    /** The metric [name] of the last export, or null if there was none. Fails if several meters have one. */
    public fun metric(name: String): RecordedMetric? {
        val found = metrics.filter { it.name == name }
        require(found.size <= 1) { "$name is a metric of ${found.map { it.scope }}" }
        return found.singleOrNull()
    }

    /** Forgets everything. The SDK keeps the totals of its metrics. */
    public fun clear() {
        metrics = emptyList()
        logs = emptyList()
        spans = emptyList()
    }

    override suspend fun export(batch: Batch): ExportResult {
        val request = ProtobufReader(batch.bytes, end = batch.length)
        when (batch.signal) {
            Signal.Metrics -> metrics = request.request(ProtobufReader::metric)
            Signal.Logs -> logs += request.request(ProtobufReader::log)
            Signal.Traces -> spans += request.request(ProtobufReader::span)
        }
        return ExportResult.Sent
    }
}
