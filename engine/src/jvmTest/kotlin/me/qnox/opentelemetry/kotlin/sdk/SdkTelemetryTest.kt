/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest
import io.opentelemetry.proto.common.v1.KeyValue
import io.opentelemetry.proto.logs.v1.LogRecord
import io.opentelemetry.proto.metrics.v1.Metric
import me.qnox.opentelemetry.kotlin.Severity
import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Records through the public API and reads the requests with the official message classes. */
class SdkTelemetryTest {
    private val telemetry = SdkTelemetry(TelemetryConfig().apply { resource { set("service.name", "shop") } })
    private val meter = telemetry.meter("library", "1.2")

    private fun metrics(from: SdkTelemetry = telemetry): Map<String, Metric> {
        val writer = ProtobufWriter()
        from.collectMetrics(writer)
        return ExportMetricsServiceRequest
            .parseFrom(writer.toByteArray())
            .resourceMetricsList
            .flatMap { it.scopeMetricsList }
            .flatMap { it.metricsList }
            .associateBy { it.name }
    }

    private fun logs(): List<LogRecord> {
        val writer = ProtobufWriter()
        telemetry.logs.fill(writer)
        return ExportLogsServiceRequest
            .parseFrom(writer.toByteArray())
            .resourceLogsList
            .flatMap { it.scopeLogsList }
            .flatMap { it.logRecordsList }
    }

    private fun List<KeyValue>.toMap(): Map<String, Any> =
        associate { it.key to if (it.value.hasIntValue()) it.value.intValue else it.value.stringValue }

    private fun Metric.longs(): Map<Map<String, Any>, Long> =
        (if (hasSum()) sum.dataPointsList else gauge.dataPointsList).associate { it.attributesList.toMap() to it.asInt }

    private fun Metric.doubles(): Map<Map<String, Any>, Double> =
        (if (hasSum()) sum.dataPointsList else gauge.dataPointsList).associate { it.attributesList.toMap() to it.asDouble }

    @Test
    fun `counters add up over plain attributed and bound calls`() {
        val requests = meter.longCounter("requests", "{request}")
        requests.add(1)
        requests.add(2) {
            set("route", "/")
            set("status", 200)
        }
        requests
            .bind {
                set("status", 200)
                set("route", "/")
            }.add(3)
        requests.add(-5)
        val load = meter.doubleUpDownCounter("load")
        load.add(1.5)
        load.bind { }.add(-2.0)
        val metrics = metrics()
        assertEquals(
            mapOf<Map<String, Any>, Long>(emptyMap<String, Any>() to 1L, mapOf("route" to "/", "status" to 200L) to 5L),
            metrics.getValue("requests").longs(),
        )
        assertEquals(mapOf(emptyMap<String, Any>() to -0.5), metrics.getValue("load").doubles())
        assertTrue(metrics.getValue("requests").sum.isMonotonic)
        assertFalse(metrics.getValue("load").sum.isMonotonic)
    }

    @Test
    fun `the other instruments record too`() {
        meter.doubleCounter("double").add(0.5) { set("k", "v") }
        meter.longUpDownCounter("updown").add(-1)
        meter.longGauge("long").apply {
            record(1)
            record(2)
        }
        meter.doubleGauge("fraction").bind { set("k", "v") }.record(0.25)
        meter.longHistogram("sizes", boundaries = doubleArrayOf(10.0)).apply {
            record(5)
            record(50)
        }
        meter.doubleHistogram("times").bind { }.record(0.1)
        val metrics = metrics()
        assertEquals(mapOf(K to 0.5), metrics.getValue("double").doubles())
        assertEquals(
            listOf(-1L),
            metrics
                .getValue("updown")
                .longs()
                .values
                .toList(),
        )
        assertEquals(
            listOf(2L),
            metrics
                .getValue("long")
                .longs()
                .values
                .toList(),
        )
        assertEquals(mapOf(K to 0.25), metrics.getValue("fraction").doubles())
        assertEquals(
            listOf(1L, 1L),
            metrics
                .getValue("sizes")
                .histogram.dataPointsList
                .single()
                .bucketCountsList,
        )
        assertEquals(
            16,
            metrics
                .getValue("times")
                .histogram.dataPointsList
                .single()
                .bucketCountsCount,
        )
    }

    @Test
    fun `an attribute block may record something itself`() {
        val outer = meter.longCounter("outer")
        val inner = meter.longCounter("inner")
        outer.add(1) {
            set("before", 1)
            inner.add(1) { set("inside", 1) }
            set("after", 1)
        }
        val metrics = metrics()
        assertEquals(setOf(mapOf<String, Any>("before" to 1L, "after" to 1L)), metrics.getValue("outer").longs().keys)
        assertEquals(setOf(mapOf<String, Any>("inside" to 1L)), metrics.getValue("inner").longs().keys)
    }

    @Test
    fun `the same instrument created twice is one and a different one is not`() {
        meter.longCounter("requests").add(1)
        telemetry.meter("library", "1.2").longCounter("Requests").add(1)
        assertEquals(
            listOf(2L),
            metrics()
                .getValue("requests")
                .longs()
                .values
                .toList(),
        )
        assertSame(meter, telemetry.meter("library", "1.2"))
        meter.longUpDownCounter("REQUESTS").add(7)
        assertEquals(
            listOf(7L),
            metrics()
                .getValue("REQUESTS")
                .longs()
                .values
                .toList(),
        )
    }

    @Test
    fun `observers report at each collection until they are closed`() {
        var size = 1L
        val gauge =
            meter.observableLongGauge("size") {
                observe(size)
                observe(10) { set("queue", "slow") }
            }
        meter.observableDoubleGauge("load") {
            observe(0.5)
            observe(1.5) { set("k", "v") }
        }
        meter.observableLongCounter("total") { observe(4) }
        meter.observableLongUpDownCounter("open") { observe(-4) }
        meter.observableLongGauge("silent") { }
        meter.observableLongGauge("broken") {
            observe(1)
            error("no value")
        }
        val first = metrics()
        assertEquals(mapOf(emptyMap<String, Any>() to 1L, mapOf("queue" to "slow") to 10L), first.getValue("size").longs())
        assertEquals(mapOf(emptyMap<String, Any>() to 0.5, mapOf("k" to "v") to 1.5), first.getValue("load").doubles())
        assertTrue(first.getValue("total").sum.isMonotonic)
        assertFalse(first.getValue("open").sum.isMonotonic)
        assertEquals(setOf("size", "load", "total", "open"), first.keys)
        size = 2
        assertEquals(2L, metrics().getValue("size").longs().getValue(emptyMap()))
        gauge.close()
        assertFalse("size" in metrics())
    }

    @Test
    fun `log records carry severity body attributes and error`() {
        val log = telemetry.logger("library")
        assertSame(log, telemetry.logger("library"))
        log.debug("below the minimum")
        log.debug("below the minimum") { error("must not run") }
        log.info("plain")
        log.warn("detailed") { set("order", 5) }
        val span = telemetry.tracer("library").startSpan("a", null)
        log.error("failed", IllegalStateException("broken"), span)
        val records = logs()
        assertEquals(listOf("plain", "detailed", "failed"), records.map { it.body.stringValue })
        assertEquals(listOf(9, 13, 17), records.map { it.severityNumber.number })
        assertEquals(mapOf<String, Any>("order" to 5L), records[1].attributesList.toMap())
        assertEquals(
            mapOf<String, Any>("exception.type" to "java.lang.IllegalStateException", "exception.message" to "broken"),
            records[2].attributesList.toMap() - "exception.stacktrace",
        )
        assertEquals(span.spanId, ByteBuffer.wrap(records[2].spanId.toByteArray()).long)
        assertEquals(3, records[2].flags)
        assertTrue(records[0].spanId.isEmpty)
        assertEquals(emptyList(), logs())
    }

    @Test
    fun `a stack trace is cut or left out as configured`() {
        val error = IllegalStateException("broken")
        val lengths =
            listOf(16_384, 40, 0).map { length ->
                val sent = mutableListOf<LogRecord>()
                val sdk =
                    TelemetrySdk {
                        limits.stackTraceLength = length
                        export {
                            if (it.signal == Signal.Logs) {
                                val request = ExportLogsServiceRequest.parseFrom(it.bytes.copyOf(it.length))
                                sent += request.getResourceLogs(0).getScopeLogs(0).logRecordsList
                            }
                            ExportResult.Sent
                        }
                    }
                sdk.logger("library").error("failed", error)
                runToEnd { sdk.flush() }
                sent.single().attributesList.toMap()["exception.stacktrace"]
            }
        assertEquals(listOf<Any?>(error.stackTraceToString().take(16_384), error.stackTraceToString().take(40), null), lengths)
    }

    @Test
    fun `a log attribute block that throws writes no record`() {
        val log = telemetry.logger("library")
        assertFailsWith<IllegalStateException> { log.info("a") { error("no value") } }
        assertEquals(emptyList(), logs())
        assertTrue(log.isEnabled(Severity.Info))
    }

    @Test
    fun `what the limits drop is counted`() {
        val limited =
            SdkTelemetry(
                TelemetryConfig().apply {
                    clock = Clock { 7 }
                    limits.seriesPerInstrument = 2
                    limits.attributesPerMeasurement = 1
                    limits.attributesPerSpan = 1
                    limits.nestedRecordings = 1
                    limits.bufferedBytesPerSignal = 60
                },
            )
        val counter = limited.meter("library").longCounter("requests")
        counter.add(1) {
            set("k", 1)
            set("dropped", 1)
        }
        counter.add(1) { set("k", 2) }
        counter.add(1) {
            counter.add(1) { set("too deep", 1) }
            set("k", 1)
        }
        repeat(2) {
            limited.tracer("library").withSpan("a", null) { span ->
                span.set("k", 1)
                span.set("dropped", 1)
            }
            limited.logger("library").info("a message that fills the small buffer")
        }
        val metrics = metrics(limited)
        val requests = metrics.getValue("requests")
        assertEquals(
            listOf(1L, 1L, 2L),
            requests.sum.dataPointsList
                .map { it.asInt }
                .sorted(),
        )
        assertEquals(7, requests.sum.dataPointsList[0].timeUnixNano)
        assertEquals(
            1L,
            metrics
                .getValue("otel.sdk.metric.overflow")
                .longs()
                .values
                .single(),
        )
        assertEquals(
            4L,
            metrics
                .getValue("otel.sdk.attribute.dropped")
                .longs()
                .values
                .single(),
        )
        val full = mapOf<Map<String, Any>, Long>(mapOf("reason" to "buffer_full") to 1L)
        assertEquals(full, metrics.getValue("otel.sdk.span.dropped").longs())
        assertEquals(full, metrics.getValue("otel.sdk.log.dropped").longs())
    }

    @Test
    fun `batches that are given up are counted`() {
        var answer = ExportResult.Rejected
        val failing =
            SdkTelemetry(
                TelemetryConfig().apply {
                    backoff = Backoff(maxAttempts = 1)
                    export { answer }
                },
            )

        fun record() {
            failing.tracer("library").withSpan("a", null) { }
            repeat(2) { failing.logger("library").info("a") }
        }
        record()
        runToEnd { failing.flush() }
        answer = ExportResult.Retry
        record()
        runToEnd { failing.flush() }
        val metrics = metrics(failing)

        fun reasons(
            first: Long,
            second: Long,
        ) = mapOf<Map<String, Any>, Long>(mapOf("reason" to "rejected") to first, mapOf("reason" to "retries_exhausted") to second)
        assertEquals(reasons(1, 1), metrics.getValue("otel.sdk.span.dropped").longs())
        assertEquals(reasons(2, 2), metrics.getValue("otel.sdk.log.dropped").longs())
        assertTrue(mapOf("signal" to "logs", "reason" to "rejected") in metrics.getValue("otel.sdk.export.failed").longs())
    }

    private companion object {
        val K = mapOf<String, Any>("k" to "v")
    }
}
