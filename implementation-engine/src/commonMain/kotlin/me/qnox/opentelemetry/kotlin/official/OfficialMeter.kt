/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.metrics.DoubleGauge
import io.opentelemetry.kotlin.metrics.DoubleUpDownCounter
import io.opentelemetry.kotlin.metrics.LongGauge
import io.opentelemetry.kotlin.metrics.LongUpDownCounter
import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.ObservableDoubleCounter
import io.opentelemetry.kotlin.metrics.ObservableDoubleGauge
import io.opentelemetry.kotlin.metrics.ObservableDoubleMeasurement
import io.opentelemetry.kotlin.metrics.ObservableDoubleUpDownCounter
import io.opentelemetry.kotlin.metrics.ObservableLongCounter
import io.opentelemetry.kotlin.metrics.ObservableLongGauge
import io.opentelemetry.kotlin.metrics.ObservableLongMeasurement
import io.opentelemetry.kotlin.metrics.ObservableLongUpDownCounter
import io.opentelemetry.kotlin.metrics.ObservableMeasurement
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.MetricEngine

internal class OfficialMeter(
    private val engine: MetricEngine,
) : Meter,
    EngineMeter {
    override fun engineFor(instrument: String): MetricEngine = engine

    override fun createLongGauge(
        name: String,
        unit: String?,
        description: String?,
    ): LongGauge = OfficialLongGauge(engine, name, unit, description)

    override fun createDoubleGauge(
        name: String,
        unit: String?,
        description: String?,
    ): DoubleGauge = OfficialDoubleGauge(engine, name, unit, description)

    override fun createDoubleUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
    ): DoubleUpDownCounter = OfficialDoubleUpDownCounter(engine, name, unit, description)

    override fun createLongUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
    ): LongUpDownCounter = OfficialLongUpDownCounter(engine, name, unit, description)

    override fun createObservableDoubleCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableDoubleMeasurement) -> Unit,
    ): ObservableDoubleCounter = OfficialObservableDouble(engine, InstrumentKind.Counter, name, unit, description, callbacks)

    override fun createObservableLongCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableLongMeasurement) -> Unit,
    ): ObservableLongCounter = OfficialObservableLong(engine, InstrumentKind.Counter, name, unit, description, callbacks)

    override fun createObservableLongUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableLongMeasurement) -> Unit,
    ): ObservableLongUpDownCounter = OfficialObservableLong(engine, InstrumentKind.UpDownCounter, name, unit, description, callbacks)

    override fun createObservableDoubleUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableDoubleMeasurement) -> Unit,
    ): ObservableDoubleUpDownCounter = OfficialObservableDouble(engine, InstrumentKind.UpDownCounter, name, unit, description, callbacks)

    override fun createObservableLongGauge(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableLongMeasurement) -> Unit,
    ): ObservableLongGauge = OfficialObservableLong(engine, InstrumentKind.Gauge, name, unit, description, callbacks)

    override fun createObservableDoubleGauge(
        name: String,
        unit: String?,
        description: String?,
        vararg callbacks: (ObservableDoubleMeasurement) -> Unit,
    ): ObservableDoubleGauge = OfficialObservableDouble(engine, InstrumentKind.Gauge, name, unit, description, callbacks)

    override fun batchCallback(
        measurement: ObservableMeasurement,
        vararg additionalMeasurements: ObservableMeasurement,
        callback: () -> Unit,
    ): AutoCloseable = registerBatch(listOf(measurement, *additionalMeasurements).filterIsInstance<Measurement>(), callback)
}
