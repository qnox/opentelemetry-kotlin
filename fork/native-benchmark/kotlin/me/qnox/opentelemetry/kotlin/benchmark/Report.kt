/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.benchmark

import kotlin.math.roundToLong
import kotlin.system.exitProcess

/** `timings.kexe [filter] [threads]`, for example `"span:" 1,4`. */
internal fun printTimings(
    args: Array<String>,
    scenarios: List<Scenario>,
) {
    val threads = args.getOrElse(1) { "1,2,4" }.split(",").map(String::toInt)
    println((listOf("operation") + threads.map { "ns/op, $it thr" }).joinToString(" | "))
    select(args, scenarios).forEach { scenario ->
        val times = threads.map { timing(scenario, it) }
        println((listOf(scenario.name) + times).joinToString(" | "))
    }
}

private fun timing(
    scenario: Scenario,
    threads: Int,
): String {
    if (threads > 1 && !scenario.threadSafe) {
        return "-"
    }
    return format(measureNanosPerOp(scenario, threads))
}

/**
 * `allocations.kexe [filter]`. Preload the malloc counter to count native allocations too. Exits with 1 when an
 * operation allocates more objects than [allowed], which is none for a name that is not in it. What an export costs is
 * spread over the records of its batch, and may add [exportShare] to an operation.
 */
internal fun printAllocations(
    args: Array<String>,
    scenarios: List<Scenario>,
    allowed: Map<String, Int>,
    exportShare: Double = 0.05,
) {
    val unknown = allowed.keys - scenarios.map { it.name }.toSet()
    check(unknown.isEmpty()) { "no such scenarios: $unknown" }
    println("operation | objects/op | allowed | B/op | mallocs/op")
    val selected = select(args, scenarios)
    val exceeded =
        selected.filter { scenario ->
            val result = measureAllocations(scenario)
            val limit = (allowed[scenario.name] ?: 0).toDouble()
            val numbers = listOf(result.objects, limit, result.bytes).map(::format)
            println((listOf(scenario.name) + numbers + (result.mallocs?.let(::format) ?: "-")).joinToString(" | "))
            result.objects > limit + exportShare
        }
    exceeded.forEach { println("More objects than allowed: ${it.name}") }
    if (exceeded.isNotEmpty() || selected.isEmpty()) {
        exitProcess(1)
    }
}

private fun select(
    args: Array<String>,
    scenarios: List<Scenario>,
): List<Scenario> = scenarios.filter { args.getOrElse(0) { "" } in it.name }

private fun format(value: Double): String =
    when {
        value >= 100 -> value.roundToLong().toString()
        else -> ((value * 10).roundToLong() / 10.0).toString()
    }
