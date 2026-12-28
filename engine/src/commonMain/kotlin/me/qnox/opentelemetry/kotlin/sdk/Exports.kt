/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/** Decides when each signal is exported, and lets one export run at a time. */
internal class Exports(
    config: TelemetryConfig,
    context: SdkContext,
    telemetry: SdkTelemetry,
) {
    private val ticks = config.ticks
    private val lock = SuspendLock()
    private val signals: List<SignalExports>

    /** What was lost before the last flush. */
    private var knownLost = 0L

    init {
        val now = ticks.epochNanos()
        val exporters = config.exporters.toList()
        val batchBytes = config.limits.batchBytes
        val delay = config.batchDelay.inWholeNanoseconds

        fun destination(exporter: Exporter) = Destination(exporter, exporter.maxConcurrentBatches, context.losses, config.backoff, ticks)

        fun destinations() = exporters.map(::destination)

        fun metrics(
            destinations: List<Destination>,
            interval: Duration,
        ) = MetricExports(destinations, interval.inWholeNanoseconds, now) { telemetry.collectMetrics(it) }
        signals =
            listOf(
                RecordExports(Signal.Traces, destinations(), delay, now, telemetry.spans, context.spanBudget, batchBytes),
                RecordExports(Signal.Logs, destinations(), delay, now, telemetry.logs, context.logBudget, batchBytes),
                metrics(destinations(), config.metricInterval),
            ) + config.metricReaders.map { metrics(listOf(destination(it.exporter)), it.interval) }
    }

    fun nextIn(): Duration {
        val now = ticks.epochNanos()
        return signals.minOf { it.dueIn(now) }.coerceAtLeast(0).nanoseconds
    }

    suspend fun export() {
        if (lock.tryLock()) run(isFlush = false) { }
    }

    /** Returns whether the exporters took everything since the last flush. */
    suspend fun flush(): Boolean {
        lock.lock()
        return run(isFlush = true) { isEverythingSent() }
    }

    private fun isEverythingSent(): Boolean {
        var lost = 0L
        var hasUnsent = false
        for (i in signals.indices) {
            lost += signals[i].lost
            hasUnsent = hasUnsent || signals[i].hasUnsent
        }
        return (lost == knownLost && !hasUnsent).also { knownLost = lost }
    }

    private suspend inline fun <R> run(
        isFlush: Boolean,
        result: () -> R,
    ): R {
        try {
            for (i in signals.indices) {
                val now = ticks.epochNanos()
                if (isFlush || signals[i].dueIn(now) <= 0) signals[i].export(now, isFlush)
            }
            return result()
        } finally {
            lock.unlock()
        }
    }
}
