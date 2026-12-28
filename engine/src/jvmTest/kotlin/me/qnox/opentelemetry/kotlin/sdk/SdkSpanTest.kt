/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest
import io.opentelemetry.proto.common.v1.KeyValue
import me.qnox.opentelemetry.kotlin.Span
import me.qnox.opentelemetry.kotlin.SpanKind
import me.qnox.opentelemetry.kotlin.StatusCode
import java.nio.ByteBuffer
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import io.opentelemetry.proto.trace.v1.Span as ExportedSpan

/** Records spans through the public API and reads them with the official message classes. */
class SdkSpanTest {
    private val telemetry = SdkTelemetry()
    private val tracer = telemetry.tracer("library", "1.2")

    private fun spans(from: SdkTelemetry = telemetry): Map<String, ExportedSpan> {
        val writer = ProtobufWriter()
        from.spans.fill(writer)
        return ExportTraceServiceRequest
            .parseFrom(writer.toByteArray())
            .resourceSpansList
            .flatMap { it.scopeSpansList }
            .flatMap { it.spansList }
            .associateBy { it.name }
    }

    private fun List<KeyValue>.toMap(): Map<String, Any> =
        associate {
            it.key to
                when {
                    it.value.hasIntValue() -> it.value.intValue
                    it.value.hasDoubleValue() -> it.value.doubleValue
                    it.value.hasBoolValue() -> it.value.boolValue
                    else -> it.value.stringValue
                }
        }

    @Test
    fun `a child belongs to the trace of its parent`() {
        tracer.withSpan("root", null) { root ->
            tracer.withSpan("child", root, SpanKind.Client) { child ->
                assertEquals(root.spanId, child.parentSpanId)
                assertTrue(child.isRecording)
            }
        }
        val spans = spans()
        val root = spans.getValue("root")
        val child = spans.getValue("child")
        assertEquals(root.traceId, child.traceId)
        assertEquals(root.spanId, child.parentSpanId)
        assertTrue(root.parentSpanId.isEmpty)
        assertEquals(16 to 8, root.traceId.size() to root.spanId.size())
        assertEquals(ExportedSpan.SpanKind.SPAN_KIND_INTERNAL to ExportedSpan.SpanKind.SPAN_KIND_CLIENT, root.kind to child.kind)
        assertTrue(root.startTimeUnixNano <= child.startTimeUnixNano && child.endTimeUnixNano <= root.endTimeUnixNano)
        assertEquals(3, root.flags)
        assertEquals(emptyMap(), spans())
        assertSame(tracer, telemetry.tracer("library", "1.2"))
    }

    @Test
    fun `a key set twice keeps its last value`() {
        tracer.withSpan("a", null) { span ->
            span.set("key", "a long first value ".repeat(40))
            span.set("ke", 1)
            span.event("between")
            span.set("key2", 0.5)
            span.set("key", true)
            span.set("ke", "é")
            span.set("", "no key")
        }
        val span = spans().getValue("a")
        assertEquals(3, span.attributesCount)
        assertEquals(mapOf("key" to true, "ke" to "é", "key2" to 0.5), span.attributesList.toMap())
        assertEquals(listOf("between"), span.eventsList.map { it.name })
    }

    @Test
    fun `attributes and events beyond the limits are dropped`() {
        tracer.withSpan("a", null) { span ->
            repeat(200) { span.set("key$it", it) }
            repeat(200) { i -> span.event("event") { set("i", i) } }
            span.set("key0", "replaced")
        }
        val span = spans().getValue("a")
        assertEquals(128 to 128, span.attributesCount to span.eventsCount)
        assertEquals("replaced", span.attributesList.toMap()["key0"])
        assertEquals(
            mapOf<String, Any>("i" to 127L),
            span.eventsList
                .last()
                .attributesList
                .toMap(),
        )
    }

    @Test
    fun `a failure is an error with an exception event`() {
        assertFailsWith<IllegalStateException> { tracer.withSpan("failed", null) { error("broken") } }
        assertFailsWith<CancellationException> { tracer.withSpan("cancelled", null) { throw CancellationException() } }
        tracer.withSpan("fine", null) { it.setStatus(StatusCode.Ok) }
        val spans = spans()
        val failed = spans.getValue("failed")
        assertEquals(StatusCode.Error.ordinal to "broken", failed.status.codeValue to failed.status.message)
        val event = failed.eventsList.single()
        assertEquals("exception", event.name)
        assertEquals(
            mapOf<String, Any>("exception.type" to "java.lang.IllegalStateException", "exception.message" to "broken"),
            event.attributesList.toMap() - "exception.stacktrace",
        )
        val cancelled = spans.getValue("cancelled")
        assertFalse(cancelled.hasStatus())
        assertEquals(mapOf<String, Any>("coroutine.cancelled" to true), cancelled.attributesList.toMap())
        assertEquals(StatusCode.Ok.ordinal, spans.getValue("fine").status.codeValue)
    }

    @Test
    fun `an ended span is exported once and takes nothing more`() {
        val span = tracer.startSpan("a", null)
        span.end()
        span.set("late", 1)
        span.event("late")
        span.end()
        assertEquals(0, spans().getValue("a").attributesCount)
        assertEquals(emptyMap(), spans())
    }

    private fun Span.headers(): Map<String, String> = buildMap { inject { name, value -> put(name, value) } }

    @Test
    fun `a trace crosses processes in its headers`() {
        val headers =
            mapOf("traceparent" to "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01", "tracestate" to "a=b")
        tracer.withSpan("server", headers::get) { span ->
            val outgoing = span.headers()
            assertTrue(outgoing.getValue("traceparent").matches(Regex("00-0af7651916cd43dd8448eb211c80319c-[0-9a-f]{16}-01")))
            assertEquals("a=b", outgoing["tracestate"])
            assertEquals(outgoing, tracer.startSpan("other", null).let { outgoing })
            val bytes = ByteArray(60)
            assertEquals(55, span.writeTraceparent(bytes, 5))
            assertEquals(outgoing["traceparent"], bytes.decodeToString(5))
            tracer.withSpan("child", span) { assertEquals("a=b", it.traceState) }
        }
        val server = spans().getValue("server")
        assertEquals(0xb7ad6b7169203331uL.toLong(), ByteBuffer.wrap(server.parentSpanId.toByteArray()).long)
        assertEquals("a=b", server.traceState)
        assertEquals(ExportedSpan.SpanKind.SPAN_KIND_SERVER, server.kind)
    }

    @Test
    fun `an unsampled parent leaves its children out`() {
        val headers = mapOf("traceparent" to "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-00")
        tracer.withSpan("server", headers::get) { span ->
            assertFalse(span.isRecording)
            span.set("a", 1)
            tracer.withSpan("child", span) { assertTrue(it.headers().getValue("traceparent").endsWith("-00")) }
        }
        assertEquals(emptyMap(), spans())
    }

    @Test
    fun `invalid headers start a new trace`() {
        val trace = "0af7651916cd43dd8448eb211c80319c"
        val invalid =
            listOf(
                null,
                "",
                "00-$trace-b7ad6b7169203331",
                "ff-$trace-b7ad6b7169203331-01",
                "00-$trace-b7ad6b7169203331-01-more",
                "01-$trace-b7ad6b7169203331-01more",
                "00-${trace.uppercase()}-b7ad6b7169203331-01",
                "00-${"0".repeat(32)}-b7ad6b7169203331-01",
                "00-$trace-0000000000000000-01",
                "00_$trace-b7ad6b7169203331-01",
            )
        for (header in invalid) {
            tracer.withSpan("a", { header }) { assertEquals(0L, it.parentSpanId, "$header") }
        }
        tracer.withSpan("a", { "01-$trace-b7ad6b7169203331-01-more" }) { assertEquals(0x0af7651916cd43dd, it.traceIdHigh) }
    }

    private fun sampling(sampler: Sampler) = SdkTelemetry(TelemetryConfig().apply { this.sampler = sampler })

    @Test
    fun `only a parent based sampler follows the parent`() {
        val sampled = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"

        fun decisions(sampler: Sampler): List<Boolean> {
            val tracer = sampling(sampler).tracer("a")
            return listOf(
                tracer.startSpan("root", null).isRecording,
                tracer.withSpan("sampled", { sampled }) { it.isRecording },
                tracer.withSpan("not sampled", { sampled.dropLast(1) + "0" }) { it.isRecording },
            )
        }
        assertEquals(listOf(true, true, true), decisions(Sampler.AlwaysOn))
        assertEquals(listOf(false, false, false), decisions(Sampler.AlwaysOff))
        assertEquals(listOf(true, true, false), decisions(Sampler.ParentBased(Sampler.AlwaysOn)))
        assertEquals(listOf(false, true, false), decisions(Sampler.ParentBased(Sampler.AlwaysOff)))
    }

    @Test
    fun `a late call on an ended span never reaches the span that reuses its memory`() {
        val spans = 20_000
        val current = AtomicReference<Span>()
        val done = AtomicBoolean()
        val late =
            List(2) {
                thread {
                    while (!done.get()) current.get()?.let { span -> span.set("owner", span.name) }
                }
            }
        val exported = mutableMapOf<String, ExportedSpan>()
        repeat(spans) { i ->
            val span = tracer.startSpan("span$i", null)
            current.set(span)
            span.set("size", i)
            span.end()
            if (i % 1_000 == 0) exported += spans()
        }
        done.set(true)
        late.forEach(Thread::join)
        exported += spans()
        assertEquals(spans, exported.size)
        for ((name, span) in exported) {
            val attributes = span.attributesList.toMap()
            assertEquals(name, "span${attributes["size"]}")
            assertEquals(name, attributes["owner"] ?: name)
        }
    }

    @Test
    fun `the sampler records its share of the new traces`() {
        fun share(ratio: Double): Double {
            val sampled = sampling(Sampler.TraceIdRatio(ratio)).tracer("a")
            return (1..10_000).count { sampled.startSpan("a", null).isRecording } / 10_000.0
        }
        assertEquals(0.0, share(0.0))
        assertEquals(1.0, share(1.0))
        assertEquals(0.25, share(0.25), 0.05)
        assertFailsWith<IllegalArgumentException> { Sampler.TraceIdRatio(1.5) }
    }

    @Test
    fun `threads can write to one span`() {
        tracer.withSpan("a", null) { span ->
            val threads = List(4) { t -> thread { repeat(2_000) { span.set("key${(it + t) % 20}", it) } } }
            threads.forEach(Thread::join)
        }
        assertEquals(
            (0 until 20).map { "key$it" }.toSet(),
            spans()
                .getValue("a")
                .attributesList
                .map { it.key }
                .toSet(),
        )
        assertEquals(20, tracerKeys())
    }

    private fun tracerKeys(): Int {
        val span = tracer.startSpan("b", null)
        repeat(40) { span.set("key${it % 20}", it) }
        span.end()
        return spans().getValue("b").attributesCount
    }
}
