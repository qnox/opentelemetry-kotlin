/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.MetricEngine

/** Creates the instruments of one library. Creating the same instrument twice gives two handles to one. */
public class Meter(
    private val engine: MetricEngine,
) {
    public fun longCounter(
        name: String,
        unit: String = "",
        description: String = "",
    ): LongCounter = LongCounter(engine, engine.instrument(InstrumentKind.Counter, false, name, unit, description, null))

    public fun doubleCounter(
        name: String,
        unit: String = "",
        description: String = "",
    ): DoubleCounter = DoubleCounter(engine, engine.instrument(InstrumentKind.Counter, true, name, unit, description, null))

    public fun longUpDownCounter(
        name: String,
        unit: String = "",
        description: String = "",
    ): LongUpDownCounter = LongUpDownCounter(engine, engine.instrument(InstrumentKind.UpDownCounter, false, name, unit, description, null))

    public fun doubleUpDownCounter(
        name: String,
        unit: String = "",
        description: String = "",
    ): DoubleUpDownCounter =
        DoubleUpDownCounter(engine, engine.instrument(InstrumentKind.UpDownCounter, true, name, unit, description, null))

    /** [boundaries] is advice, as in the specification: the SDK can override it. */
    public fun longHistogram(
        name: String,
        unit: String = "",
        description: String = "",
        boundaries: DoubleArray? = null,
    ): LongHistogram = LongHistogram(engine, engine.instrument(InstrumentKind.Histogram, false, name, unit, description, boundaries))

    public fun doubleHistogram(
        name: String,
        unit: String = "",
        description: String = "",
        boundaries: DoubleArray? = null,
    ): DoubleHistogram = DoubleHistogram(engine, engine.instrument(InstrumentKind.Histogram, true, name, unit, description, boundaries))

    public fun longGauge(
        name: String,
        unit: String = "",
        description: String = "",
    ): LongGauge = LongGauge(engine, engine.instrument(InstrumentKind.Gauge, false, name, unit, description, null))

    public fun doubleGauge(
        name: String,
        unit: String = "",
        description: String = "",
    ): DoubleGauge = DoubleGauge(engine, engine.instrument(InstrumentKind.Gauge, true, name, unit, description, null))

    /** Observable instruments: `observe` runs once per collection, on the collecting thread. */
    public fun observableLongGauge(
        name: String,
        unit: String = "",
        description: String = "",
        observe: LongObserver.() -> Unit,
    ): Registration = engine.observable(InstrumentKind.Gauge, name, unit, description, observe, null)

    public fun observableDoubleGauge(
        name: String,
        unit: String = "",
        description: String = "",
        observe: DoubleObserver.() -> Unit,
    ): Registration = engine.observable(InstrumentKind.Gauge, name, unit, description, null, observe)

    public fun observableLongCounter(
        name: String,
        unit: String = "",
        description: String = "",
        observe: LongObserver.() -> Unit,
    ): Registration = engine.observable(InstrumentKind.Counter, name, unit, description, observe, null)

    public fun observableLongUpDownCounter(
        name: String,
        unit: String = "",
        description: String = "",
        observe: LongObserver.() -> Unit,
    ): Registration = engine.observable(InstrumentKind.UpDownCounter, name, unit, description, observe, null)
}

/** Receives the values of an observable instrument that counts in whole numbers. */
public interface LongObserver {
    public fun observe(value: Long)

    public fun observe(
        value: Long,
        attributes: AttributeScope.() -> Unit,
    )
}

/** Receives the values of an observable instrument that measures fractions. */
public interface DoubleObserver {
    public fun observe(value: Double)

    public fun observe(
        value: Double,
        attributes: AttributeScope.() -> Unit,
    )
}

/** An observable instrument that is being collected, until [close]. */
public fun interface Registration {
    public fun close()
}
