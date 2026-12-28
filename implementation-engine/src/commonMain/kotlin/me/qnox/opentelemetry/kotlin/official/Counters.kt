/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.metrics.DoubleHistogram
import io.opentelemetry.kotlin.metrics.LongHistogram
import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.SynchronousInstrument
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.NoopTelemetryEngines
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription

// Instruments of the OpenTelemetry specification that the official Kotlin API does not have yet, as extensions of its
// `Meter`. They record nothing when the meter belongs to another implementation, such as the no-op.

/** Counts what never decreases. */
public interface LongCounter : SynchronousInstrument {
    /** [value] must not be negative. */
    public fun add(
        value: Long,
        context: Context? = null,
        attributes: (AttributesMutator.() -> Unit)? = null,
    )

    /** The same counter with [attributes] looked up once, for code that adds to them often. */
    public fun bind(attributes: AttributesMutator.() -> Unit): BoundLongCounter
}

/** Counts what never decreases. */
public interface DoubleCounter : SynchronousInstrument {
    /** [value] must not be negative. */
    public fun add(
        value: Double,
        context: Context? = null,
        attributes: (AttributesMutator.() -> Unit)? = null,
    )

    /** The same counter with [attributes] looked up once, for code that adds to them often. */
    public fun bind(attributes: AttributesMutator.() -> Unit): BoundDoubleCounter
}

public class BoundLongCounter internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun add(value: Long): Unit = engine.recordBoundLong(series, value)
}

public class BoundDoubleCounter internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun add(value: Double): Unit = engine.recordBoundDouble(series, value)
}

public class BoundLongHistogram internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun record(value: Long): Unit = engine.recordBoundLong(series, value)
}

public class BoundDoubleHistogram internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun record(value: Double): Unit = engine.recordBoundDouble(series, value)
}

/** The same histogram with [attributes] looked up once, for code that records to them often. */
public fun LongHistogram.bind(attributes: AttributesMutator.() -> Unit): BoundLongHistogram =
    (this as? OfficialLongHistogram)?.bind(attributes) ?: BoundLongHistogram(noopEngine(), 0)

/** The same histogram with [attributes] looked up once, for code that records to them often. */
public fun DoubleHistogram.bind(attributes: AttributesMutator.() -> Unit): BoundDoubleHistogram =
    (this as? OfficialDoubleHistogram)?.bind(attributes) ?: BoundDoubleHistogram(noopEngine(), 0)

public fun Meter.createLongCounter(
    name: String,
    unit: String? = null,
    description: String? = null,
): LongCounter = OfficialLongCounter(engineFor(name), errors, name, unit, description)

public fun Meter.createDoubleCounter(
    name: String,
    unit: String? = null,
    description: String? = null,
): DoubleCounter = OfficialDoubleCounter(engineFor(name), errors, name, unit, description)

/** [boundaries] are the upper bounds of the buckets, in ascending order. Null takes those of the specification. */
public fun Meter.createLongHistogram(
    name: String,
    unit: String? = null,
    description: String? = null,
    boundaries: DoubleArray? = null,
): LongHistogram = OfficialLongHistogram(engineFor(name), errors, name, unit, description, boundaries)

/** [boundaries] are the upper bounds of the buckets, in ascending order. Null takes those of the specification. */
public fun Meter.createDoubleHistogram(
    name: String,
    unit: String? = null,
    description: String? = null,
    boundaries: DoubleArray? = null,
): DoubleHistogram = OfficialDoubleHistogram(engineFor(name), errors, name, unit, description, boundaries)

private fun Meter.engineFor(instrument: String): MetricEngine = (this as? EngineMeter)?.engineFor(instrument) ?: noopEngine()

private val Meter.errors: SdkErrorHandler get() = (this as? EngineMeter)?.errors ?: ProcessErrors

private fun noopEngine(): MetricEngine = NoopTelemetryEngines.metrics(ScopeDescription("noop"))
