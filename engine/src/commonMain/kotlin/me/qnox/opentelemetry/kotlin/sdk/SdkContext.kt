/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.Meter
import kotlin.concurrent.Volatile

/** What the engines of one [TelemetrySdk] share. */
internal class SdkContext(
    config: TelemetryConfig,
) {
    val resource = encodeResource(config.resource, config.resourceSchemaUrl)
    val clock = config.clock
    val start = clock.epochNanos()
    val sampler = config.sampler
    val minimumSeverity = config.minimumSeverity
    val seriesPerInstrument = config.limits.seriesPerInstrument
    val attributesPerMeasurement = config.limits.attributesPerMeasurement
    val attributesPerSpan = config.limits.attributesPerSpan
    val attributesPerEvent = config.limits.attributesPerEvent
    val attributesPerLink = config.limits.attributesPerLink
    val eventsPerSpan = config.limits.eventsPerSpan
    val linksPerSpan = config.limits.linksPerSpan
    val attributesPerLogRecord = config.limits.attributesPerLogRecord

    @Volatile var onPressure: () -> Unit = {}
    val spanBudget = ByteBudget(config.limits.bufferedBytesPerSignal) { onPressure() }
    val logBudget = ByteBudget(config.limits.bufferedBytesPerSignal) { onPressure() }
    val attributeValueLength = config.limits.attributeValueLength
    val stackTraceLength = config.limits.stackTraceLength
    private val nestedRecordings = config.limits.nestedRecordings

    /** After this, nothing is recorded any more. */
    @Volatile var isClosed = false

    /** Records what the SDK loses. It has no counter for its own losses, which would record forever. */
    val ownEngine = SdkMetricEngine(Scope("otel.sdk"), this, losses = null)
    val losses: Losses = config.lossesTo?.losses ?: Losses(Meter(ownEngine))

    /** An empty scratch buffer that takes at most [limit] attributes, until [release]. */
    fun acquire(limit: Int): AttributeBuffer {
        val state = threadState()
        val attributes = state.acquireAttributes()
        attributes.limit(if (state.attributeDepth > nestedRecordings) 0 else limit, attributeValueLength)
        return attributes
    }

    fun release(
        scope: AttributeScope,
        losses: Losses? = this.losses,
    ) {
        val attributes = scope as AttributeBuffer
        val dropped = attributes.dropped
        attributes.owner!!.releaseAttributes()
        if (dropped > 0) losses?.attributes(dropped)
    }

    /** [value], cut to the configured length. It does not cut a surrogate pair in half. */
    fun cut(value: String): String = value.cutTo(attributeValueLength)
}

/** Counts what the SDK had to drop, as metrics of the scope `otel.sdk`. */
internal class Losses(
    meter: Meter,
) {
    private val spans = meter.longCounter("otel.sdk.span.dropped", "{span}")
    private val logs = meter.longCounter("otel.sdk.log.dropped", "{log_record}")
    private val attributes = meter.longCounter("otel.sdk.attribute.dropped", "{attribute}")
    private val overflow = meter.longCounter("otel.sdk.metric.overflow", "{measurement}")
    private val exports = meter.longCounter("otel.sdk.export.failed", "{batch}")

    fun span() = spans.add(1) { set("reason", BUFFER_FULL) }

    fun log() = logs.add(1) { set("reason", BUFFER_FULL) }

    fun attributes(count: Int) = attributes.add(count.toLong())

    fun overflow() = overflow.add(1)

    /** One exporter did not take a batch, for good. */
    fun batch(
        batch: Batch,
        reason: String,
    ) {
        exports.add(1) {
            set("signal", batch.signal.name.lowercase())
            set("reason", reason)
        }
        when (batch.signal) {
            Signal.Traces -> spans.add(batch.items.toLong()) { set("reason", reason) }
            Signal.Logs -> logs.add(batch.items.toLong()) { set("reason", reason) }
            Signal.Metrics -> Unit
        }
    }

    companion object {
        const val REJECTED = "rejected"
        const val UNREACHABLE = "retries_exhausted"
        const val BUFFER_FULL = "buffer_full"
    }
}
