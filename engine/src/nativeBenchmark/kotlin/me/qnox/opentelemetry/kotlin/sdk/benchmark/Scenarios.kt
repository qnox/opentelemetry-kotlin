/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk.benchmark

import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop
import me.qnox.opentelemetry.kotlin.sdk.AttributeBuffer
import me.qnox.opentelemetry.kotlin.sdk.ProtobufWriter
import me.qnox.opentelemetry.kotlin.sdk.SdkTelemetry
import me.qnox.opentelemetry.kotlin.sdk.encodeResource
import me.qnox.opentelemetry.kotlin.sdk.monotonicNanos
import me.qnox.opentelemetry.kotlin.sdk.systemEpochNanos
import me.qnox.opentelemetry.kotlin.sdk.threadState

internal val POOLS = Array(8) { "pool-$it" }
private val BACKENDS = Array(4) { "backend-$it" }

internal fun pool(i: Int): String = POOLS[i and 7]

internal fun backend(i: Int): String = BACKENDS[(i shr 3) and 3]

internal fun createScenarios(): List<Scenario> =
    metricScenarios() + collectionScenarios() + logScenarios() + spanScenarios() + exportScenarios() + recordScenarios() + clockScenarios()

internal fun resource(): ByteArray = encodeResource(AttributeBuffer().apply { set("service.name", "benchmark") })

private fun collectionScenarios(): List<Scenario> {
    val telemetry = SdkTelemetry()
    val meter = telemetry.meter("benchmark")
    val counter = meter.longCounter("requests")
    val histogram = meter.doubleHistogram("latency")
    repeat(32) { i ->
        counter.add(1) {
            set("pool", pool(i))
            set("backend", backend(i))
        }
        histogram.record(i * 10.0) {
            set("pool", pool(i))
            set("backend", backend(i))
        }
    }
    val writer = ProtobufWriter()
    return listOf(
        Scenario(
            "collect: encode 32 counter and 32 histogram series",
            { count ->
                repeat(count / 1000 + 1) {
                    writer.clear()
                    telemetry.collectMetrics(writer)
                }
            },
            opsPerCount = 1.0 / 1000,
            threadSafe = false,
        ),
    )
}

private fun logScenarios(): List<Scenario> {
    val telemetry = SdkTelemetry()
    val log = telemetry.logger("benchmark")
    val writer = ProtobufWriter()

    fun collectSometimes(i: Int) {
        if (i and 511 == 511) {
            writer.clear()
            telemetry.logs.fill(writer)
        }
    }
    return listOf(
        Scenario(
            "log: disabled severity, 2 attributes",
            loop { i ->
                log.debug("ignored") {
                    set("pool", pool(i))
                    set("backend", backend(i))
                }
            },
        ),
        Scenario(
            "log: no attributes, exported in batches of 512",
            loop { i ->
                log.info("request handled")
                collectSometimes(i)
            },
            threadSafe = false,
        ),
        Scenario(
            "log: 2 attributes, exported in batches of 512",
            loop { i ->
                log.info("request handled") {
                    set("pool", pool(i))
                    set("status", i)
                }
                collectSometimes(i)
            },
            threadSafe = false,
        ),
    )
}

private fun clockScenarios(): List<Scenario> =
    listOf(
        Scenario("clock: epoch", loop { use(systemEpochNanos()) }),
        Scenario("clock: monotonic", loop { use(monotonicNanos()) }),
        Scenario("thread state", loop { use(threadState().slot.toLong()) }),
    )

/** Keeps the compiler from dropping the computation of [value], without a write that threads would share. */
private fun use(value: Long) {
    if (value == Long.MIN_VALUE) error("unexpected value")
}
