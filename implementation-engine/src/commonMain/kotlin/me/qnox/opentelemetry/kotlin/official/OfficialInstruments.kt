/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.metrics.DoubleGauge
import io.opentelemetry.kotlin.metrics.DoubleHistogram
import io.opentelemetry.kotlin.metrics.DoubleUpDownCounter
import io.opentelemetry.kotlin.metrics.LongGauge
import io.opentelemetry.kotlin.metrics.LongHistogram
import io.opentelemetry.kotlin.metrics.LongUpDownCounter
import io.opentelemetry.kotlin.metrics.SynchronousInstrument
import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.MetricEngine

/** What all instruments share. The engine knows the kind, so the classes below only give the call its official name. */
internal abstract class OfficialInstrument(
    protected val engine: MetricEngine,
    private val errors: SdkErrorHandler,
    kind: InstrumentKind,
    isDouble: Boolean,
    final override val name: String,
    final override val unit: String?,
    final override val description: String?,
    boundaries: DoubleArray? = null,
) : SynchronousInstrument {
    private val number = engine.instrument(kind, isDouble, name, unit.orEmpty(), description.orEmpty(), boundaries)

    override fun enabled(): Boolean = engine.isEnabled(number)

    protected fun write(
        value: Long,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = withAttributes(attributes) { engine.recordLong(number, value, it) }

    protected fun write(
        value: Double,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = withAttributes(attributes) { engine.recordDouble(number, value, it) }

    private inline fun withAttributes(
        noinline attributes: (AttributesMutator.() -> Unit)?,
        record: (AttributeScope?) -> Unit,
    ) {
        if (attributes == null) return record(null)
        val scope = engine.begin(number) ?: return
        try {
            scope.fill(attributes, errors)
            record(scope)
        } finally {
            engine.end(scope)
        }
    }

    protected fun series(attributes: AttributesMutator.() -> Unit): Long {
        val scope = engine.beginBind(number)
        try {
            scope.fill(attributes, errors)
            return engine.bind(number, scope)
        } finally {
            engine.end(scope)
        }
    }
}

internal class OfficialLongCounter(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
) : OfficialInstrument(engine, errors, InstrumentKind.Counter, false, name, unit, description),
    LongCounter {
    override fun add(
        value: Long,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)

    override fun bind(attributes: AttributesMutator.() -> Unit): BoundLongCounter = BoundLongCounter(engine, series(attributes))
}

internal class OfficialLongUpDownCounter(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
) : OfficialInstrument(engine, errors, InstrumentKind.UpDownCounter, false, name, unit, description),
    LongUpDownCounter {
    override fun add(
        value: Long,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)
}

internal class OfficialLongGauge(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
) : OfficialInstrument(engine, errors, InstrumentKind.Gauge, false, name, unit, description),
    LongGauge {
    override fun record(
        value: Long,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)
}

internal class OfficialLongHistogram(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
    boundaries: DoubleArray?,
) : OfficialInstrument(engine, errors, InstrumentKind.Histogram, false, name, unit, description, boundaries),
    LongHistogram {
    override fun record(
        value: Long,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)

    fun bind(attributes: AttributesMutator.() -> Unit): BoundLongHistogram = BoundLongHistogram(engine, series(attributes))
}

internal class OfficialDoubleCounter(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
) : OfficialInstrument(engine, errors, InstrumentKind.Counter, true, name, unit, description),
    DoubleCounter {
    override fun add(
        value: Double,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)

    override fun bind(attributes: AttributesMutator.() -> Unit): BoundDoubleCounter = BoundDoubleCounter(engine, series(attributes))
}

internal class OfficialDoubleUpDownCounter(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
) : OfficialInstrument(engine, errors, InstrumentKind.UpDownCounter, true, name, unit, description),
    DoubleUpDownCounter {
    override fun add(
        value: Double,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)
}

internal class OfficialDoubleGauge(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
) : OfficialInstrument(engine, errors, InstrumentKind.Gauge, true, name, unit, description),
    DoubleGauge {
    override fun record(
        value: Double,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)
}

internal class OfficialDoubleHistogram(
    engine: MetricEngine,
    errors: SdkErrorHandler,
    name: String,
    unit: String?,
    description: String?,
    boundaries: DoubleArray?,
) : OfficialInstrument(engine, errors, InstrumentKind.Histogram, true, name, unit, description, boundaries),
    DoubleHistogram {
    override fun record(
        value: Double,
        context: Context?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = write(value, attributes)

    fun bind(attributes: AttributesMutator.() -> Unit): BoundDoubleHistogram = BoundDoubleHistogram(engine, series(attributes))
}
