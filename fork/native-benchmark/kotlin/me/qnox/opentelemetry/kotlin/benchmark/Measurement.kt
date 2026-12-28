/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalForeignApi::class, NativeRuntimeApi::class, ObsoleteWorkersApi::class, ExperimentalStdlibApi::class)

package me.qnox.opentelemetry.kotlin.benchmark

import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import platform.posix.CLOCK_MONOTONIC
import platform.posix.clock_gettime
import platform.posix.dlsym
import platform.posix.timespec
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.TransferMode
import kotlin.native.concurrent.Worker
import kotlin.native.runtime.GC
import kotlin.native.runtime.NativeRuntimeApi

/** One operation under test. [run] executes it `count * opsPerCount` times on the calling thread. */
internal class Scenario(
    val name: String,
    val run: (count: Int) -> Unit,
    val opsPerCount: Double = 1.0,
    val threadSafe: Boolean = true,
)

/** Runs [action] with 0, 1, 2 and so on. */
internal inline fun loop(crossinline action: (Int) -> Unit): (Int) -> Unit = { count -> repeat(count) { action(it) } }

/** Allocation cost of one operation. [mallocs] is null unless the malloc counter is preloaded. */
internal class Allocations(
    val objects: Double,
    val bytes: Double,
    val mallocs: Double?,
)

private const val ALLOCATION_OPS = 50_000

/**
 * Counts Kotlin objects exactly. The executable must use the manual GC scheduler, so that no
 * collection runs during [Scenario.run]: the objects the next
 * collection sweeps, plus the ones it newly keeps, are the ones that the scenario allocated.
 */
internal fun measureAllocations(scenario: Scenario): Allocations {
    // buffers must reach their steady size first
    scenario.run(ALLOCATION_OPS)
    val empty = countAllocations { }
    val counted = countAllocations { scenario.run(ALLOCATION_OPS) }
    val ops = ALLOCATION_OPS * scenario.opsPerCount
    return Allocations(
        objects = (counted.objects - empty.objects) / ops,
        bytes = (counted.bytes - empty.bytes) / ops,
        mallocs = counted.mallocs?.let { (it - (empty.mallocs ?: 0.0)) / ops },
    )
}

private fun countAllocations(action: () -> Unit): Allocations {
    // finalizers of earlier garbage can keep objects alive for another cycle
    repeat(3) { GC.collect() }
    val before = checkNotNull(GC.lastGCInfo)
    val mallocsBefore = mallocCount()
    action()
    val mallocs = mallocsBefore?.let { checkNotNull(mallocCount()) - it }
    GC.collect()
    val after = checkNotNull(GC.lastGCInfo)
    check(after.epoch == before.epoch + 1) { "a collection ran during the measurement: link with gcSchedulerType=manual" }
    val kept = { info: kotlin.native.runtime.GCInfo -> info.sweepStatistics.values.sumOf { it.keptCount } }
    val swept = after.sweepStatistics.values.sumOf { it.sweptCount }
    val bytes =
        after.memoryUsageBefore.values.sumOf { it.totalObjectsSizeBytes } -
            before.memoryUsageAfter.values.sumOf { it.totalObjectsSizeBytes }
    return Allocations((swept + kept(after) - kept(before)).toDouble(), bytes.toDouble(), mallocs?.toDouble())
}

/** Wall time per operation and thread, with the garbage collector in its default configuration. */
internal fun measureNanosPerOp(
    scenario: Scenario,
    threads: Int,
    millis: Long = 200,
): Double {
    var count = 1_000
    while (true) {
        val nanos = runOnThreads(threads) { scenario.run(count) }
        if (nanos >= millis * 1_000_000 || count >= 500_000_000) {
            return nanos.toDouble() / (count * scenario.opsPerCount)
        }
        count = (count * (millis * 1_200_000.0 / nanos).coerceIn(1.5, 20.0)).toInt()
    }
}

private fun runOnThreads(
    threads: Int,
    action: () -> Unit,
): Long {
    if (threads == 1) {
        val start = monotonicNanos()
        action()
        return monotonicNanos() - start
    }
    val workers = List(threads) { Worker.start() }
    val start = monotonicNanos()
    workers.map { it.execute(TransferMode.SAFE, { action }) { job -> job() } }.forEach { it.result }
    val elapsed = monotonicNanos() - start
    workers.forEach { it.requestTermination().result }
    return elapsed
}

private fun monotonicNanos(): Long =
    memScoped {
        val now = alloc<timespec>()
        clock_gettime(CLOCK_MONOTONIC, now.ptr)
        now.tv_sec * 1_000_000_000L + now.tv_nsec
    }

private val mallocCounter: CPointer<CFunction<() -> Long>>? = dlsym(null, "otel_malloc_count")?.reinterpret()

private fun mallocCount(): Long? = mallocCounter?.invoke()
