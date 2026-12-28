/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest
import io.opentelemetry.proto.common.v1.KeyValue
import io.opentelemetry.proto.metrics.v1.AggregationTemporality
import io.opentelemetry.proto.metrics.v1.Metric
import io.opentelemetry.proto.trace.v1.Span
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Reads the encoded requests with the official message classes. */
class OtlpTest {
    private val resource =
        encodeResource(
            attributes {
                set("service.name", "shop")
                set("service.instance", 3L)
            },
        )
    private val scope = Scope("library", "1.2")

    private fun metrics(
        vararg instruments: Instrument,
        encoder: MetricsEncoder = MetricsEncoder(scope, resource, 100),
    ): List<Metric> {
        val writer = ProtobufWriter()
        encoder.encode(arrayOf(*instruments), 200, writer)
        val resourceMetrics = ExportMetricsServiceRequest.parseFrom(writer.toByteArray()).resourceMetricsList.single()
        assertEquals(mapOf("service.name" to "shop", "service.instance" to 3L), resourceMetrics.resource.attributesList.toMap())
        val scopeMetrics = resourceMetrics.scopeMetricsList.single()
        assertEquals("library" to "1.2", scopeMetrics.scope.name to scopeMetrics.scope.version)
        return scopeMetrics.metricsList
    }

    @Test
    fun `sums keep their attributes and values`() {
        val requests = LongSum("requests", "{request}", "Handled requests", monotonic = true)
        val ok =
            requests.series.indexOf(
                attributes {
                    set("pool", "é")
                    set("cached", true)
                    set("load", 0.5)
                    set("status", 200L)
                },
            )
        requests.add(0, ok, 3)
        requests.add(1, ok, 4)
        requests.add(0, requests.series.unattributed(), 1)
        val load = DoubleSum("load", monotonic = false)
        load.add(0, load.series.unattributed(), -2.5)

        val (first, second) = metrics(requests, load)
        assertEquals(listOf("requests", "{request}", "Handled requests"), listOf(first.name, first.unit, first.description))
        assertTrue(first.sum.isMonotonic)
        assertEquals(AggregationTemporality.AGGREGATION_TEMPORALITY_CUMULATIVE, first.sum.aggregationTemporality)
        val values = first.sum.dataPointsList.associate { it.attributesList.toMap() to it.asInt }
        assertEquals(
            mapOf(mapOf("pool" to "é", "cached" to true, "load" to 0.5, "status" to 200L) to 7L, emptyMap<String, Any>() to 1L),
            values,
        )
        assertTrue(first.sum.dataPointsList.all { it.startTimeUnixNano == 100L && it.timeUnixNano == 200L })
        assertFalse(second.sum.isMonotonic)
        assertEquals(
            -2.5,
            second.sum.dataPointsList
                .single()
                .asDouble,
        )
    }

    @Test
    fun `gauges and histograms round trip`() {
        val longs = LongGauge("long").apply { set(series.unattributed(), -1) }
        val doubles = DoubleGauge("double").apply { set(series.unattributed(), 0.25) }
        val latency = Histogram("latency", "s", bounds = doubleArrayOf(1.0, 2.0))
        val series = latency.series.indexOf(attributes { set("route", "/") })
        listOf(0.5, 1.5, 1.75, 7.0).forEach { latency.record(0, series, it) }

        val (first, second, third) = metrics(longs, doubles, latency)
        assertEquals(
            -1,
            first.gauge.dataPointsList
                .single()
                .asInt,
        )
        assertEquals(
            0.25,
            second.gauge.dataPointsList
                .single()
                .asDouble,
        )
        assertEquals(AggregationTemporality.AGGREGATION_TEMPORALITY_CUMULATIVE, third.histogram.aggregationTemporality)
        val point = third.histogram.dataPointsList.single()
        assertEquals(mapOf<String, Any>("route" to "/"), point.attributesList.toMap())
        assertEquals(4L to 10.75, point.count to point.sum)
        assertEquals(listOf(1L, 2L, 1L), point.bucketCountsList)
        assertEquals(listOf(1.0, 2.0), point.explicitBoundsList)
        assertEquals(0.5 to 7.0, point.min to point.max)
    }

    @Test
    fun `an instrument that never recorded is left out`() {
        val used = LongSum("used", monotonic = true).apply { add(0, series.unattributed(), 1) }
        assertEquals(listOf("used"), metrics(LongSum("unused", monotonic = true), used, Histogram("none")).map { it.name })
    }

    @Test
    fun `an encoder can be used again`() {
        val encoder = MetricsEncoder(scope, resource, 100)
        val latency = Histogram("latency", bounds = doubleArrayOf(1.0))
        val series = latency.series.indexOf(attributes { set("route", "/") })
        latency.record(0, series, 0.5)
        val first = metrics(latency, encoder = encoder)
        assertEquals(first, metrics(latency, encoder = encoder))
    }

    @Test
    fun `spans round trip`() {
        val queue = RecordQueue()
        queue.append(0) {
            SpanFields.identity(it, 0x0102030405060708, 0x1112131415161718, 0x2122232425262728, 0x3132333435363738)
            SpanFields.description(it, "GET /items", Span.SpanKind.SPAN_KIND_SERVER_VALUE, 10, 20)
            it.attributes(SpanFields.ATTRIBUTES, attributes { set("status", 200L) })
            SpanFields.event(it, 15, "retry", attributes { set("attempt", 2L) })
            SpanFields.event(it, 16, "done", null)
            SpanFields.status(it, 2, "failed")
        }
        queue.append(1) {
            SpanFields.identity(it, 1, 2, 3, 0)
            SpanFields.description(it, "root", Span.SpanKind.SPAN_KIND_INTERNAL_VALUE, 1, 2)
            SpanFields.status(it, 1, null)
        }
        val spans =
            ExportTraceServiceRequest
                .parseFrom(request(queue))
                .resourceSpansList
                .single()
                .scopeSpansList
                .single()
                .spansList
        val span = spans.first()
        assertEquals("01020304050607081112131415161718", span.traceId.toByteArray().toHexString())
        assertEquals("2122232425262728", span.spanId.toByteArray().toHexString())
        assertEquals("3132333435363738", span.parentSpanId.toByteArray().toHexString())
        assertEquals("GET /items" to Span.SpanKind.SPAN_KIND_SERVER, span.name to span.kind)
        assertEquals(10L to 20L, span.startTimeUnixNano to span.endTimeUnixNano)
        assertEquals(mapOf<String, Any>("status" to 200L), span.attributesList.toMap())
        assertEquals(listOf(15L to "retry", 16L to "done"), span.eventsList.map { it.timeUnixNano to it.name })
        assertEquals(
            mapOf<String, Any>("attempt" to 2L),
            span.eventsList
                .first()
                .attributesList
                .toMap(),
        )
        assertEquals(2 to "failed", span.status.codeValue to span.status.message)
        assertTrue(spans.last().parentSpanId.isEmpty)
    }

    @Test
    fun `logs round trip`() {
        val queue = RecordQueue()
        queue.append(0) {
            LogFields.description(it, 30, 30, 9, "handled 😀")
            it.attributes(LogFields.ATTRIBUTES, attributes { set("pool", "a") })
            LogFields.identity(it, 1, 2, 3, 1)
        }
        val log =
            ExportLogsServiceRequest
                .parseFrom(
                    request(queue),
                ).resourceLogsList
                .single()
                .scopeLogsList
                .single()
                .logRecordsList
                .single()
        assertEquals("handled 😀", log.body.stringValue)
        assertEquals(listOf(30L, 30L), listOf(log.timeUnixNano, log.observedTimeUnixNano))
        assertEquals(9 to 1, log.severityNumberValue to log.flags)
        assertEquals("0000000000000003", log.spanId.toByteArray().toHexString())
        assertEquals(mapOf<String, Any>("pool" to "a"), log.attributesList.toMap())
    }

    private fun request(queue: RecordQueue): ByteArray {
        val records = ProtobufWriter()
        queue.drainTo(records)
        return ProtobufWriter().also { it.request(resource, scope, records) }.toByteArray()
    }

    private fun List<KeyValue>.toMap(): Map<String, Any> =
        associate {
            val value = it.value
            it.key to
                when {
                    value.hasStringValue() -> value.stringValue
                    value.hasBoolValue() -> value.boolValue
                    value.hasIntValue() -> value.intValue
                    else -> value.doubleValue
                }
        }

    @Test
    fun `attributes of every length and script are encoded`() {
        val texts = (0..300).map { "a".repeat(it) } + listOf("é", "aé", "a".repeat(117) + "é", "日本", "😀")
        val keys = listOf("k", "ключ", "k".repeat(100), "k".repeat(118), "k".repeat(200))
        for (key in keys) {
            val writer = ProtobufWriter()
            val longs = listOf(0, 1, -1, Long.MAX_VALUE, Long.MIN_VALUE)
            for (text in texts) writer.attribute(9, key, text)
            for (long in longs) writer.attribute(9, key, long)
            writer.attribute(9, key, 0.1)
            writer.attribute(9, key, true)
            writer.attribute(9, key, false)
            val attributes = Span.parseFrom(writer.toByteArray()).attributesList
            assertEquals(setOf(key), attributes.map { it.key }.toSet())
            val values = attributes.map { it.value }
            assertEquals(texts, values.take(texts.size).map { it.stringValue })
            assertEquals(longs, values.drop(texts.size).take(longs.size).map { it.intValue })
            assertEquals(0.1, values[texts.size + longs.size].doubleValue)
            assertEquals(listOf(true, false), values.takeLast(2).onEach { assertTrue(it.hasBoolValue()) }.map { it.boolValue })
        }
    }
}
