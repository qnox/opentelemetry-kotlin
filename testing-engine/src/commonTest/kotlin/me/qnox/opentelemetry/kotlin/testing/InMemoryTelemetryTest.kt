/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

import kotlinx.coroutines.test.runTest
import me.qnox.opentelemetry.kotlin.SpanKind
import me.qnox.opentelemetry.kotlin.sdk.Clock
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InMemoryTelemetryTest {
    private val exported = InMemoryTelemetry()
    private var now = 1_000L
    private val sdk =
        TelemetrySdk {
            resource { set("service.name", "test") }
            clock = Clock { now }
            export(exported)
        }
    private val none = emptyMap<String, Any?>()

    @Test
    fun `it reads metrics`() =
        runTest {
            val meter = sdk.meter("library")
            val requests = meter.longCounter("requests", "{request}", "Handled requests")
            requests.add(Long.MAX_VALUE - 1)
            requests.add(1) { set("pool", "a") }
            meter.doubleGauge("load").record(-0.5) {
                set("ratio", 0.25)
                set("busy", true)
                set("zone", -3)
            }
            val latency = meter.doubleHistogram("latency", boundaries = doubleArrayOf(1.0, 2.0))
            listOf(0.5, 1.5, 1.75, 9.0).forEach(latency::record)
            sdk.flush()

            val metric = checkNotNull(exported.metric("requests"))
            assertEquals(listOf("{request}", "Handled requests", "library"), listOf(metric.unit, metric.description, metric.scope))
            assertEquals(mapOf<String, Any?>("service.name" to "test"), metric.resource)
            assertTrue(metric.isMonotonic)
            assertEquals<Map<Map<String, Any?>, Number>>(mapOf(none to Long.MAX_VALUE - 1, mapOf("pool" to "a") to 1L), metric.values)
            val load = checkNotNull(exported.metric("load"))
            assertFalse(load.isMonotonic)
            assertEquals<Map<Map<String, Any?>, Number>>(mapOf(mapOf("ratio" to 0.25, "busy" to true, "zone" to -3L) to -0.5), load.values)
            val histogram = RecordedHistogram(4, 12.75, listOf(1.0, 2.0), listOf(1L, 2L, 1L))
            assertEquals(mapOf(none to histogram), exported.metric("latency")?.histograms)
            assertNull(exported.metric("other"))

            requests.add(2) { set("pool", "a") }
            sdk.meter("second").longGauge("load").record(1)
            sdk.flush()
            assertEquals<Number?>(3L, exported.metric("requests")?.values?.get(mapOf("pool" to "a")))
            assertFailsWith<IllegalArgumentException> { exported.metric("load") }
        }

    @Test
    fun `it reads logs and spans`() =
        runTest {
            val log = sdk.logger("library")
            sdk.tracer("library").withSpan("parent", null, SpanKind.Server) { parent ->
                parent.set("key", "grüße")
                now = 2_000
                parent.event("retry") { set("attempt", 2) }
                assertFailsWith<IllegalStateException> { sdk.tracer("library").withSpan("child", parent) { error("broken") } }
                log.warn("slow", parent) { set("millis", 250) }
            }
            log.info("plain")
            sdk.flush()

            val (child, parent) = exported.spans
            assertEquals(listOf("child", "parent"), listOf(child.name, parent.name))
            assertEquals(listOf(parent.traceId, parent.spanId, ""), listOf(child.traceId, child.parentSpanId, parent.parentSpanId))
            assertEquals(listOf(32, 16), listOf(parent.traceId.length, parent.spanId.length))
            assertEquals(2 to mapOf<String, Any?>("key" to "grüße"), parent.kind to parent.attributes)
            assertEquals(1_000L to 2_000L, parent.startEpochNanos to parent.endEpochNanos)
            val event = parent.events.single()
            assertEquals(
                Triple("retry", 2_000L, mapOf<String, Any?>("attempt" to 2L)),
                Triple(event.name, event.epochNanos, event.attributes),
            )
            assertEquals(listOf(2 to "broken", 0 to ""), listOf(child, parent).map { it.status to it.statusMessage })
            assertEquals("library" to "test", parent.scope to parent.resource["service.name"])

            val (slow, plain) = exported.logs
            assertEquals(listOf("slow", 13, 2_000L), listOf(slow.body, slow.severityNumber, slow.epochNanos))
            assertEquals(parent.traceId to parent.spanId, slow.traceId to slow.spanId)
            assertEquals(mapOf<String, Any?>("millis" to 250L), slow.attributes)
            assertEquals(listOf("plain", "", ""), listOf(plain.body, plain.traceId, plain.spanId))
            assertEquals("library" to "test", plain.scope to plain.resource["service.name"])

            log.info("later")
            sdk.flush()
            assertEquals(listOf<Any?>("slow", "plain", "later"), exported.logs.map { it.body })
            exported.clear()
            assertTrue(exported.logs.isEmpty() && exported.spans.isEmpty() && exported.metrics.isEmpty())
        }

    @OptIn(TelemetryEngineApi::class)
    @Test
    fun `it reads structured values`() =
        runTest {
            val body = mapOf("list" to listOf(1L, "two", null, 0.5), "bytes" to byteArrayOf(1, 2), "flag" to false)
            val engine = sdk.engines.logs(ScopeDescription("library"))
            engine.emit(0, body, null, null, null, severityText = "custom", eventName = "event")
            sdk.flush()
            val record = exported.logs.single()
            assertEquals(listOf(0, "custom", "event"), listOf(record.severityNumber, record.severityText, record.eventName))
            val read = record.body as Map<*, *>
            assertEquals(listOf(body["list"], false), listOf(read["list"], read["flag"]))
            assertContentEquals(byteArrayOf(1, 2), read["bytes"] as ByteArray)
        }
}
