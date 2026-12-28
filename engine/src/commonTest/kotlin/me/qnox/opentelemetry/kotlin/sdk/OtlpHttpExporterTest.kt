/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.test.Test
import kotlin.test.assertEquals

class OtlpHttpExporterTest {
    private fun batch(signal: Signal) = Batch(signal).apply { request.raw(byteArrayOf(1, 2)) }

    @Test
    fun `each signal is posted to its url with the headers`() {
        val posts = mutableListOf<List<Any>>()
        val transport =
            Transport {
                posts += listOf(it.url, it.headers.toList(), it.body.take(it.length))
                it.status = 200
            }
        val exporter = otlpHttp("http://localhost:4318/", transport, mapOf("Authorization" to "token"))
        Signal.entries.forEach { signal -> assertEquals(ExportResult.Sent, runToEnd { exporter.export(batch(signal)) }) }
        val headers = listOf("Content-Type", "application/x-protobuf", "Authorization", "token")
        assertEquals(
            listOf("metrics", "traces", "logs").map { listOf("http://localhost:4318/v1/$it", headers, listOf<Byte>(1, 2)) },
            posts,
        )
    }

    @Test
    fun `statuses follow the specification`() {
        var status = 0
        val exporter = otlpHttp("http://localhost", { it.status = status })
        val results =
            listOf(200, 202, 400, 404, 500, 408, 429, 502, 503, 504, -1).groupBy {
                status = it
                runToEnd { exporter.export(batch(Signal.Logs)) }
            }
        assertEquals(listOf(200, 202), results[ExportResult.Sent])
        assertEquals(listOf(400, 404, 500), results[ExportResult.Rejected])
        assertEquals(listOf(408, 429, 502, 503, 504, -1), results[ExportResult.Retry])
    }

    @Test
    fun `a pause that the server asks for is passed on and not kept`() {
        var seconds = 7
        val exporter =
            otlpHttp("http://localhost", {
                it.status = 429
                if (seconds > 0) it.retryAfterSeconds = seconds
            })
        val batch = batch(Signal.Logs)
        runToEnd { exporter.export(batch) }
        assertEquals(7, batch.retryAfterSeconds)
        seconds = 0
        runToEnd { exporter.export(batch) }
        assertEquals(0, batch.retryAfterSeconds)
    }

    @Test
    fun `a transport that sets nothing got no response`() {
        val exporter = otlpHttp("http://localhost", { })
        assertEquals(ExportResult.Retry, runToEnd { exporter.export(batch(Signal.Logs)) })
    }
}
