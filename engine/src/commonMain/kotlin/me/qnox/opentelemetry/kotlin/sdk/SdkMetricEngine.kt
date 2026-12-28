/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.DoubleObserver
import me.qnox.opentelemetry.kotlin.LongObserver
import me.qnox.opentelemetry.kotlin.Registration
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import kotlin.concurrent.Volatile

/** Aggregates the instruments of one scope. */
internal class SdkMetricEngine(
    scope: Scope,
    private val context: SdkContext,
    private val losses: Losses?,
) : MetricEngine() {
    private val encoder = MetricsEncoder(scope, context.resource, context.start)
    private val lock = SpinLock()

    /** Replaced, never changed, so that recording reads it without a lock. */
    @Volatile private var instruments = emptyArray<Instrument>()

    @Volatile private var observables = emptyList<Observable>()

    @Volatile private var collectActions = emptyList<(Long) -> Unit>()

    /** Appends an export request with the state at [now]. One thread at a time may call this. */
    fun collect(
        now: Long,
        writer: ProtobufWriter,
    ) {
        for (action in collectActions) action(now)
        encoder.encode(instruments, now, writer, observables)
    }

    override fun onCollect(action: (now: Long) -> Unit): Registration {
        lock.withLock { collectActions = collectActions + action }
        return Registration { lock.withLock { collectActions = collectActions - action } }
    }

    override fun instrument(
        kind: InstrumentKind,
        isDouble: Boolean,
        name: String,
        unit: String,
        description: String,
        boundaries: DoubleArray?,
    ): Int {
        val created = create(kind, isDouble, name, unit.ifEmpty { null }, description.ifEmpty { null }, boundaries)
        return lock.withLock {
            val known = instruments.indexOfFirst(created::sameAs)
            if (known >= 0) {
                known
            } else {
                instruments += created
                instruments.lastIndex
            }
        }
    }

    private fun create(
        kind: InstrumentKind,
        isDouble: Boolean,
        name: String,
        unit: String?,
        description: String?,
        boundaries: DoubleArray?,
    ): Instrument =
        when (kind) {
            InstrumentKind.Counter, InstrumentKind.UpDownCounter -> {
                val monotonic = kind == InstrumentKind.Counter
                if (isDouble) {
                    DoubleSum(
                        name,
                        unit,
                        description,
                        monotonic,
                        context.seriesPerInstrument,
                    )
                } else {
                    LongSum(name, unit, description, monotonic, context.seriesPerInstrument)
                }
            }

            InstrumentKind.Gauge ->
                if (isDouble) {
                    DoubleGauge(
                        name,
                        unit,
                        description,
                        context.seriesPerInstrument,
                    )
                } else {
                    LongGauge(name, unit, description, context.seriesPerInstrument)
                }

            InstrumentKind.Histogram ->
                Histogram(
                    name,
                    unit,
                    description,
                    boundaries ?: Histogram.DEFAULT_BOUNDS,
                    context.seriesPerInstrument,
                )
        }

    override fun observable(
        kind: InstrumentKind,
        name: String,
        unit: String,
        description: String,
        long: (LongObserver.() -> Unit)?,
        double: (DoubleObserver.() -> Unit)?,
    ): Registration {
        val added =
            Observable(kind, name, unit.ifEmpty { null }, description.ifEmpty { null }) { points ->
                long?.invoke(points)
                double?.invoke(points)
            }
        lock.withLock { observables = observables + added }
        return Registration { lock.withLock { observables = observables - added } }
    }

    override fun isEnabled(instrument: Int): Boolean = !context.isClosed

    override fun begin(instrument: Int): AttributeSink? = if (context.isClosed) null else beginBind(instrument)

    override fun beginBind(instrument: Int): AttributeSink = context.acquire(context.attributesPerMeasurement)

    override fun end(scope: AttributeScope) = context.release(scope, losses)

    override fun recordLong(
        instrument: Int,
        value: Long,
        attributes: AttributeScope?,
    ) {
        if (context.isClosed) return
        val target = instruments[instrument]
        if (attributes == null) {
            target.recordLong(threadState().slot, target.series.unattributed(), value)
        } else {
            attributes as AttributeBuffer
            target.recordLong(attributes.owner!!.slot, seriesOf(target, attributes), value)
        }
    }

    override fun recordDouble(
        instrument: Int,
        value: Double,
        attributes: AttributeScope?,
    ) {
        if (context.isClosed) return
        val target = instruments[instrument]
        if (attributes == null) {
            target.recordDouble(threadState().slot, target.series.unattributed(), value)
        } else {
            attributes as AttributeBuffer
            target.recordDouble(attributes.owner!!.slot, seriesOf(target, attributes), value)
        }
    }

    private fun seriesOf(
        instrument: Instrument,
        attributes: AttributeBuffer,
    ): Int {
        val series = instrument.series.indexOf(attributes)
        if (series == SeriesTable.OVERFLOW_INDEX) losses?.overflow()
        return series
    }

    /** The instrument in the high half and its series in the low one. */
    override fun bind(
        instrument: Int,
        attributes: AttributeScope,
    ): Long = (instrument.toLong() shl Int.SIZE_BITS) or seriesOf(instruments[instrument], attributes as AttributeBuffer).toLong()

    override fun recordBoundLong(
        series: Long,
        value: Long,
    ) {
        if (!context.isClosed) instruments[(series ushr Int.SIZE_BITS).toInt()].recordLong(threadState().slot, series.toInt(), value)
    }

    override fun recordBoundDouble(
        series: Long,
        value: Double,
    ) {
        if (!context.isClosed) instruments[(series ushr Int.SIZE_BITS).toInt()].recordDouble(threadState().slot, series.toInt(), value)
    }
}

/** Whether two instruments are the same one, created twice. The name ignores case, as the specification asks. */
private fun Instrument.sameAs(other: Instrument): Boolean =
    this::class == other::class &&
        name.equals(other.name, ignoreCase = true) &&
        unit == other.unit &&
        description == other.description &&
        monotonic == other.monotonic
