/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official.benchmark

import io.opentelemetry.kotlin.OpenTelemetry
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.context.ContextKey
import io.opentelemetry.kotlin.context.installContextStorage
import io.opentelemetry.kotlin.logging.SeverityNumber
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.Tracer
import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop
import me.qnox.opentelemetry.kotlin.official.ThreadContextStorage
import me.qnox.opentelemetry.kotlin.official.asOpenTelemetry
import me.qnox.opentelemetry.kotlin.official.currentSpan
import me.qnox.opentelemetry.kotlin.official.withLeafSpan
import me.qnox.opentelemetry.kotlin.official.withSpan
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Sampler
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk

private val POOLS = Array(8) { "pool-$it" }
private val BACKENDS = Array(4) { "backend-$it" }

internal fun pool(i: Int): String = POOLS[i and 7]

internal fun backend(i: Int): String = BACKENDS[(i shr 3) and 3]

/** Every call goes through the interfaces of the official API. */
fun createScenarios(): List<Scenario> {
    installContextStorage(ThreadContextStorage)
    val sdk = TelemetrySdk { export { ExportResult.Sent } }
    val otel = sdk.asOpenTelemetry()
    val dropping = TelemetrySdk { sampler = Sampler.AlwaysOff }.asOpenTelemetry().tracerProvider.getTracer("benchmark")
    val meter = otel.meterProvider.getMeter("benchmark")
    val tracer = otel.tracerProvider.getTracer("benchmark")
    return counterScenarios(meter) + otherMetricScenarios(meter) + manyBlocks(meter) + logScenarios(sdk, otel) +
        spanScenarios(sdk, tracer) + Scenario("span: not sampled", loop { dropping.startSpan("GET /items").end() }) +
        contextScenarios(sdk, tracer) + coroutineScenarios(sdk, tracer)
}

private fun logScenarios(
    sdk: TelemetrySdk,
    otel: OpenTelemetry,
): List<Scenario> {
    val logger = otel.loggerProvider.getLogger("benchmark")
    return listOf(
        sdk.exported("log: string body") { logger.emit("request handled", severityNumber = SeverityNumber.INFO) },
        sdk.exported("log: string body, 2 attributes") { i ->
            logger.emit("request handled", severityNumber = SeverityNumber.INFO) {
                setStringAttribute("pool", pool(i))
                setLongAttribute("status", i.toLong())
            }
        },
        sdk.exported("log: long body") { i -> logger.emit(i + 1_000L, severityNumber = SeverityNumber.INFO) },
    )
}

private fun spanScenarios(
    sdk: TelemetrySdk,
    tracer: Tracer,
): List<Scenario> {
    val parent = Span.storeInContext(Context.current(), tracer.startSpan("open"))
    return listOf(
        sdk.exported("span: start + end") { tracer.startSpan("GET /items").end() },
        sdk.exported("span: start + end, child") { tracer.startSpan("GET /items", parent).end() },
        sdk.exported("span: start + 1 attribute + end") { i ->
            val span = tracer.startSpan("GET /items")
            span.setStringAttribute("pool", pool(i))
            span.end()
        },
        sdk.exported("span: start with 1 attribute in its block + end") { i ->
            tracer.startSpan("GET /items") { setStringAttribute("pool", pool(i)) }.end()
        },
        sdk.exported("span: start + 5 attributes + end") { i -> tracer.startSpan("GET /items").setFive(i) },
        sdk.exported("span: start + event with 1 attribute + end") { i ->
            val span = tracer.startSpan("GET /items")
            span.addEvent("retry") { setStringAttribute("pool", pool(i)) }
            span.end()
        },
    )
}

private fun Span.setFive(i: Int) {
    setStringAttribute("pool", pool(i))
    setStringAttribute("backend", backend(i))
    setLongAttribute("status", 200L + (i and 3))
    setBooleanAttribute("cached", i and 1 == 0)
    setDoubleAttribute("load", i * 0.5)
    end()
}

private fun contextScenarios(
    sdk: TelemetrySdk,
    tracer: Tracer,
): List<Scenario> {
    val key = ContextKey.create<String>("benchmark")
    val span = tracer.startSpan("open")
    val ours = Span.storeInContext(Context.current(), span)
    val official = Span.storeInContext(Context.root(), span)
    val seen = arrayOfNulls<Any>(1)
    return listOf(
        Scenario("context: read the current one", loop { seen[0] = Context.current() }),
        Scenario("context: read the current span", loop { seen[0] = Span.current() }),
        Scenario("context: set, from the current context", loop { seen[0] = Context.current().set(key, "value") }),
        Scenario("context: set, from the official root", loop { seen[0] = Context.root().set(key, "value") }),
        Scenario("context: attach + detach, from the current context", loop { ours.attach().detach() }),
        Scenario("context: attach + detach, from the official root", loop { official.attach().detach() }),
        sdk.exported("context: parent made current + child") {
            val parent = tracer.startSpan("GET /items")
            val scope = Span.storeInContext(Context.current(), parent).attach()
            tracer.startSpan("query").end()
            scope.detach()
            parent.end()
        },
    )
}

private fun coroutineScenarios(
    sdk: TelemetrySdk,
    tracer: Tracer,
): List<Scenario> =
    listOf(
        sdk.exported("coroutine: suspends once, no span") { runSuspending { suspendOnce() } },
        sdk.exported("coroutine: suspends once, has a frame and a captured value, no span") {
            runSuspending {
                suspendOnce()
                check(tracer !== sdk)
            }
        },
        sdk.exported("coroutine: read the current span") { runSuspending { check(!currentSpan().isRecording()) } },
        sdk.exported("coroutine: withLeafSpan, suspends once") { runSuspending { tracer.withLeafSpan("query") { suspendOnce() } } },
        sdk.exported("coroutine: withSpan, does not suspend") { runSuspending { tracer.withSpan("GET /items") { } } },
        sdk.exported("coroutine: withSpan, suspends once") { runSuspending { tracer.withSpan("GET /items") { suspendOnce() } } },
        sdk.exported("coroutine: withSpan in a context with 2 elements, suspends once") {
            runInContext { tracer.withSpan("GET /items") { suspendOnce() } }
        },
        sdk.exported("coroutine: withSpan around withLeafSpan, suspends once") {
            runSuspending { tracer.withSpan("GET /items") { tracer.withLeafSpan("query") { suspendOnce() } } }
        },
    )
