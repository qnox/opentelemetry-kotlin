/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk.benchmark

import me.qnox.opentelemetry.kotlin.Span
import me.qnox.opentelemetry.kotlin.Tracer
import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop
import me.qnox.opentelemetry.kotlin.sdk.ProtobufWriter
import me.qnox.opentelemetry.kotlin.sdk.Sampler
import me.qnox.opentelemetry.kotlin.sdk.SdkTelemetry
import me.qnox.opentelemetry.kotlin.sdk.TelemetryConfig
import me.qnox.opentelemetry.kotlin.sdk.Transport
import me.qnox.opentelemetry.kotlin.sdk.otlpHttp
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.coroutines.resume

internal fun spanScenarios(): List<Scenario> {
    val telemetry = SdkTelemetry()
    val tracer = telemetry.tracer("benchmark")
    val unsampled = SdkTelemetry(TelemetryConfig().apply { sampler = Sampler.AlwaysOff }).tracer("benchmark")
    return listOf(
        Scenario("span: not sampled", loop { unsampled.withSpan("GET /items", null) { } }),
        telemetry.exported("start and end") { tracer.withSpan("GET /items", null) { } },
        telemetry.exported("1 attribute") { i -> tracer.withSpan("GET /items", null) { it.set("pool", pool(i)) } },
        telemetry.exported("5 attributes") { i -> tracer.withSpan("GET /items", null) { it.setFive(i) } },
        telemetry.exported("event with 1 attribute") { i ->
            tracer.withSpan("GET /items", null) { span -> span.event("retry") { set("attempt", i) } }
        },
        telemetry.exported("parent and child, 1 attribute each") { i -> tracer.parentAndChild(i) },
        telemetry.exported("coroutine that suspends once, no span") { runSuspending { suspendOnce() } },
        telemetry.exported("same coroutine, parent and suspended child") { runSuspending { tracer.suspendedChild() } },
    )
}

/** Everything but the network: record, collect, and hand the request to a transport that accepts it. */
internal fun exportScenarios(): List<Scenario> {
    val transport = Transport { it.status = 200 }
    val telemetry = SdkTelemetry(TelemetryConfig().apply { export(otlpHttp("http://localhost", transport)) })
    val tracer = telemetry.tracer("benchmark")
    val requests = telemetry.meter("benchmark").longCounter("requests")
    val cycle = suspend { telemetry.flush() }
    return listOf(
        Scenario(
            "export: full cycle of 512 spans and a counter, per span",
            loop { i ->
                requests.add(1)
                tracer.withSpan("GET /items", null) { }
                if (i and 511 == 511) runSuspending(cycle)
            },
            threadSafe = false,
        ),
        Scenario(
            "export: one request with metrics",
            loop {
                requests.add(1)
                runSuspending(cycle)
            },
            threadSafe = false,
        ),
    )
}

private fun Span.setFive(i: Int) {
    set("pool", pool(i))
    set("backend", backend(i))
    set("status", 200)
    set("load", 0.5)
    set("cached", true)
}

private fun Tracer.parentAndChild(i: Int) {
    withSpan("GET /items", null) { parent ->
        parent.set("pool", pool(i))
        withSpan("query", parent) { it.set("backend", backend(i)) }
    }
}

private inline fun SdkTelemetry.exported(
    name: String,
    crossinline action: (Int) -> Unit,
): Scenario {
    val writer = ProtobufWriter()
    return Scenario(
        "span: $name, exported in batches of 512",
        loop { i ->
            action(i)
            if (i and 511 == 511) {
                writer.clear()
                spans.fill(writer)
            }
        },
        threadSafe = false,
    )
}

private suspend fun Tracer.suspendedChild() {
    withSpan("GET /items", null) { parent -> query(parent) }
}

private suspend fun Tracer.query(parent: Span) {
    withSpan("query", parent) { suspendOnce() }
}

private var suspended: Continuation<Unit>? = null

private suspend fun suspendOnce() =
    suspendCoroutineUninterceptedOrReturn {
        suspended = it
        COROUTINE_SUSPENDED
    }

private object Completion : Continuation<Any> {
    override val context = EmptyCoroutineContext

    override fun resumeWith(result: Result<Any>) {
        result.getOrThrow()
    }
}

/** An action that returns false has failed. */
private fun runSuspending(action: suspend () -> Any) {
    check(action.startCoroutineUninterceptedOrReturn(Completion) != false)
    val waiting = suspended
    suspended = null
    waiting?.resume(Unit)
}
