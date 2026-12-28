/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.DoubleObserver
import me.qnox.opentelemetry.kotlin.LongObserver
import me.qnox.opentelemetry.kotlin.Registration

public enum class InstrumentKind { Counter, UpDownCounter, Histogram, Gauge }

/** What a [me.qnox.opentelemetry.kotlin.Meter] records into. Instruments and series are numbers, so that recording creates no object. */
@TelemetryEngineApi
public abstract class MetricEngine {
    /** Creates an instrument, or finds the same one, and returns its number. */
    public abstract fun instrument(
        kind: InstrumentKind,
        isDouble: Boolean,
        name: String,
        unit: String,
        description: String,
        boundaries: DoubleArray?,
    ): Int

    /** Exactly one of [long] and [double] is set. */
    public abstract fun observable(
        kind: InstrumentKind,
        name: String,
        unit: String,
        description: String,
        long: (LongObserver.() -> Unit)?,
        double: (DoubleObserver.() -> Unit)?,
    ): Registration

    /**
     * Calls [action] at the start of each collection, before the observables of this engine report. It gets the time of
     * the collection in nanoseconds since 1970.
     */
    public abstract fun onCollect(action: (now: Long) -> Unit): Registration

    public abstract fun isEnabled(instrument: Int): Boolean

    /** An empty scope that the caller gives back with [end], or null when the instrument is disabled. Scopes nest. */
    public abstract fun begin(instrument: Int): AttributeSink?

    /** Like [begin], also for a disabled instrument. */
    public abstract fun beginBind(instrument: Int): AttributeSink

    public abstract fun end(scope: AttributeScope)

    public abstract fun recordLong(
        instrument: Int,
        value: Long,
        attributes: AttributeScope?,
    )

    public abstract fun recordDouble(
        instrument: Int,
        value: Double,
        attributes: AttributeScope?,
    )

    /** Finds the series of [attributes]. */
    public abstract fun bind(
        instrument: Int,
        attributes: AttributeScope,
    ): Long

    public abstract fun recordBoundLong(
        series: Long,
        value: Long,
    )

    public abstract fun recordBoundDouble(
        series: Long,
        value: Double,
    )
}

@PublishedApi
internal inline fun MetricEngine.withAttributes(
    instrument: Int,
    attributes: AttributeScope.() -> Unit,
    record: (AttributeScope) -> Unit,
) {
    val scope = begin(instrument) ?: return
    try {
        scope.attributes()
        record(scope)
    } finally {
        end(scope)
    }
}

@PublishedApi
internal inline fun MetricEngine.bindAttributes(
    instrument: Int,
    attributes: AttributeScope.() -> Unit,
): Long {
    val scope = beginBind(instrument)
    try {
        scope.attributes()
        return bind(instrument, scope)
    } finally {
        end(scope)
    }
}
