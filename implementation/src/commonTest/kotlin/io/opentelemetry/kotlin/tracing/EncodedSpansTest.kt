/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.OpenTelemetrySdk
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributeContainer
import io.opentelemetry.kotlin.attributes.AttributesModel
import io.opentelemetry.kotlin.clock.FakeClock
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.error.FakeSdkErrorHandler
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.factory.IdGenerator
import io.opentelemetry.kotlin.init.TracerProviderConfigDsl
import io.opentelemetry.kotlin.tracing.data.SpanData
import io.opentelemetry.kotlin.tracing.export.FakeSpanExporter
import io.opentelemetry.kotlin.tracing.export.SpanExporter
import io.opentelemetry.kotlin.tracing.export.batchSpanProcessor
import io.opentelemetry.kotlin.tracing.export.toProtobufByteArray
import io.opentelemetry.kotlin.tracing.export.toSpanDataList
import io.opentelemetry.kotlin.tracing.model.SpanLink
import io.opentelemetry.kotlin.tracing.sampling.Sampler
import io.opentelemetry.kotlin.tracing.sampling.SamplingResult
import io.opentelemetry.kotlin.tracing.sampling.SamplingResult.Decision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/** Spans from `createOpenTelemetry` that the engine encodes when they end. */
@OptIn(ExperimentalApi::class)
internal class EncodedSpansTest {

    private class EncodedExporter(
        private val fake: FakeSpanExporter = FakeSpanExporter(),
    ) : SpanExporter by fake, Exporter {
        val spans = mutableListOf<SpanData>()

        override suspend fun export(batch: Batch): ExportResult {
            spans += batch.bytes.copyOf(batch.length).toSpanDataList()
            return ExportResult.Sent
        }

        override suspend fun export(telemetry: List<SpanData>): OperationResultCode =
            error("The engine sends encoded batches")
    }

    private class CountingIds : IdGenerator {
        private var count: Byte = 0

        override fun generateSpanIdBytes(): ByteArray = ByteArray(8).also { it[7] = ++count }
        override fun generateTraceIdBytes(): ByteArray = ByteArray(16).also { it[15] = ++count }
    }

    /** Decides by the name of the span, and changes the span in every way that a sampler can. */
    private object NameSampler : Sampler {
        override val description = "by name"

        override fun shouldSample(
            context: Context,
            traceIdBytes: ByteArray,
            name: String,
            spanKind: SpanKind,
            attributes: AttributeContainer,
            links: List<SpanLink>,
        ) = object : SamplingResult {
            override val decision = when (name) {
                "dropped" -> Decision.DROP
                "recorded" -> Decision.RECORD_ONLY
                else -> Decision.RECORD_AND_SAMPLE
            }
            override val attributes = AttributesModel().apply {
                setLongAttribute("seen.attributes", attributes.attributes.size.toLong())
                setLongAttribute("seen.links", links.size.toLong())
            }
            override val traceState = SpanContext.create("", "") { traceState { put("sampler", "yes") } }.traceState
        }
    }

    private val encodedErrors = FakeSdkErrorHandler()
    private val officialErrors = FakeSdkErrorHandler()

    /** The SDK exports on a dispatcher of its own, so its timeouts must not run on the virtual time of [runTest]. */
    private fun test(body: suspend () -> Unit) = runTest { withContext(Dispatchers.Default) { body() } }

    private fun sdk(
        exporter: SpanExporter,
        errors: FakeSdkErrorHandler,
        ids: IdGenerator?,
        config: TracerProviderConfigDsl.() -> Unit = {},
    ) = createOpenTelemetry {
        errorHandler(errors)
        clock(FakeClock(time = 5))
        ids?.let { idGenerator { it } }
        resource("https://example.com/schema") { setStringAttribute("service.name", "checkout") }
        tracerProvider {
            spanLimits {
                attributeCountLimit = 5
                attributeValueLengthLimit = 6
                eventCountLimit = 2
                linkCountLimit = 2
                attributeCountPerEventLimit = 1
                attributeCountPerLinkLimit = 1
            }
            export { batchSpanProcessor(exporter, scheduleDelay = 1.hours) }
            config()
        }
    }

    /** Compares both paths with ids and decisions of the engine, of an id generator and of a sampler. */
    private suspend fun assertSameAsOfficial(
        emit: OpenTelemetrySdk.(Tracer) -> Unit,
    ): List<SpanData> {
        assertSameAsOfficial({ CountingIds() }, {}, emit)
        assertSameAsOfficial({ CountingIds() }, { sampler { NameSampler } }, emit)
        return assertSameAsOfficial({ null }, {}, emit)
    }

    private suspend fun assertSameAsOfficial(
        ids: () -> IdGenerator?,
        config: TracerProviderConfigDsl.() -> Unit,
        emit: OpenTelemetrySdk.(Tracer) -> Unit,
    ): List<SpanData> {
        val encoded = EncodedExporter()
        val official = FakeSpanExporter()
        for ((exporter, errors) in listOf(encoded to encodedErrors, official to officialErrors)) {
            val sdk = sdk(exporter, errors, ids(), config)
            // The merge of the resources reports a conflict, which has nothing to do with spans.
            errors.errors.clear()
            val tracer = sdk.tracerProvider.getTracer("library", "1.0", "https://example.com/library") {
                setBooleanAttribute("scope", true)
            }
            sdk.emit(tracer)
            assertEquals(OperationResultCode.Success, sdk.forceFlush())
            sdk.shutdown()
        }
        val expected = official.exports.toProtobufByteArray().toSpanDataList().content()
        val actual = encoded.spans.content()
        expected.zip(actual) { a, b -> assertEquals(a, b) }
        assertEquals(expected.size, actual.size)
        assertEquals(officialErrors.misuses(), encodedErrors.misuses())
        assertEquals(officialErrors.userCodeErrors.size, encodedErrors.userCodeErrors.size)
        return encoded.spans
    }

    /** Answers only when [maxConcurrentBatches] batches are there. */
    private class MeetingExporter(
        override val maxConcurrentBatches: Int,
        private val fake: FakeSpanExporter = FakeSpanExporter(),
    ) : SpanExporter by fake, Exporter {
        private val arrived = MutableStateFlow(0)

        override suspend fun export(batch: Batch): ExportResult {
            arrived.update { it + 1 }
            arrived.first { it >= maxConcurrentBatches }
            return ExportResult.Sent
        }
    }

    @Test
    fun `batches are exported at the same time if the exporter allows it`() = test {
        val sdk = createOpenTelemetry {
            errorHandler(encodedErrors)
            tracerProvider {
                export { batchSpanProcessor(MeetingExporter(3), scheduleDelay = 1.hours, maxExportBatchSize = 64) }
            }
        }
        val tracer = sdk.tracerProvider.getTracer("library")
        repeat(3) {
            tracer.startSpan("large") { setStringAttribute("text", "a".repeat(LARGER_THAN_A_BATCH)) }.end()
        }
        assertEquals(OperationResultCode.Success, sdk.forceFlush())
        sdk.shutdown()
    }

    private companion object {
        /** 64 spans count as 64 KiB. */
        const val LARGER_THAN_A_BATCH = 70_000
    }

    /** Without what a span dropped first: the engine sees links before the span is full of attributes. */
    private fun FakeSdkErrorHandler.misuses() = apiMisuses.map { it.message.substringAfter(" dropped because ") }

    /** Every id is replaced by the position where it occurs first, because the engine makes its own. */
    private fun List<SpanData>.content(): List<List<Any?>> {
        val ids = mutableListOf<String>()
        fun known(id: String): Any = when {
            id.all { it == '0' } -> "none"
            id in ids -> ids.indexOf(id)
            else -> ids.size.also { ids += id }
        }

        fun SpanContext.content() = listOf(
            known(traceId),
            known(spanId),
            traceFlags.isSampled,
            traceFlags.isRandom,
            isRemote,
            traceState.asMap(),
        )
        return map { span ->
            listOf(
                span.name,
                span.spanKind,
                span.spanType,
                span.status.statusCode,
                span.status.description,
                span.startTimestamp,
                span.endTimestamp,
                span.spanContext.content(),
                span.parent.content(),
                span.attributes,
                span.droppedAttributesCount,
                span.events.map { listOf(it.name, it.timestamp, it.attributes, it.droppedAttributesCount) },
                span.droppedEventsCount,
                span.links.map { listOf(it.spanContext.content(), it.attributes, it.droppedAttributesCount) },
                span.droppedLinksCount,
                span.resource.attributes,
                span.resource.schemaUrl,
                span.instrumentationScopeInfo.name,
                span.instrumentationScopeInfo.version,
                span.instrumentationScopeInfo.schemaUrl,
                span.instrumentationScopeInfo.attributes,
            )
        }
    }

    private fun childOf(span: Span): Context = Span.storeInContext(Context.root(), span)

    private fun remote(sampled: Boolean): SpanContext =
        SpanContext.create("0af7651916cd43dd8448eb211c80319c", "b7ad6b7169203331") {
            isSampled = sampled
            isRemote = true
            traceState { put("vendor", "a") }
        }

    @Test
    fun `names kinds times and statuses are the same as on the official path`() = test {
        val spans = assertSameAsOfficial { tracer ->
            for (kind in SpanKind.entries) tracer.startSpan(kind.name, spanKind = kind).end()
            tracer.startSpan("typed", startTimestamp = 7, spanType = "http.client").apply {
                setName("renamed")
                setName(" ")
                setStatus(StatusData.Error("broken"))
                end(9)
            }
            tracer.startSpan("backwards", startTimestamp = 7).end(3)
            tracer.startSpan("wrong type", spanType = "2http").end()
            tracer.startSpan("wrong type again", spanType = "a b").end()
            tracer.startSpan("ok").apply {
                setStatus(StatusData.Error(null))
                setStatus(StatusData.Ok)
                setStatus(StatusData.Error("late"))
                end()
                end()
                setName("too late")
            }
            assertFalse(tracer.startSpan(" ").isRecording())
        }
        assertEquals("renamed", spans[SpanKind.entries.size].name)
    }

    @Test
    fun `traces are the same as on the official path`() = test {
        val spans = assertSameAsOfficial { tracer ->
            val root = tracer.startSpan("root", Context.root())
            val child = tracer.startSpan("child", childOf(root))
            tracer.startSpan("grandchild", childOf(child)).end()
            child.end()
            root.end()
            for (sampled in listOf(true, false)) {
                val span = tracer.startSpan("server", SpanContext.storeInContext(Context.root(), remote(sampled)))
                assertTrue(span.parent.isRemote)
                assertEquals("b7ad6b7169203331", span.parent.spanId)
                tracer.startSpan("below server", childOf(span)).end()
                span.end()
            }
            for (name in listOf("dropped", "recorded")) {
                val span = tracer.startSpan(name)
                tracer.startSpan("below $name", childOf(span)).end()
                span.end()
            }
        }
        assertEquals(spans[0].parent.spanId, spans[1].spanContext.spanId)
    }

    @Test
    fun `attributes and their limits are the same as on the official path`() = test {
        val spans = assertSameAsOfficial { tracer ->
            val kinds = tracer.startSpan("kinds") { setStringAttribute("initial", "longer than the limit") }
            kinds.setLongAttribute("long", 1)
            kinds.setLongAttribute("long", 2)
            kinds.setAnyValueAttribute("any", AnyValue.ListValue(listOf(AnyValue.StringValue("1234567"))))
            kinds.setByteArrayAttribute("bytes", ByteArray(9))
            kinds.end()
            val full = tracer.startSpan("full") { repeat(7) { setLongAttribute("key$it", it.toLong()) } }
            full.setBooleanAttribute("more", true)
            full.setBooleanAttribute("key0", true)
            full.end()
        }
        assertEquals(listOf(0, 3), spans.map { it.droppedAttributesCount })
    }

    @Test
    fun `events and links and their limits are the same as on the official path`() = test {
        val spans = assertSameAsOfficial { tracer ->
            val span = tracer.startSpan("span") {
                addLink(remote(true)) { repeat(3) { setLongAttribute("key$it", 1) } }
                addLink(SpanContext.invalid)
                addLink(SpanContext.invalid) { setLongAttribute("alone", 1) }
                addLink(remote(false))
            }
            span.addLink(remote(false))
            span.addEvent("first", 8) { repeat(3) { setLongAttribute("key$it", 1) } }
            span.addEvent("second") { error("broken") }
            span.addEvent("third")
            span.end()
            span.addEvent("late")
            tracer.startSpan("other").apply {
                addLink(span.spanContext)
                end()
            }
        }
        val span = spans.first()
        assertEquals(listOf(2, 1, 2, 2), listOf(span.links.size, span.droppedEventsCount, span.events.size, span.droppedLinksCount))
    }

    @Test
    fun `a span of code that throws is kept`() = test {
        val spans = assertSameAsOfficial { tracer ->
            tracer.startSpan("span") {
                setLongAttribute("before", 1)
                error("broken")
            }.end()
            val hostile = object : AbstractList<String>() {
                override val size = 2
                override fun get(index: Int): String = error("broken")
            }
            tracer.startSpan("hostile").apply {
                setStringListAttribute("list", hostile)
                end()
            }
        }
        assertEquals(2, spans.size)
    }

    @Test
    fun `after a shutdown the parent goes on instead of a new span`() = test {
        val exporter = EncodedExporter()
        val sdk = sdk(exporter, encodedErrors, null)
        val tracer = sdk.tracerProvider.getTracer("library")
        val open = tracer.startSpan("open")
        tracer.startSpan("ended").end()
        assertTrue(tracer.enabled())
        assertEquals(OperationResultCode.Success, sdk.shutdown())
        open.end()
        assertFalse(tracer.enabled())
        val late = tracer.startSpan("late", childOf(open))
        assertFalse(late.isRecording())
        assertEquals(open.spanContext.spanId, late.spanContext.spanId)
        late.end()
        assertEquals(listOf("ended"), exporter.spans.map { it.name })
    }
}
