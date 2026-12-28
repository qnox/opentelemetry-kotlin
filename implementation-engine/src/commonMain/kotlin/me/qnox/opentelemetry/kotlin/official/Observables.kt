/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.ObservableDoubleCounter
import io.opentelemetry.kotlin.metrics.ObservableDoubleGauge
import io.opentelemetry.kotlin.metrics.ObservableDoubleMeasurement
import io.opentelemetry.kotlin.metrics.ObservableDoubleUpDownCounter
import io.opentelemetry.kotlin.metrics.ObservableLongCounter
import io.opentelemetry.kotlin.metrics.ObservableLongGauge
import io.opentelemetry.kotlin.metrics.ObservableLongMeasurement
import io.opentelemetry.kotlin.metrics.ObservableLongUpDownCounter

/** The member of the same name with a single [callback], which can stand after the parentheses. */
public fun Meter.createObservableLongCounter(
    name: String,
    unit: String? = null,
    description: String? = null,
    callback: (ObservableLongMeasurement) -> Unit,
): ObservableLongCounter = createObservableLongCounter(name, unit, description, callbacks = arrayOf(callback))

/** The member of the same name with a single [callback], which can stand after the parentheses. */
public fun Meter.createObservableLongUpDownCounter(
    name: String,
    unit: String? = null,
    description: String? = null,
    callback: (ObservableLongMeasurement) -> Unit,
): ObservableLongUpDownCounter = createObservableLongUpDownCounter(name, unit, description, callbacks = arrayOf(callback))

/** The member of the same name with a single [callback], which can stand after the parentheses. */
public fun Meter.createObservableLongGauge(
    name: String,
    unit: String? = null,
    description: String? = null,
    callback: (ObservableLongMeasurement) -> Unit,
): ObservableLongGauge = createObservableLongGauge(name, unit, description, callbacks = arrayOf(callback))

/** The member of the same name with a single [callback], which can stand after the parentheses. */
public fun Meter.createObservableDoubleCounter(
    name: String,
    unit: String? = null,
    description: String? = null,
    callback: (ObservableDoubleMeasurement) -> Unit,
): ObservableDoubleCounter = createObservableDoubleCounter(name, unit, description, callbacks = arrayOf(callback))

/** The member of the same name with a single [callback], which can stand after the parentheses. */
public fun Meter.createObservableDoubleUpDownCounter(
    name: String,
    unit: String? = null,
    description: String? = null,
    callback: (ObservableDoubleMeasurement) -> Unit,
): ObservableDoubleUpDownCounter = createObservableDoubleUpDownCounter(name, unit, description, callbacks = arrayOf(callback))

/** The member of the same name with a single [callback], which can stand after the parentheses. */
public fun Meter.createObservableDoubleGauge(
    name: String,
    unit: String? = null,
    description: String? = null,
    callback: (ObservableDoubleMeasurement) -> Unit,
): ObservableDoubleGauge = createObservableDoubleGauge(name, unit, description, callbacks = arrayOf(callback))
