/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official.benchmark

import io.opentelemetry.kotlin.metrics.Meter
import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop
import me.qnox.opentelemetry.kotlin.official.bind
import me.qnox.opentelemetry.kotlin.official.createDoubleHistogram
import me.qnox.opentelemetry.kotlin.official.createLongCounter

internal fun counterScenarios(meter: Meter): List<Scenario> {
    val upDown = meter.createLongUpDownCounter("open")
    val doubles = meter.createDoubleUpDownCounter("load")
    return listOf(
        Scenario("metric: long add, no attributes", loop { upDown.add(1) }),
        Scenario(
            "metric: long add, 2 string attributes",
            loop { i ->
                upDown.add(1) {
                    setStringAttribute("pool", pool(i))
                    setStringAttribute("backend", backend(i))
                }
            },
        ),
        Scenario(
            "metric: long add, string + long attribute",
            loop { i ->
                upDown.add(1) {
                    setStringAttribute("pool", pool(i))
                    setLongAttribute("status", 200L + (i and 3))
                }
            },
        ),
        Scenario(
            "metric: double add, 2 string attributes",
            loop { i ->
                doubles.add(0.5) {
                    setStringAttribute("pool", pool(i))
                    setStringAttribute("backend", backend(i))
                }
            },
        ),
    )
}

internal fun otherMetricScenarios(meter: Meter): List<Scenario> {
    val counter = meter.createLongCounter("requests")
    val bound = List(8) { i -> counter.bind { setStringAttribute("pool", pool(i)) } }
    val histogram = meter.createDoubleHistogram("latency")
    val boundHistogram = histogram.bind { setStringAttribute("pool", "bound") }
    return listOf(
        Scenario("metric: added counter, 1 attribute", loop { i -> counter.add(1) { setStringAttribute("pool", pool(i)) } }),
        Scenario("metric: added counter, bound", loop { i -> bound[i and 7].add(1) }),
        Scenario(
            "metric: added histogram, 1 attribute",
            loop { i -> histogram.record((i and 1023) * 0.5) { setStringAttribute("pool", pool(i)) } },
        ),
        Scenario("metric: added histogram, bound", loop { i -> boundHistogram.record((i and 1023) * 0.5) }),
    )
}

/** More blocks than kotlinc-native takes off the heap. */
internal fun manyBlocks(meter: Meter): Scenario {
    val counter = meter.createLongCounter("blocks.requests")
    val upDown = meter.createLongUpDownCounter("blocks.open")
    val doubles = meter.createDoubleUpDownCounter("blocks.load")
    val gauge = meter.createLongGauge("blocks.temperature")
    val histogram = meter.createDoubleHistogram("blocks.latency")
    return Scenario(
        "metric: 10 blocks",
        loop { i ->
            counter.add(1) { setStringAttribute("a", pool(i)) }
            counter.add(2) { setStringAttribute("b", pool(i)) }
            counter.add(3) { setLongAttribute("c", (i and 3).toLong()) }
            upDown.add(4) { setStringAttribute("d", backend(i)) }
            upDown.add(5) { setBooleanAttribute("e", i and 1 == 0) }
            doubles.add(0.5) { setStringAttribute("f", pool(i)) }
            doubles.add(1.5) { setStringAttribute("g", backend(i)) }
            gauge.record(6) { setStringAttribute("h", pool(i)) }
            histogram.record(0.5) { setStringAttribute("i", pool(i)) }
            histogram.record(2.5) { setStringAttribute("j", backend(i)) }
        },
    )
}
