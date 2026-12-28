/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk.benchmark

import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop
import me.qnox.opentelemetry.kotlin.sdk.ByteBudget
import me.qnox.opentelemetry.kotlin.sdk.LogFields
import me.qnox.opentelemetry.kotlin.sdk.ProtobufWriter
import me.qnox.opentelemetry.kotlin.sdk.RecordQueue
import me.qnox.opentelemetry.kotlin.sdk.Scope
import me.qnox.opentelemetry.kotlin.sdk.SpanFields
import me.qnox.opentelemetry.kotlin.sdk.ThreadState
import me.qnox.opentelemetry.kotlin.sdk.attributes
import me.qnox.opentelemetry.kotlin.sdk.monotonicNanos
import me.qnox.opentelemetry.kotlin.sdk.request
import me.qnox.opentelemetry.kotlin.sdk.systemEpochNanos
import me.qnox.opentelemetry.kotlin.sdk.threadState

private const val BUFFERED_BYTES = 256 shl 10

internal fun recordScenarios(): List<Scenario> {
    // Small budgets, so that the buffers have grown to their full size before anything is measured.
    val spans = RecordQueue(ByteBudget(BUFFERED_BYTES))
    val logs = RecordQueue(ByteBudget(BUFFERED_BYTES))
    val resource = resource()
    val scope = Scope("benchmark")
    val records = ProtobufWriter()
    val request = ProtobufWriter()
    return listOf(
        Scenario(
            "span: encode with 1 attribute, 2 clock reads",
            loop { i ->
                val state = threadState()
                val start = monotonicNanos()
                spans.discardWhenFull(state) {
                    SpanFields.identity(it, 1, i.toLong(), i + 1L, 0)
                    SpanFields.description(it, "GET /items", 1, start, monotonicNanos())
                    state.encodePool(it, SpanFields.ATTRIBUTES, i)
                }
            },
        ),
        Scenario(
            "log: encode with 1 attribute, 1 clock read",
            loop { i ->
                val state = threadState()
                logs.discardWhenFull(state) {
                    LogFields.description(it, systemEpochNanos(), systemEpochNanos(), 9, "request handled")
                    state.encodePool(it, LogFields.ATTRIBUTES, i)
                }
            },
        ),
        Scenario(
            "span: encode and export in batches of 512",
            loop { i ->
                val state = threadState()
                spans.discardWhenFull(state) {
                    SpanFields.identity(it, 1, i.toLong(), i + 1L, 0)
                    SpanFields.description(it, "GET /items", 1, 1, 2)
                    state.encodePool(it, SpanFields.ATTRIBUTES, i)
                }
                if (i and 511 == 511) {
                    records.clear()
                    spans.drainTo(records)
                    request.clear()
                    request.request(resource, scope, records)
                }
            },
            threadSafe = false,
        ),
    )
}

private fun ThreadState.encodePool(
    writer: ProtobufWriter,
    field: Int,
    i: Int,
) {
    val attributes = acquireAttributes()
    attributes.set("pool", POOLS[i and 7])
    writer.attributes(field, attributes)
    releaseAttributes()
}

/** Stands in for the export: an own full buffer is emptied, so that recording never stops. */
private inline fun RecordQueue.discardWhenFull(
    state: ThreadState,
    encode: (ProtobufWriter) -> Unit,
) {
    if (!append(state.slot, encode)) {
        val stripe = stripes[state.slot]
        stripe.lock.withLock { stripe.writer.clear() }
    }
}
