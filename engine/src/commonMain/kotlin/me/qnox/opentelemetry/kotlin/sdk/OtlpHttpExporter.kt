/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/** Exports OTLP protobuf over HTTP. [endpoint] is the base URL of the collector, for example `http://localhost:4318`. */
public fun otlpHttp(
    endpoint: String,
    transport: Transport,
    headers: Map<String, String> = emptyMap(),
): Exporter = OtlpHttpExporter(endpoint.trimEnd('/'), transport, headers)

private class OtlpHttpExporter(
    endpoint: String,
    private val transport: Transport,
    headers: Map<String, String>,
) : Exporter {
    private val metrics = "$endpoint/v1/metrics"
    private val traces = "$endpoint/v1/traces"
    private val logs = "$endpoint/v1/logs"
    private val exchange =
        HttpExchange((mapOf("Content-Type" to "application/x-protobuf") + headers).flatMap {
            it.toPair().toList()
        }.toTypedArray())

    override suspend fun export(batch: Batch): ExportResult {
        exchange.url =
            when (batch.signal) {
                Signal.Metrics -> metrics
                Signal.Traces -> traces
                Signal.Logs -> logs
            }
        exchange.body = batch.bytes
        exchange.length = batch.length
        exchange.status = HttpExchange.NO_RESPONSE
        exchange.retryAfterSeconds = 0
        transport.post(exchange)
        batch.retryAfterSeconds = exchange.retryAfterSeconds
        return when (exchange.status) {
            in SUCCESS -> ExportResult.Sent
            in RETRYABLE, in Int.MIN_VALUE..HttpExchange.NO_RESPONSE -> ExportResult.Retry
            else -> ExportResult.Rejected
        }
    }

    private companion object {
        val SUCCESS = 200..299
        val RETRYABLE = setOf(408, 429, 502, 503, 504)
    }
}
