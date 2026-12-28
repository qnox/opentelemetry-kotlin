/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.NoopOpenTelemetry
import io.opentelemetry.kotlin.OpenTelemetrySdk
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.init.OpenTelemetryConfigDsl
import io.opentelemetry.kotlin.logging.LoggerConfigImpl
import io.opentelemetry.kotlin.logging.SeverityNumber
import io.opentelemetry.kotlin.logging.export.FakeLogRecordExporter
import io.opentelemetry.kotlin.logging.export.LogRecordExporter
import io.opentelemetry.kotlin.logging.export.batchLogRecordProcessor
import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.export.FakeMetricExporter
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.propagation.TextMapGetter
import io.opentelemetry.kotlin.propagation.TextMapPropagator
import io.opentelemetry.kotlin.propagation.TextMapSetter
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.StatusData
import io.opentelemetry.kotlin.tracing.export.FakeSpanExporter
import io.opentelemetry.kotlin.tracing.export.SpanExporter
import io.opentelemetry.kotlin.tracing.export.batchSpanProcessor
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest
import io.opentelemetry.proto.common.v1.KeyValue
import io.opentelemetry.proto.logs.v1.LogRecord
import io.opentelemetry.proto.metrics.v1.Metric
import io.opentelemetry.proto.metrics.v1.NumberDataPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import me.qnox.opentelemetry.kotlin.sdk.Signal
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import io.opentelemetry.proto.common.v1.AnyValue as ExportedValue
import io.opentelemetry.proto.trace.v1.Span as ExportedSpan

/** Records through `createOpenTelemetry` and reads the export with the official message classes. */
@OptIn(ExperimentalApi::class)
internal class ExportedTest {
    private val requests = mutableMapOf<Signal, ByteArray>()
    private val errors = mutableListOf<String>()
    private val otel = sdk { }
    private val tracer = otel.tracerProvider.getTracer("library")
    private val logger = otel.loggerProvider.getLogger("library")
    private val meter = otel.meterProvider.getMeter("library")

    @AfterTest
    fun shutdown() {
        runBlocking { otel.shutdown() }
    }

    private fun sdk(configure: OpenTelemetryConfigDsl.() -> Unit): OpenTelemetrySdk =
        createOpenTelemetry {
            errorHandler { errors += it.message }
            propagator { TextMapPropagator.composite(TextMapPropagator.w3cTraceContext, TextMapPropagator.w3cBaggage) }
            tracerProvider { export { batchSpanProcessor(EncodedSpans(::keep), scheduleDelay = 1.hours) } }
            loggerProvider {
                loggerConfigurator { LoggerConfigImpl(minimumSeverity = SeverityNumber.INFO) }
                export { batchLogRecordProcessor(EncodedLogs(::keep), scheduleDelay = 1.hours) }
            }
            meterProvider { export(1.hours) { EncodedMetrics(::keep) } }
            configure()
        }

    private fun keep(batch: Batch): ExportResult {
        requests[batch.signal] = batch.bytes.copyOf(batch.length)
        return ExportResult.Sent
    }

    private fun exported(signal: Signal): ByteArray {
        requests.clear()
        runBlocking { otel.forceFlush() }
        return requests[signal] ?: ByteArray(0)
    }

    private fun spans(): Map<String, ExportedSpan> =
        ExportTraceServiceRequest
            .parseFrom(exported(Signal.Traces))
            .resourceSpansList
            .flatMap { it.scopeSpansList }
            .flatMap { it.spansList }
            .associateBy { it.name }

    private fun logs(): List<LogRecord> =
        ExportLogsServiceRequest
            .parseFrom(exported(Signal.Logs))
            .resourceLogsList
            .flatMap { it.scopeLogsList }
            .flatMap { it.logRecordsList }

    private fun metrics(): Map<String, Metric> =
        ExportMetricsServiceRequest
            .parseFrom(exported(Signal.Metrics))
            .resourceMetricsList
            .flatMap { it.scopeMetricsList }
            .flatMap { it.metricsList }
            .associateBy { it.name }

    private fun ExportedValue.content(): Any? =
        when {
            hasStringValue() -> stringValue
            hasIntValue() -> intValue
            hasDoubleValue() -> doubleValue
            hasBoolValue() -> boolValue
            hasBytesValue() -> bytesValue.toByteArray().toList()
            hasArrayValue() -> arrayValue.valuesList.map { it.content() }
            hasKvlistValue() -> kvlistValue.valuesList.toMap()
            else -> null
        }

    private fun List<KeyValue>.toMap(): Map<String, Any?> = associate { it.key to it.value.content() }

    private val structure =
        AnyValue.MapValue(
            mapOf(
                "list" to AnyValue.ListValue(listOf(AnyValue.LongValue(1), AnyValue.StringValue("é"), AnyValue.NullValue)),
                "bytes" to AnyValue.BytesValue(byteArrayOf(1, 2)),
                "flag" to AnyValue.BoolValue(true),
                "ratio" to AnyValue.DoubleValue(0.5),
            ),
        )
    private val structureContent =
        mapOf("list" to listOf(1L, "é", null), "bytes" to listOf<Byte>(1, 2), "flag" to true, "ratio" to 0.5)

    @Test
    fun `a span carries what the official setters give it`() {
        val linked = tracer.startSpan("linked")
        val span =
            tracer.startSpan("first name", spanKind = SpanKind.CLIENT, startTimestamp = 100) {
                setStringAttribute("initial", "a")
                addLink(linked.spanContext) { setLongAttribute("weight", 3) }
            }
        span.setName("second name")
        span.setLongAttribute("long", 1)
        span.setDoubleAttribute("double", 0.5)
        span.setBooleanAttribute("boolean", true)
        span.setLongListAttribute("longs", listOf(1, 2))
        span.setStringListAttribute("strings", listOf("a"))
        span.setDoubleListAttribute("doubles", listOf(0.5))
        span.setBooleanListAttribute("booleans", listOf(true, false))
        span.setByteArrayAttribute("bytes", byteArrayOf(3))
        span.setAnyValueAttribute("structure", structure)
        span.setAnyValueAttribute("long", AnyValue.LongValue(2))
        span.addEvent("event", timestamp = 120) { setStringAttribute("reason", "b") }
        span.addEvent("plain")
        span.addLink(SpanContext.invalid)
        span.setStatus(StatusData.Error("broken"))
        span.end(150)
        span.setStringAttribute("late", "ignored")
        span.end()

        val exported = spans().getValue("second name")
        assertEquals(ExportedSpan.SpanKind.SPAN_KIND_CLIENT, exported.kind)
        assertEquals(100L to 150L, exported.startTimeUnixNano to exported.endTimeUnixNano)
        assertEquals(
            mapOf(
                "initial" to "a",
                "long" to 2L,
                "double" to 0.5,
                "boolean" to true,
                "longs" to listOf(1L, 2L),
                "strings" to listOf("a"),
                "doubles" to listOf(0.5),
                "booleans" to listOf(true, false),
                "bytes" to listOf<Byte>(3),
                "structure" to structureContent,
            ),
            exported.attributesList.toMap(),
        )
        assertEquals(listOf("event", "plain"), exported.eventsList.map { it.name })
        assertEquals(120, exported.getEvents(0).timeUnixNano)
        assertEquals(mapOf<String, Any?>("reason" to "b"), exported.getEvents(0).attributesList.toMap())
        val link = exported.linksList.single()
        assertContentEquals(linked.spanContext.spanIdBytes, link.spanId.toByteArray())
        assertContentEquals(linked.spanContext.traceIdBytes, link.traceId.toByteArray())
        assertEquals(mapOf<String, Any?>("weight" to 3L), link.attributesList.toMap())
        // sampled, random, and known not to be remote
        assertEquals(0b1_0000_0011, link.flags)
        assertEquals(2 to "broken", exported.status.codeValue to exported.status.message)
        assertEquals(emptyList(), errors)
    }

    @Test
    fun `a span type is exported if it is valid`() {
        tracer.startSpan("a", spanType = "http.client_2").end()
        tracer.startSpan("b", spanType = "").end()
        tracer.startSpan("c", spanType = "2http").end()
        tracer.startSpan("d", spanType = "a b").end()
        assertEquals(mapOf("a" to "http.client_2", "b" to "", "c" to "", "d" to ""), spans().mapValues { it.value.type })
        assertTrue(errors.single().startsWith("Span type '2http' from tracer 'library' is invalid"), "$errors")
    }

    @Test
    fun `every span kind and status is exported`() {
        for (kind in SpanKind.entries) tracer.startSpan(kind.name, spanKind = kind).end()
        val ok = tracer.startSpan("ok")
        ok.setStatus(StatusData.Unset)
        ok.setStatus(StatusData.Ok)
        ok.end()
        val spans = spans()
        for (kind in SpanKind.entries) assertEquals("SPAN_KIND_${kind.name}", spans.getValue(kind.name).kind.name)
        assertEquals(1, spans.getValue("ok").status.codeValue)
    }

    @Test
    fun `a trace crosses processes with the official propagator`() {
        val header = "00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01"
        val incoming = mapOf("traceparent" to header, "tracestate" to "a=1,b=2")
        val context = otel.propagator.extract(Context.root(), incoming, HeaderGetter)
        val span = tracer.startSpan("server", context)
        assertEquals("0af7651916cd43dd8448eb211c80319c", span.spanContext.traceId)
        assertEquals("b7ad6b7169203331", span.parent.spanId)
        assertTrue(span.parent.isRemote && span.parent.isSampled && span.spanContext.isSampled)
        assertFalse(span.spanContext.isRemote)
        assertEquals(mapOf("a" to "1", "b" to "2"), span.spanContext.traceState.asMap())

        val outgoing = mutableMapOf<String, String>()
        otel.propagator.inject(Span.storeInContext(Context.root(), span), outgoing, HeaderSetter)
        assertEquals("00-0af7651916cd43dd8448eb211c80319c-${span.spanContext.spanId}-01", outgoing["traceparent"])
        assertEquals("a=1,b=2", outgoing["tracestate"])

        val child = tracer.startSpan("client", Span.storeInContext(context, span))
        assertFalse(child.parent.isRemote)
        child.end()
        span.end()
        val spans = spans()
        assertEquals("a=1,b=2", spans.getValue("client").traceState)
        assertEquals(spans.getValue("server").spanId, spans.getValue("client").parentSpanId)
    }

    @Test
    fun `an unsampled span has a context and records nothing`() {
        val tracer = sdk { tracerProvider { sampler { alwaysOff() } } }.tracerProvider.getTracer("library")
        val span = tracer.startSpan("a") { setStringAttribute("a", "b") }
        assertTrue(span.spanContext.isValid)
        assertFalse(span.isRecording() || span.spanContext.isSampled)
        span.setName("b")
        span.setStringAttribute("a", "b")
        span.setLongAttribute("a", 1)
        span.setDoubleAttribute("a", 1.0)
        span.setBooleanAttribute("a", true)
        span.setByteArrayAttribute("a", byteArrayOf())
        span.addEvent("c")
        span.addLink(span.spanContext)
        span.end()
        val child = tracer.startSpan("child", Span.storeInContext(Context.root(), span))
        assertFalse(child.isRecording() || child.parent.isSampled)
        assertEquals(span.spanContext.spanId, child.parent.spanId)
    }

    @Test
    fun `a span needs a name and keeps its parent without one`() {
        val parent = tracer.startSpan("parent")
        val span = tracer.startSpan(" ", Span.storeInContext(Context.root(), parent))
        assertFalse(span.isRecording())
        assertSame(parent.spanContext, span.spanContext)
        assertFalse(tracer.startSpan("").spanContext.isValid)
        assertEquals(List(2) { "Span name must be non-empty" }, errors)
    }

    @Test
    fun `an error in a block of the caller is reported and what it set stays`() {
        tracer
            .startSpan("a") {
                setStringAttribute("kept", "yes")
                error("broken")
            }.end()
        logger.emit("b") {
            setStringAttribute("kept", "yes")
            error("broken")
        }
        assertEquals(listOf("The block for a new span threw", "Logger.emit attributes failed"), errors)
        assertEquals(mapOf<String, Any?>("kept" to "yes"), spans().getValue("a").attributesList.toMap())
    }

    @Test
    fun `a failed block is recorded and a cancelled one is not a failure`() {
        runBlocking {
            assertFailsWith<IllegalStateException> { tracer.withSpan("failed") { error("broken") } }
            assertFailsWith<CancellationException> { tracer.withLeafSpan("cancelled") { throw CancellationException("stop") } }
            val foreign = NoopOpenTelemetry.tracerProvider.getTracer("noop")
            assertFailsWith<IllegalStateException> { foreign.withSpan("foreign") { error("broken") } }
        }
        val spans = spans()
        assertEquals(setOf("failed", "cancelled"), spans.keys)
        assertEquals(2 to "exception", spans.getValue("failed").let { it.status.codeValue to it.getEvents(0).name })
        assertEquals(0, spans.getValue("cancelled").status.codeValue)
    }

    @Test
    fun `a log record carries what the caller gives`() {
        val span = tracer.startSpan("a")
        val context = Span.storeInContext(Context.root(), span)
        logger.emit(
            "text",
            eventName = "event",
            timestamp = 5,
            observedTimestamp = 6,
            context = context,
            severityNumber = SeverityNumber.WARN2,
            severityText = "careful",
            exception = IllegalStateException("broken"),
        ) { setStringAttribute("key", "value") }
        logger.emit(AnyValue.ListValue(listOf(structure)))
        logger.emit(42)
        logger.emit()
        logger.emit("hidden", severityNumber = SeverityNumber.DEBUG)
        logger.emit("hidden", severityNumber = SeverityNumber.DEBUG) { error("must not run") }

        val logs = logs()
        val (full, structured, number) = logs
        val empty = logs.last()
        assertEquals(4, logs.size)
        assertEquals("text" to "event", full.body.content() to full.eventName)
        assertEquals(5L to 6L, full.timeUnixNano to full.observedTimeUnixNano)
        assertEquals(14 to "careful", full.severityNumberValue to full.severityText)
        assertContentEquals(span.spanContext.spanIdBytes, full.spanId.toByteArray())
        assertEquals(
            mapOf<String, Any?>("key" to "value", "exception.type" to "java.lang.IllegalStateException", "exception.message" to "broken"),
            full.attributesList.toMap() - "exception.stacktrace",
        )
        assertEquals(listOf(structureContent), structured.body.content())
        assertEquals(42L, number.body.content())
        assertFalse(empty.hasBody())
        assertEquals(0L to 0, empty.timeUnixNano to empty.severityNumberValue)
        assertTrue(empty.observedTimeUnixNano > 0 && empty.spanId.isEmpty)
        assertTrue(logger.enabled() && logger.enabled(severityNumber = SeverityNumber.INFO))
        assertFalse(logger.enabled(severityNumber = SeverityNumber.DEBUG))
        assertEquals(emptyList(), errors)
    }

    private fun Metric.points(): List<NumberDataPoint> = when {
        hasSum() -> sum.dataPointsList
        else -> gauge.dataPointsList
    }

    private fun Metric.longs(): Map<Map<String, Any?>, Long> =
        points().associate { it.attributesList.toMap() to it.asInt }

    private fun Metric.doubles(): Map<Map<String, Any?>, Double> =
        points().associate { it.attributesList.toMap() to it.asDouble }

    @Test
    fun `counters add up by attributes`() {
        val requests = meter.createLongCounter("requests", "{request}", "Handled requests")
        requests.add(1) { setStringAttribute("pool", "a") }
        requests.add(2) { setAnyValueAttribute("pool", AnyValue.StringValue("a")) }
        requests.bind { setStringAttribute("pool", "a") }.add(4)
        requests.add(8) { setLongListAttribute("ids", listOf(1, 2)) }
        requests.add(16) { setLongListAttribute("ids", listOf(1, 2)) }
        val seconds = meter.createDoubleCounter("seconds")
        seconds.add(0.5)
        seconds.bind { setBooleanAttribute("bound", true) }.add(1.5)

        val metrics = metrics()
        val exported = metrics.getValue("requests")
        assertTrue(exported.sum.isMonotonic)
        assertEquals("{request}" to "Handled requests", exported.unit to exported.description)
        assertEquals(
            mapOf(mapOf<String, Any?>("pool" to "a") to 7L, mapOf<String, Any?>("ids" to listOf(1L, 2L)) to 24L),
            exported.longs(),
        )
        assertEquals(
            mapOf(emptyMap<String, Any?>() to 0.5, mapOf<String, Any?>("bound" to true) to 1.5),
            metrics.getValue("seconds").doubles(),
        )
        assertEquals(
            listOf<String?>("requests", "{request}", "Handled requests"),
            requests.run {
                listOf(name, unit, description)
            }
        )
        assertTrue(requests.enabled())
    }

    @Test
    fun `the other synchronous instruments aggregate`() {
        val open = meter.createLongUpDownCounter("open")
        open.add(5)
        open.add(-2)
        meter.createDoubleUpDownCounter("load").add(-0.5) { setDoubleAttribute("weight", 0.5) }
        val temperature = meter.createLongGauge("temperature")
        temperature.record(5)
        temperature.record(3)
        meter.createDoubleGauge("ratio").record(0.25)
        meter.createLongHistogram("sizes", boundaries = doubleArrayOf(10.0)).record(20)
        meter.createDoubleHistogram("latency").record(0.5)

        val metrics = metrics()
        val none = emptyMap<String, Any?>()
        assertEquals(mapOf(none to 3L), metrics.getValue("open").longs())
        assertFalse(metrics.getValue("open").sum.isMonotonic)
        assertEquals(mapOf(mapOf<String, Any?>("weight" to 0.5) to -0.5), metrics.getValue("load").doubles())
        assertEquals(mapOf(none to 3L), metrics.getValue("temperature").longs())
        assertEquals(mapOf(none to 0.25), metrics.getValue("ratio").doubles())
        assertEquals(
            listOf(0L, 1L),
            metrics
                .getValue("sizes")
                .histogram
                .getDataPoints(0)
                .bucketCountsList,
        )
        assertEquals(
            1,
            metrics
                .getValue("latency")
                .histogram
                .getDataPoints(0)
                .count,
        )
    }

    @Test
    fun `every observable instrument takes its callback after the parentheses`() {
        meter.createObservableLongCounter("long_counter", unit = "By", description = "Sent") { it.record(1) }
        meter.createObservableLongUpDownCounter("long_up-down") { it.record(2) }
        meter.createObservableLongGauge("long_gauge") { it.record(3) }
        meter.createObservableDoubleCounter("double_counter") { it.record(1.5) }
        meter.createObservableDoubleUpDownCounter("double_up-down") { it.record(2.5) }
        meter.createObservableDoubleGauge("double_gauge") { it.record(3.5) }
        val metrics = metrics()
        val sent = metrics.getValue("long_counter")
        assertEquals("By" to "Sent", sent.unit to sent.description)
        assertEquals(true to 1L, sent.sum.isMonotonic to sent.sum.getDataPoints(0).asInt)
        val waiting = metrics.getValue("long_up-down").sum
        assertEquals(false to 2L, waiting.isMonotonic to waiting.getDataPoints(0).asInt)
        assertEquals(
            3,
            metrics
                .getValue("long_gauge")
                .gauge
                .getDataPoints(0)
                .asInt,
        )
        val seconds = metrics.getValue("double_counter").sum
        assertEquals(true to 1.5, seconds.isMonotonic to seconds.getDataPoints(0).asDouble)
        val load = metrics.getValue("double_up-down").sum
        assertEquals(false to 2.5, load.isMonotonic to load.getDataPoints(0).asDouble)
        assertEquals(
            3.5,
            metrics
                .getValue("double_gauge")
                .gauge
                .getDataPoints(0)
                .asDouble,
        )
    }

    @Test
    fun `observable instruments report at each collection`() {
        val queue =
            meter.createObservableLongUpDownCounter("queue") { it.record(3) { setStringAttribute("name", "a") } }
        val more = queue.registerCallback { it.record(4) { setStringAttribute("name", "b") } }
        queue.registerCallback { error("broken") }
        meter.createObservableDoubleGauge("ratio", unit = "1", description = "Share") { it.record(0.5) }
        meter.createObservableLongCounter("total", callbacks = arrayOf({ it.record(9) }))
        assertEquals(
            mapOf(mapOf<String, Any?>("name" to "a") to 3L, mapOf<String, Any?>("name" to "b") to 4L),
            metrics().getValue("queue").longs(),
        )
        assertEquals("Observable callback failed", errors.first())
        more.close()
        assertEquals(1, metrics().getValue("queue").longs().size)
        queue.measurement.record(1)
        queue.close()
        assertEquals(setOf("ratio", "total"), metrics().keys)
        assertTrue(metrics().getValue("total").sum.isMonotonic)
        val seconds = meter.createObservableDoubleCounter("seconds")
        seconds.registerCallback { it.record(1.5) }
        assertTrue(metrics().getValue("seconds").sum.isMonotonic)
        seconds.close()
        assertEquals(setOf("ratio", "total"), metrics().keys)
    }

    @Test
    fun `a batch callback runs once for all its instruments`() {
        var runs = 0
        val used = meter.createObservableLongGauge("used")
        val free = meter.createObservableDoubleUpDownCounter("free")
        val undeclared = meter.createObservableLongGauge("undeclared")
        val batch =
            meter.batchCallback(used.measurement, free.measurement) {
                runs++
                var pool = "a"
                used.measurement.record(10L + runs) { setStringAttribute("pool", pool) }
                pool = "b"
                used.measurement.record(20) { setAnyValueAttribute("pool", AnyValue.ListValue(listOf(AnyValue.StringValue(pool)))) }
                free.measurement.record(0.5) {
                    setLongAttribute("long", 1)
                    setDoubleAttribute("double", 0.5)
                    setBooleanAttribute("boolean", true)
                }
                free.measurement.record(1.5)
                used.measurement.record(30)
                undeclared.measurement.record(1)
            }
        for (run in 1L..2L) {
            val metrics = metrics()
            assertEquals(run, runs.toLong())
            assertEquals(
                mapOf(
                    mapOf<String, Any?>("pool" to "a") to 10L + run,
                    mapOf<String, Any?>("pool" to listOf("b")) to 20L,
                    emptyMap<String, Any?>() to 30L,
                ),
                metrics.getValue("used").longs(),
            )
            assertEquals(
                mapOf(mapOf<String, Any?>("long" to 1L, "double" to 0.5, "boolean" to true) to 0.5, emptyMap<String, Any?>() to 1.5),
                metrics.getValue("free").doubles(),
            )
            assertFalse("undeclared" in metrics)
        }
        batch.close()
        assertEquals(emptySet(), metrics().keys)
    }

    @Test
    fun `a scope is exported with its schema and attributes`() {
        fun library(version: String) = otel.tracerProvider.getTracer("scoped", version, "https://schema") {
            setLongAttribute("build", 7)
        }
        library("1").startSpan("a").end()
        library("1").startSpan("b").end()
        library("2").startSpan("c").end()
        val scopes = ExportTraceServiceRequest.parseFrom(exported(Signal.Traces)).getResourceSpans(0).run {
            listOf(getScopeSpans(0))
        }
        assertEquals(2, scopes.single().spansCount)
        assertEquals("https://schema", scopes.single().schemaUrl)
        assertEquals(
            mapOf<String, Any?>("build" to 7L),
            scopes
                .single()
                .scope.attributesList
                .toMap(),
        )
        otel.meterProvider
            .getMeter("scoped", schemaUrl = "https://schema")
            .createLongGauge("g")
            .record(1)
        val metrics = ExportMetricsServiceRequest.parseFrom(exported(Signal.Metrics))
        assertTrue(metrics.resourceMetricsList.flatMap { it.scopeMetricsList }.any { it.schemaUrl == "https://schema" })
    }

    @Test
    fun `a bound histogram records to the series of its attributes`() {
        val latency = meter.createDoubleHistogram("latency", boundaries = doubleArrayOf(1.0))
        latency.record(0.5) { setLongAttribute("n", 1) }
        latency.bind { setLongAttribute("n", 1) }.record(5.0)
        val sizes = meter.createLongHistogram("sizes")
        sizes.record(7) { setLongAttribute("n", 1) }
        sizes.bind { setLongAttribute("n", 1) }.record(8)

        val metrics = metrics()
        val point = metrics.getValue("latency").histogram.getDataPoints(0)
        assertEquals(mapOf<String, Any?>("n" to 1L), point.attributesList.toMap())
        assertEquals(listOf(1L, 1L), point.bucketCountsList)
        assertEquals(
            listOf(15.0),
            metrics
                .getValue("sizes")
                .histogram.dataPointsList
                .map { it.sum },
        )
    }

    @Test
    fun `the additions record nothing on another implementation`() {
        val foreign: Meter = NoopOpenTelemetry.meterProvider.getMeter("noop")
        val counter = foreign.createLongCounter("a")
        counter.add(1)
        counter.bind { }.add(1)
        foreign.createDoubleCounter("b").bind { }.add(0.5)
        foreign.createLongHistogram("c").record(1)
        foreign.createDoubleHistogram("d").bind { }.record(0.5)
        foreign.createLongHistogram("e").bind { }.record(1)
        assertFalse(counter.enabled())
        assertEquals(emptySet(), metrics().keys)
    }

    @Test
    fun `nothing is recorded after the shutdown`() {
        assertTrue(tracer.enabled())
        runBlocking { otel.shutdown() }
        assertFalse(tracer.enabled() || logger.enabled() || meter.createLongGauge("a").enabled())
        assertFalse(tracer.startSpan("a").isRecording())
        assertEquals(
            emptyList(),
            otel.configProvider.instrumentationConfig.propertyKeys
                .toList(),
        )
    }
}

/** The engine finds out by [Exporter] that these take its bytes. */
private class EncodedSpans(
    keep: (Batch) -> ExportResult,
    private val fake: FakeSpanExporter = FakeSpanExporter(),
) : SpanExporter by fake,
    Exporter by Exporter({ keep(it) })

private class EncodedLogs(
    keep: (Batch) -> ExportResult,
    private val fake: FakeLogRecordExporter = FakeLogRecordExporter(),
) : LogRecordExporter by fake,
    Exporter by Exporter({ keep(it) })

private class EncodedMetrics(
    keep: (Batch) -> ExportResult,
    private val fake: FakeMetricExporter = FakeMetricExporter(),
) : MetricExporter by fake,
    Exporter by Exporter({ keep(it) })

private object HeaderGetter : TextMapGetter<Map<String, String>> {
    override fun keys(carrier: Map<String, String>): Collection<String> = carrier.keys

    override fun get(
        carrier: Map<String, String>,
        key: String,
    ): String? = carrier[key]

    override fun getAll(
        carrier: Map<String, String>,
        key: String,
    ): List<String> = listOfNotNull(carrier[key])
}

private object HeaderSetter : TextMapSetter<MutableMap<String, String>> {
    override fun set(
        carrier: MutableMap<String, String>,
        key: String,
        value: String,
    ) {
        carrier[key] = value
    }
}
