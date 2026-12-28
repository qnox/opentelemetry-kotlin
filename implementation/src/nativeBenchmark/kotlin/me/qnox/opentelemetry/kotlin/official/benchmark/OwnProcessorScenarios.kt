/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

package me.qnox.opentelemetry.kotlin.official.benchmark

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.TelemetryCloseable
import io.opentelemetry.kotlin.logging.SeverityNumber
import io.opentelemetry.kotlin.logging.export.LogRecordProcessor
import io.opentelemetry.kotlin.logging.model.ReadWriteLogRecord
import io.opentelemetry.kotlin.tracing.export.SpanProcessor
import io.opentelemetry.kotlin.tracing.model.ReadWriteSpan
import io.opentelemetry.kotlin.tracing.model.ReadableSpan
import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop

/** A processor of the program gets the official objects, not encoded batches. These processors allocate nothing. */
internal fun ownProcessorScenarios(): List<Scenario> {
    val otel = createOpenTelemetry {
        tracerProvider { export { NameLengths } }
        loggerProvider { export { NameLengths } }
    }
    val tracer = otel.tracerProvider.getTracer("benchmark")
    val logger = otel.loggerProvider.getLogger("benchmark")
    return listOf(
        Scenario("own processor: span, start + end", loop { tracer.startSpan("GET /items").end() }),
        Scenario(
            "own processor: span, start + 1 attribute + end",
            loop { i ->
                val span = tracer.startSpan("GET /items")
                span.setStringAttribute("pool", pool(i))
                span.end()
            },
        ),
        Scenario(
            "own processor: log, string body",
            loop { logger.emit("request handled", severityNumber = SeverityNumber.INFO) },
        ),
    )
}

private object NameLengths : SpanProcessor, LogRecordProcessor, TelemetryCloseable {
    private var total = 0

    override fun onStart(span: ReadWriteSpan, parentContext: Context) = Unit

    override fun onEnding(span: ReadWriteSpan) = Unit

    override fun onEnd(span: ReadableSpan) {
        total += span.name.length
    }

    override fun onEmit(log: ReadWriteLogRecord, context: Context) {
        total += log.severityText?.length ?: 0
    }

    override suspend fun forceFlush(): OperationResultCode = OperationResultCode.Success

    override suspend fun shutdown(): OperationResultCode = OperationResultCode.Success
}
