/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk.benchmark

import me.qnox.opentelemetry.kotlin.Meter
import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop
import me.qnox.opentelemetry.kotlin.sdk.SdkTelemetry

internal fun metricScenarios(): List<Scenario> {
    val meter = SdkTelemetry().meter("benchmark")
    return counterScenarios(meter) + histogramScenarios(meter)
}

private fun counterScenarios(meter: Meter): List<Scenario> {
    val counter = meter.longCounter("requests")
    val inner = meter.longCounter("lookups")
    val doubles = meter.doubleUpDownCounter("load")
    val bound =
        List(32) { i ->
            counter.bind {
                set("pool", pool(i))
                set("backend", backend(i))
            }
        }
    return listOf(
        Scenario("metric: long add, no attributes", loop { counter.add(1) }),
        Scenario("metric: long add, bound", loop { i -> bound[i and 31].add(1) }),
        Scenario(
            "metric: long add, 2 string attributes",
            loop { i ->
                counter.add(1) {
                    set("pool", pool(i))
                    set("backend", backend(i))
                }
            },
        ),
        Scenario(
            "metric: long add, string + long attribute",
            loop { i ->
                counter.add(1) {
                    set("pool", pool(i))
                    set("status", 200 + (i and 3))
                }
            },
        ),
        Scenario(
            "metric: long add that records another in its attributes",
            loop { i ->
                counter.add(1) {
                    set("pool", pool(i))
                    inner.add(1) { set("backend", backend(i)) }
                    set("backend", backend(i))
                }
            },
        ),
        Scenario(
            "metric: double add, 2 string attributes",
            loop { i ->
                doubles.add(0.5) {
                    set("pool", pool(i))
                    set("backend", backend(i))
                }
            },
        ),
    )
}

private fun histogramScenarios(meter: Meter): List<Scenario> {
    val histogram = meter.doubleHistogram("latency")
    val bound =
        List(32) { i ->
            histogram.bind {
                set("pool", pool(i))
                set("backend", backend(i))
            }
        }
    return listOf(
        Scenario(
            "metric: histogram record, 2 string attributes",
            loop { i ->
                histogram.record((i and 1023) * 0.5) {
                    set("pool", pool(i))
                    set("backend", backend(i))
                }
            },
        ),
        Scenario("metric: histogram record, bound", loop { i -> bound[i and 31].record((i and 1023) * 0.5) }),
    )
}
