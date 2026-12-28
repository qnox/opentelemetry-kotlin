/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.metrics.export

import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeoutConfig.Companion.INFINITE_TIMEOUT_MS
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import io.opentelemetry.kotlin.error.NoopSdkErrorHandler
import io.opentelemetry.kotlin.export.KtorOtlpHttpTransport
import io.opentelemetry.kotlin.export.OtlpClient
import io.opentelemetry.kotlin.export.createTestHttpClient
import io.opentelemetry.kotlin.export.decodeOtlpRequestBody
import io.opentelemetry.kotlin.export.testMockEngine
import io.opentelemetry.kotlin.export.withShutdown
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours

/** The engine's own requests through the official OTLP exporter. */
internal class EncodedMetricExportTest {

    private val dispatcher = StandardTestDispatcher()
    private val statuses = ArrayDeque<HttpStatusCode>()
    private val received = mutableListOf<Pair<HttpRequestData, ByteArray>>()
    private val server = testMockEngine(dispatcher) {
        received += it to it.body.toByteArray()
        respond(content = ByteReadChannel(""), status = statuses.removeFirst())
    }

    private fun exporter() = OtlpHttpMetricExporter(
        otlpClient = OtlpClient(
            "http://localhost:1234",
            transport = KtorOtlpHttpTransport(createTestHttpClient(INFINITE_TIMEOUT_MS, server, dispatcher)),
            sdkErrorHandler = NoopSdkErrorHandler,
        ),
        temporalityPreference = OtlpMetricTemporalityPreference.CUMULATIVE,
        defaultHistogramAggregation = OtlpDefaultHistogramAggregation.EXPLICIT_BUCKET_HISTOGRAM,
        initialDelayMs = 3,
        maxAttemptIntervalMs = 5,
        maxAttempts = 3,
        sdkErrorHandler = NoopSdkErrorHandler,
        coroutineContext = dispatcher,
    )

    @Test
    fun `the request is sent as the engine encoded it and the status decides what happens next`() = runTest(dispatcher) {
        exporter().withShutdown { exporter ->
            val requests = mutableListOf<ByteArray>()
            val results = mutableListOf<ExportResult>()
            val sdk = TelemetrySdk {
                exportMetrics(1.hours) { batch ->
                    requests += batch.bytes.copyOf(batch.length)
                    exporter.export(batch).also { results += it }
                }
            }
            sdk.meter("library").longCounter("requests").add(3)
            statuses += listOf(HttpStatusCode.OK, HttpStatusCode.BadRequest, HttpStatusCode.ServiceUnavailable)
            repeat(3) { sdk.flush() }

            assertEquals(listOf(ExportResult.Sent, ExportResult.Rejected, ExportResult.Retry), results)
            assertEquals("http://localhost:1234/v1/metrics", received.first().first.url.toString())
            assertEquals(requests.size, received.size)
            received.forEachIndexed { i, (request, body) ->
                assertContentEquals(requests[i], decodeOtlpRequestBody(request, body))
            }
        }
    }
}
