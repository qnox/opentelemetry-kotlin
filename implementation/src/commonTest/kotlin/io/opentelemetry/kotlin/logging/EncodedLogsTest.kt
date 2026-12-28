/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.logging

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.OpenTelemetrySdk
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.clock.FakeClock
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.error.FakeSdkErrorHandler
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.logging.data.LogRecordData
import io.opentelemetry.kotlin.logging.export.FakeLogRecordExporter
import io.opentelemetry.kotlin.logging.export.LogRecordExporter
import io.opentelemetry.kotlin.logging.export.batchLogRecordProcessor
import io.opentelemetry.kotlin.logging.export.toLogRecordDataList
import io.opentelemetry.kotlin.logging.export.toProtobufByteArray
import io.opentelemetry.kotlin.metrics.data.SumData
import io.opentelemetry.kotlin.metrics.export.FakeMetricExporter
import io.opentelemetry.kotlin.tracing.Span
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import me.qnox.opentelemetry.kotlin.official.export
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/** Logs from `createOpenTelemetry` that the engine encodes in the call that emits them. */
@OptIn(ExperimentalApi::class)
internal class EncodedLogsTest {

    private class EncodedExporter(
        private val fake: FakeLogRecordExporter = FakeLogRecordExporter(),
        private val result: ExportResult = ExportResult.Sent,
    ) : LogRecordExporter by fake, Exporter {
        val logs = mutableListOf<LogRecordData>()
        var shutdowns = 0

        override suspend fun export(batch: Batch): ExportResult {
            logs += batch.bytes.copyOf(batch.length).toLogRecordDataList()
            return result
        }

        override suspend fun export(telemetry: List<LogRecordData>): OperationResultCode =
            error("The engine sends encoded batches")

        override suspend fun shutdown(): OperationResultCode {
            shutdowns++
            return fake.shutdown()
        }
    }

    private val errors = FakeSdkErrorHandler()
    private val metrics = FakeMetricExporter()

    /** The SDK exports on a dispatcher of its own, so its timeouts must not run on the virtual time of [runTest]. */
    private fun test(body: suspend () -> Unit) = runTest { withContext(Dispatchers.Default) { body() } }

    private fun sdk(exporter: LogRecordExporter, queueSize: Int = 2048) = createOpenTelemetry {
        errorHandler(errors)
        clock(FakeClock(time = 5))
        resource("https://example.com/schema") { setStringAttribute("service.name", "checkout") }
        meterProvider { export(1.hours) { metrics } }
        loggerProvider {
            logRecordLimits {
                attributeCountLimit = 4
                attributeValueLengthLimit = 6
            }
            export { batchLogRecordProcessor(exporter, scheduleDelay = 1.hours, maxQueueSize = queueSize) }
        }
    }

    /** The records that both paths make of [emit], in the form that a collector sees. */
    private suspend fun assertSameAsOfficial(emit: suspend OpenTelemetrySdk.(Logger) -> Unit): List<List<Any?>> {
        val encoded = EncodedExporter()
        val official = FakeLogRecordExporter()
        for (sdk in listOf(sdk(encoded), sdk(official))) {
            val logger = sdk.loggerProvider.getLogger("library", "1.0", "https://example.com/library") {
                setBooleanAttribute("scope", true)
            }
            sdk.emit(logger)
            assertEquals(OperationResultCode.Success, sdk.forceFlush())
            sdk.shutdown()
        }
        val expected = official.logs.toProtobufByteArray().toLogRecordDataList().map { it.content() }
        val actual = encoded.logs.map { it.content() }
        assertEquals(expected.size, actual.size)
        expected.zip(actual) { a, b -> assertEquals(a, b) }
        return actual
    }

    private fun LogRecordData.content(): List<Any?> = listOf(
        body,
        attributes,
        droppedAttributesCount,
        severityNumber,
        severityText,
        eventName,
        timestamp,
        observedTimestamp,
        spanContext.traceId,
        spanContext.spanId,
        spanContext.traceFlags.isSampled,
        spanContext.traceFlags.isRandom,
        resource.attributes,
        resource.schemaUrl,
        instrumentationScopeInfo.name,
        instrumentationScopeInfo.version,
        instrumentationScopeInfo.schemaUrl,
        instrumentationScopeInfo.attributes,
    )

    @Test
    fun `every field is the same as on the official path`() = test {
        val records = assertSameAsOfficial { logger ->
            logger.emit("plain")
            logger.emit(
                body = "all",
                eventName = "event",
                timestamp = 7,
                observedTimestamp = 8,
                severityNumber = SeverityNumber.WARN3,
                severityText = "warning",
            )
            logger.emit()
            logger.emit("", severityText = "", eventName = "")
        }
        assertEquals(listOf<Any?>("plain", "all", null, ""), records.map { it.first() })
    }

    @Test
    fun `every kind of body is the same as on the official path`() = test {
        val nested = AnyValue.MapValue(
            mapOf(
                "list" to AnyValue.ListValue(listOf(AnyValue.LongValue(1), AnyValue.StringValue("longer than the limit"))),
                "bytes" to AnyValue.BytesValue(byteArrayOf(1, 2)),
                "empty" to AnyValue.MapValue(emptyMap()),
            )
        )
        assertSameAsOfficial { logger ->
            for (body in listOf(true, 1, 2L, 0.5, 0.25f, 'c', nested, listOf("a", 1), mapOf("a" to 1), byteArrayOf(4), Unit)) {
                logger.emit(body)
            }
        }
    }

    @Test
    fun `attributes and their limits are the same as on the official path`() = test {
        val records = assertSameAsOfficial { logger ->
            logger.emit("kinds") {
                setLongAttribute("long", -1)
                setDoubleAttribute("double", 0.5)
                setBooleanAttribute("boolean", true)
                setStringListAttribute("strings", listOf("a", "longer than the limit"))
            }
            logger.emit("cut") {
                setStringAttribute("string", "12345\uD83D\uDE00789")
                setByteArrayAttribute("bytes", ByteArray(9) { it.toByte() })
                setAnyValueAttribute("any", AnyValue.ListValue(listOf(AnyValue.StringValue("1234567"))))
            }
            logger.emit("too many") { repeat(6) { setLongAttribute("key$it", it.toLong()) } }
            logger.emit("repeated") { repeat(6) { setLongAttribute("key", it.toLong()) } }
        }
        assertEquals(listOf<Any?>(0, 0, 2, 0), records.map { it[2] })
    }

    @Test
    fun `an exception does not replace attributes that the program set`() = test {
        val records = assertSameAsOfficial { logger ->
            logger.emit("failed", exception = IllegalStateException("broken"))
            logger.emit("failed", exception = IllegalStateException("broken")) {
                setStringAttribute("exception.message", "mine")
            }
        }
        assertEquals("mine", (records[1][1] as Map<*, *>)["exception.message"])
    }

    @Test
    fun `attributes that throw keep the record`() = test {
        val records = assertSameAsOfficial { logger ->
            logger.emit("kept") {
                setLongAttribute("before", 1)
                error("broken")
            }
        }
        assertEquals("kept", records.single().first())
        assertTrue(errors.userCodeErrors.isNotEmpty())
    }

    @Test
    fun `a record belongs to the span of its context`() = test {
        val exporter = EncodedExporter()
        val sdk = sdk(exporter)
        val span = sdk.tracerProvider.getTracer("library").startSpan("span")
        sdk.loggerProvider.getLogger("library").emit("in span", context = Span.storeInContext(Context.root(), span))
        sdk.forceFlush()
        assertEquals(span.spanContext.traceId, exporter.logs.single().spanContext.traceId)
        assertEquals(span.spanContext.spanId, exporter.logs.single().spanContext.spanId)
        assertEquals(span.spanContext.traceFlags, exporter.logs.single().spanContext.traceFlags)
        sdk.shutdown()
    }

    @Test
    fun `a failed export fails the flush and records that do not fit are counted`() = test {
        val exporter = EncodedExporter(result = ExportResult.Rejected)
        val sdk = sdk(exporter, queueSize = 1)
        val logger = sdk.loggerProvider.getLogger("library")
        repeat(2_000) { logger.emit("x".repeat(1_000)) }
        assertEquals(OperationResultCode.Failure, sdk.forceFlush())
        sdk.forceFlush()
        val lost = metrics.exportCalls.last().filter { it.name.startsWith("otel.sdk.log") }
        assertTrue(lost.isNotEmpty(), "${metrics.exportCalls.last().map { it.name }}")
        assertEquals(2_000, lost.sumOf { metric -> (metric.data as SumData.LongSumData).points.sumOf { it.value } })
        sdk.shutdown()
    }

    @Test
    fun `a shutdown sends what is left and closes the exporter once`() = test {
        val exporter = EncodedExporter()
        val sdk = sdk(exporter)
        val logger = sdk.loggerProvider.getLogger("library")
        logger.emit("before")
        assertEquals(OperationResultCode.Success, sdk.shutdown())
        logger.emit("after")
        sdk.shutdown()
        assertEquals(listOf<Any?>("before"), exporter.logs.map { it.body })
        assertEquals(1, exporter.shutdowns)
    }
}
