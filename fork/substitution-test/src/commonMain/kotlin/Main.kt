/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import io.ktor.client.request.get
import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.instrumentation.ktor.client.openTelemetryKtorClientPlugin
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.export.InMemorySpanExporter
import io.opentelemetry.kotlin.tracing.export.inMemorySpanExporter
import io.opentelemetry.kotlin.tracing.export.simpleSpanProcessor
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Checks that the API classes in the program are the fork's, where the platform can tell. */
expect fun checkApiOrigin()

/** Sends one request through the official, not recompiled Ktor integration and checks the span it records. */
@OptIn(ExperimentalApi::class)
fun main() = runBlocking {
    lateinit var exporter: InMemorySpanExporter
    val openTelemetry = createOpenTelemetry {
        tracerProvider { export { simpleSpanProcessor(inMemorySpanExporter().also { exporter = it }) } }
    }
    HttpClient(MockEngine { respondOk() }) { install(openTelemetryKtorClientPlugin(openTelemetry)) }
        .use { it.get("https://example.com/users") }
    withTimeout(10_000) { while (exporter.exportedSpans.isEmpty()) delay(10) }

    val span = exporter.exportedSpans.single()
    check(span.name == "GET" && span.spanKind == SpanKind.CLIENT && span.isEnded) { "unexpected span: $span" }
    checkApiOrigin()
    println("The official integration works with the fork's API.")
}
