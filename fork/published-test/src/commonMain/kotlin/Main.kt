/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.logging.export.batchLogRecordProcessor
import io.opentelemetry.kotlin.logging.export.otlpHttpLogRecordExporter
import io.opentelemetry.kotlin.metrics.export.otlpHttpMetricExporter
import io.opentelemetry.kotlin.tracing.export.batchSpanProcessor
import io.opentelemetry.kotlin.tracing.export.otlpHttpSpanExporter
import me.qnox.opentelemetry.kotlin.logging.KotlinLoggingAppender
import me.qnox.opentelemetry.kotlin.official.createLongCounter
import me.qnox.opentelemetry.kotlin.official.export

/** Records every signal. Nothing listens at the default endpoint, and nothing here waits for the export. */
fun main() {
    val otel =
        createOpenTelemetry {
            errorHandler { println("reported: $it") }
            meterProvider { export { otlpHttpMetricExporter() } }
            loggerProvider { export { batchLogRecordProcessor(otlpHttpLogRecordExporter()) } }
            tracerProvider { export { batchSpanProcessor(otlpHttpSpanExporter()) } }
        }
    otel.meterProvider.getMeter("shop").createLongCounter("requests").add(1) { setStringAttribute("pool", "a") }
    val span = otel.tracerProvider.getTracer("shop").startSpan("work")
    check(span.isRecording() && span.spanContext.isValid) { "the span is not recorded" }
    span.end()
    KotlinLoggingAppender(otel.loggerProvider)
    otel.loggerProvider.getLogger("shop").emit("hello")
    println("recorded a metric, a span and a log")
}
