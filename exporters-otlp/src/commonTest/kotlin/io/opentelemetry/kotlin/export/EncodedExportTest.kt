/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeoutConfig.Companion.INFINITE_TIMEOUT_MS
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteReadChannel
import io.opentelemetry.kotlin.error.FakeSdkErrorHandler
import io.opentelemetry.kotlin.error.NoopSdkErrorHandler
import io.opentelemetry.kotlin.logging.export.OtlpHttpLogRecordExporter
import io.opentelemetry.kotlin.metrics.export.OtlpDefaultHistogramAggregation
import io.opentelemetry.kotlin.metrics.export.OtlpHttpMetricExporter
import io.opentelemetry.kotlin.metrics.export.OtlpMetricTemporalityPreference
import io.opentelemetry.kotlin.tracing.export.OtlpHttpSpanExporter
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import me.qnox.opentelemetry.kotlin.sdk.Signal
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours

/** The engine's own requests through the official OTLP exporters. */
internal class EncodedExportTest {

    private val dispatcher = StandardTestDispatcher()
    private val statuses = ArrayDeque<HttpStatusCode>()
    private val received = mutableListOf<Pair<HttpRequestData, ByteArray>>()
    private val server = testMockEngine(dispatcher) {
        received += it to it.body.toByteArray()
        respond(content = ByteReadChannel(""), status = statuses.removeFirstOrNull() ?: HttpStatusCode.OK)
    }

    private fun client() = OtlpClient(
        "http://localhost:1234",
        transport = KtorOtlpHttpTransport(createTestHttpClient(INFINITE_TIMEOUT_MS, server, dispatcher)),
        sdkErrorHandler = NoopSdkErrorHandler,
    )

    @Test
    fun `a metrics request is sent as the engine encoded it`() = runTest(dispatcher) {
        OtlpHttpMetricExporter(
            otlpClient = client(),
            temporalityPreference = OtlpMetricTemporalityPreference.CUMULATIVE,
            defaultHistogramAggregation = OtlpDefaultHistogramAggregation.EXPLICIT_BUCKET_HISTOGRAM,
            initialDelayMs = 3,
            maxAttemptIntervalMs = 5,
            maxAttempts = 3,
            sdkErrorHandler = NoopSdkErrorHandler,
            coroutineContext = dispatcher,
        ).withShutdown { exporter ->
            assertSentAsEncoded(exporter, "http://localhost:1234/v1/metrics", Signal.Metrics) {
                meter("library").longCounter("requests").add(3)
            }
        }
    }

    @Test
    fun `a logs request is sent as the engine encoded it`() = runTest(dispatcher) {
        OtlpHttpLogRecordExporter(
            otlpClient = client(),
            maxConcurrentRequests = 1,
            initialDelayMs = 3,
            maxAttemptIntervalMs = 5,
            maxAttempts = 3,
            sdkErrorHandler = NoopSdkErrorHandler,
            coroutineContext = dispatcher,
        ).withShutdown { exporter ->
            assertSentAsEncoded(exporter, "http://localhost:1234/v1/logs", Signal.Logs) {
                logger("library").info("hello")
            }
        }
    }

    @Test
    fun `a traces request is sent as the engine encoded it`() = runTest(dispatcher) {
        OtlpHttpSpanExporter(
            otlpClient = client(),
            maxConcurrentRequests = 1,
            initialDelayMs = 3,
            maxAttemptIntervalMs = 5,
            maxAttempts = 3,
            sdkErrorHandler = NoopSdkErrorHandler,
            coroutineContext = dispatcher,
        ).withShutdown { exporter ->
            assertSentAsEncoded(exporter, "http://localhost:1234/v1/traces", Signal.Traces) {
                tracer("library").startSpan("span", null).end()
            }
        }
    }

    @Test
    fun `a configured number of concurrent requests is reported once as without effect`() = runTest(dispatcher) {
        assertEquals(
            listOf(
                "maxConcurrentRequests = 3 has no effect with the SDK's batch processors, which send one request at a time."
            ),
            warningsOfTwoBatches(maxConcurrentRequests = 3, isConfigured = true),
        )
        assertEquals(emptyList(), warningsOfTwoBatches(maxConcurrentRequests = 1, isConfigured = true))
        assertEquals(emptyList(), warningsOfTwoBatches(maxConcurrentRequests = 5, isConfigured = false))
    }

    private suspend fun warningsOfTwoBatches(maxConcurrentRequests: Int, isConfigured: Boolean): List<String> {
        val errors = FakeSdkErrorHandler()
        OtlpHttpSpanExporter(
            otlpClient = client(),
            maxConcurrentRequests = maxConcurrentRequests,
            initialDelayMs = 3,
            maxAttemptIntervalMs = 5,
            maxAttempts = 3,
            sdkErrorHandler = errors,
            coroutineContext = dispatcher,
            isConcurrencyConfigured = isConfigured,
        ).withShutdown { exporter ->
            val sdk = TelemetrySdk {
                metricInterval = 1.hours
                export(exporter)
            }
            repeat(2) {
                sdk.tracer("library").startSpan("span", null).end()
                sdk.flush()
            }
        }
        return errors.apiMisuses.map { it.message }
    }

    /** The response status decides what the engine does next: go on, give up or repeat the request. */
    private suspend fun assertSentAsEncoded(
        exporter: Exporter,
        url: String,
        signal: Signal,
        record: TelemetrySdk.() -> Unit,
    ) {
        val requests = mutableListOf<ByteArray>()
        val results = mutableListOf<ExportResult>()
        val sdk = TelemetrySdk {
            metricInterval = 1.hours
            export { batch ->
                // The rejected batch is counted in a metric, which belongs to another exporter.
                if (batch.signal != signal) {
                    return@export ExportResult.Sent
                }
                requests += batch.bytes.copyOf(batch.length)
                exporter.export(batch).also { results += it }
            }
        }
        statuses += listOf(HttpStatusCode.OK, HttpStatusCode.BadRequest, HttpStatusCode.ServiceUnavailable)
        repeat(4) {
            sdk.record()
            sdk.flush()
        }

        assertEquals(listOf(ExportResult.Sent, ExportResult.Rejected, ExportResult.Retry, ExportResult.Sent), results.take(4))
        assertEquals(requests.size, received.size)
        received.forEachIndexed { i, (request, body) ->
            assertEquals(url, request.url.toString())
            assertContentEquals(requests[i], decodeOtlpRequestBody(request, body))
        }
    }
}
