/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.metrics

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.OpenTelemetrySdk
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.clock.FakeClock
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.error.FakeSdkErrorHandler
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.metrics.data.AggregationTemporality
import io.opentelemetry.kotlin.metrics.data.DoublePoint
import io.opentelemetry.kotlin.metrics.data.HistogramData
import io.opentelemetry.kotlin.metrics.data.LongPoint
import io.opentelemetry.kotlin.metrics.data.MetricData
import io.opentelemetry.kotlin.metrics.data.SumData
import io.opentelemetry.kotlin.metrics.export.FakeMetricExporter
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.metrics.instrument.InstrumentKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import me.qnox.opentelemetry.kotlin.official.createDoubleHistogram
import me.qnox.opentelemetry.kotlin.official.createLongCounter
import me.qnox.opentelemetry.kotlin.official.createObservableLongGauge
import me.qnox.opentelemetry.kotlin.official.export
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** Metrics from `createOpenTelemetry` to an exporter that a program wrote itself. */
@OptIn(ExperimentalApi::class)
internal class MetricExportTest {

    private val errors = FakeSdkErrorHandler()
    private val exporter = FakeMetricExporter()

    /** The SDK exports on a dispatcher of its own, so its timeouts must not run on the virtual time of [runTest]. */
    private fun test(body: suspend () -> Unit) = runTest { withContext(Dispatchers.Default) { body() } }

    private fun sdk(exporter: MetricExporter = this.exporter, interval: Duration = 1.hours) = createOpenTelemetry {
        errorHandler(errors)
        clock(FakeClock(time = 5))
        resource("https://example.com/schema") { setStringAttribute("service.name", "checkout") }
        meterProvider { export(interval) { exporter } }
    }

    private suspend fun OpenTelemetrySdk.exported(): Map<String, MetricData> {
        assertEquals(OperationResultCode.Success, forceFlush())
        return exporter.exportCalls.last().associateBy { it.name }
    }

    @Test
    fun `sums reach an exporter with all attributes`() = test {
        val sdk = sdk()
        val meter = sdk.meterProvider.getMeter("library", "1.0", "https://example.com/library") {
            setBooleanAttribute("scope", true)
        }
        val attributes: AttributesMutator.() -> Unit = {
            setStringAttribute("string", "é")
            setLongAttribute("long", -1)
            setDoubleAttribute("double", 0.5)
            setBooleanAttribute("boolean", true)
            setLongListAttribute("longs", listOf(1, 2))
            setStringListAttribute("strings", listOf("a"))
            setByteArrayAttribute("bytes", byteArrayOf(3))
        }
        val requests = meter.createLongCounter("requests", "{request}", "All requests")
        requests.add(2, attributes = attributes)
        requests.add(3, attributes = attributes)
        meter.createDoubleUpDownCounter("load").add(-1.5)

        val metrics = sdk.exported()
        val metric = metrics.getValue("requests")
        assertEquals("{request}", metric.unit)
        assertEquals("All requests", metric.description)
        assertEquals("checkout", metric.resource.attributes["service.name"])
        assertEquals("https://example.com/schema", metric.resource.schemaUrl)
        val scope = metric.instrumentationScopeInfo
        assertEquals(listOf<Any?>("library", "1.0", "https://example.com/library"), listOf(scope.name, scope.version, scope.schemaUrl))
        assertEquals(mapOf<String, Any>("scope" to true), scope.attributes)
        val sum = assertIs<SumData.LongSumData>(metric.data)
        assertTrue(sum.isMonotonic)
        assertEquals(AggregationTemporality.CUMULATIVE, sum.aggregationTemporality)
        val point = sum.points.single()
        assertEquals(5, point.value)
        assertEquals(5, point.epochNanos)
        assertContentEquals(byteArrayOf(3), assertIs<AnyValue.BytesValue>(point.attributes["bytes"]).value)
        assertEquals(
            mapOf(
                "string" to "é",
                "long" to -1L,
                "double" to 0.5,
                "boolean" to true,
                "longs" to listOf(1L, 2L),
                "strings" to listOf("a"),
            ),
            point.attributes - "bytes",
        )

        val load = assertIs<SumData.DoubleSumData>(metrics.getValue("load").data)
        assertFalse(load.isMonotonic)
        assertEquals(-1.5, load.points.single().value)
        sdk.shutdown()
    }

    @Test
    fun `histograms reach an exporter`() = test {
        val sdk = sdk()
        val latency = sdk.meterProvider.getMeter("library").createDoubleHistogram("latency", boundaries = doubleArrayOf(1.0, 10.0))
        listOf(0.5, 5.0, 7.0, 50.0).forEach { latency.record(it) }

        val point = assertIs<HistogramData>(sdk.exported().getValue("latency").data).points.single()
        assertEquals(4, point.count)
        assertEquals(62.5, point.sum)
        assertEquals(0.5, point.min)
        assertEquals(50.0, point.max)
        assertEquals(listOf(1.0, 10.0), point.boundaries)
        assertEquals(listOf(1L, 2L, 1L), point.counts)
        sdk.shutdown()
    }

    @Test
    fun `observable instruments report once for each export`() = test {
        val sdk = sdk()
        val meter = sdk.meterProvider.getMeter("library")
        var calls = 0
        meter.createObservableLongGauge("queue") {
            calls++
            it.record(calls.toLong()) { setStringAttribute("name", "mail") }
        }
        val jobs = meter.createObservableLongCounter("jobs")
        val capacity = meter.createObservableDoubleGauge("capacity")
        var batchCalls = 0
        val batch = meter.batchCallback(jobs.measurement, capacity.measurement) {
            batchCalls++
            jobs.measurement.record(10)
            capacity.measurement.record(0.5)
        }

        val first = sdk.exported()
        assertEquals(1, calls)
        assertEquals(1, batchCalls)
        val queue = assertIs<LongPoint>(first.getValue("queue").data.points.single())
        assertEquals(1, queue.value)
        assertEquals(mapOf<String, Any>("name" to "mail"), queue.attributes)
        assertEquals(10, assertIs<LongPoint>(first.getValue("jobs").data.points.single()).value)
        assertEquals(0.5, assertIs<DoublePoint>(first.getValue("capacity").data.points.single()).value)

        jobs.close()
        assertEquals(setOf("queue", "capacity"), sdk.exported().keys)
        batch.close()
        assertEquals(setOf("queue"), sdk.exported().keys)
        sdk.shutdown()
        assertEquals(emptyList(), errors.errors.filterNot { it is SdkError.ApiMisuse && it.api == "Resource.merge" })
    }

    @Test
    fun `a failing callback is reported and the others still run`() = test {
        val sdk = sdk()
        val meter = sdk.meterProvider.getMeter("library")
        meter.createObservableLongGauge("broken") { error("boom") }
        meter.createObservableLongGauge("healthy") { it.record(1) }
        assertEquals(setOf("healthy"), sdk.exported().keys)
        assertEquals("boom", errors.userCodeErrors.first().cause.message)
        sdk.shutdown()
    }

    @Test
    fun `errors in attribute blocks go to the configured handler`() = test {
        val sdk = sdk()
        val meter = sdk.meterProvider.getMeter("library")
        meter.createLongUpDownCounter("queue").add(1) { error("queue") }
        meter.createLongCounter("requests").add(1) { error("requests") }
        meter.createDoubleHistogram("duration").record(1.0) { error("duration") }
        assertEquals(listOf("queue", "requests", "duration"), errors.userCodeErrors.map { it.cause.message })
        assertEquals(setOf("queue", "requests", "duration"), sdk.exported().keys)
        sdk.shutdown()
    }

    @Test
    fun `metrics are exported at the interval`() = test {
        val exported = CompletableDeferred<List<MetricData>>()
        val sdk = sdk(
            FakeMetricExporter(exportReturnValue = {
                exported.complete(it)
                OperationResultCode.Success
            }),
            interval = 10.milliseconds,
        )
        sdk.meterProvider.getMeter("library").createLongGauge("gauge").record(1)
        assertEquals("gauge", exported.await().single { it.name == "gauge" }.name)
        sdk.shutdown()
    }

    @Test
    fun `shutdown sends the last metrics and closes the exporter`() = test {
        val sdk = sdk()
        val gauge = sdk.meterProvider.getMeter("library").createLongGauge("gauge")
        gauge.record(1)
        assertEquals(OperationResultCode.Success, sdk.shutdown())
        assertEquals("gauge", exporter.exportCalls.single().single().name)
        assertEquals(1, exporter.shutdownCalls)
        assertFalse(gauge.enabled())
    }

    @Test
    fun `a failed export is reported by a flush and counted`() = test {
        val results = ArrayDeque(listOf(OperationResultCode.Failure))
        val failing =
            FakeMetricExporter(exportReturnValue = { results.removeFirstOrNull() ?: OperationResultCode.Success })
        val sdk = sdk(failing)
        sdk.meterProvider.getMeter("library").createLongGauge("gauge").record(1)
        assertEquals(OperationResultCode.Failure, sdk.forceFlush())
        assertEquals(OperationResultCode.Success, sdk.forceFlush())
        val lost = failing.exportCalls.last().single { it.name == "otel.sdk.export.failed" }.data.points.single()
        assertEquals(mapOf<String, Any>("signal" to "metrics", "reason" to "rejected"), lost.attributes)
        sdk.shutdown()
    }

    @Test
    fun `an exporter that asks for delta values is told that it gets cumulative ones`() = test {
        val delta = object : MetricExporter by exporter {
            override fun aggregationTemporality(instrumentKind: InstrumentKind) = AggregationTemporality.DELTA
        }
        val sdk = sdk(delta)
        assertTrue("delta" in errors.apiMisuses.single { it.api == "MetricExporter" }.message)
        sdk.shutdown()
    }

    @Test
    fun `an added instrument with an invalid name records nothing`() = test {
        val sdk = sdk()
        val counter = sdk.meterProvider.getMeter("library").createLongCounter("1 invalid")
        counter.add(1)
        assertFalse(counter.enabled())
        assertEquals(1, errors.apiMisuses.count { it.api == "Instrument.name" })
        sdk.shutdown()
    }
}
