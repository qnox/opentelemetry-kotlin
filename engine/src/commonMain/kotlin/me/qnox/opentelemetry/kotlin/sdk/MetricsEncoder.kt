/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.spi.InstrumentKind

/**
 * Encodes instruments straight from their cells. It allocates only when it meets a new series or a
 * larger batch than before. One thread at a time may use it.
 */
internal class MetricsEncoder(
    private val scope: Scope,
    private val resource: ByteArray,
    /** When recording started, in nanoseconds since 1970. */
    private val start: Long,
) {
    private val scratch = ProtobufWriter()
    private val snapshots = HashMap<Histogram, HistogramSnapshot>()

    /** Appends an export request with the state of [instruments] at [now], or nothing when none has recorded. */
    fun encode(
        instruments: Array<Instrument>,
        now: Long,
        writer: ProtobufWriter,
        observables: List<Observable> = emptyList(),
    ) {
        val before = writer.size
        var hasMetrics = false
        writer.message(RequestFields.RESOURCE_GROUP) {
            writer.raw(resource)
            writer.message(RequestFields.SCOPE_GROUP) {
                writer.scope(scope)
                val start = writer.size
                for (i in instruments.indices) metric(instruments[i], now, writer)
                for (i in observables.indices) metric(observables[i], now, writer)
                hasMetrics = writer.size > start
                scope.schemaUrl?.let { writer.string(RequestFields.SCHEMA_URL, it) }
            }
        }
        if (!hasMetrics) writer.truncate(before)
    }

    /** An observer that throws loses its values of this collection, and the other instruments are not affected. */
    private fun metric(
        observable: Observable,
        now: Long,
        writer: ProtobufWriter,
    ) {
        val before = writer.size
        val points = ObservedPoints(writer, start, now)
        val observed =
            runCatching {
                writer.message(RequestFields.RECORD) {
                    describe(observable.name, observable.description, observable.unit, writer)
                    writer.message(if (observable.kind == InstrumentKind.Gauge) GAUGE else SUM) {
                        observable.observe(points)
                        if (observable.kind != InstrumentKind.Gauge) {
                            writer.varint(TEMPORALITY, CUMULATIVE)
                            writer.bool(MONOTONIC, observable.kind == InstrumentKind.Counter)
                        }
                    }
                }
            }
        if (observed.isFailure || points.count == 0) writer.truncate(before)
    }

    private fun describe(
        name: String,
        description: String?,
        unit: String?,
        writer: ProtobufWriter,
    ) {
        writer.string(1, name)
        description?.let { writer.string(2, it) }
        unit?.let { writer.string(3, it) }
    }

    private fun metric(
        instrument: Instrument,
        now: Long,
        writer: ProtobufWriter,
    ) {
        val before = writer.size
        var points = 0
        writer.message(RequestFields.RECORD) {
            describe(instrument.name, instrument.description, instrument.unit, writer)
            points = data(instrument, now, writer)
        }
        // An instrument that never recorded is not reported.
        if (points == 0) writer.truncate(before)
    }

    private fun data(
        instrument: Instrument,
        now: Long,
        writer: ProtobufWriter,
    ): Int =
        when (instrument) {
            is LongSum -> sum(instrument, instrument.monotonic, now, writer) {
                writer.fixed64(PointFields.AS_LONG, instrument.value(it))
            }
            is DoubleSum ->
                sum(
                    instrument,
                    instrument.monotonic,
                    now,
                    writer,
                ) { writer.double(PointFields.AS_DOUBLE, instrument.value(it)) }
            is LongGauge -> gauge(instrument, now, writer) { writer.fixed64(PointFields.AS_LONG, instrument.value(it)) }
            is DoubleGauge -> gauge(instrument, now, writer) { writer.double(PointFields.AS_DOUBLE, instrument.value(it)) }
            is Histogram -> histogram(instrument, now, writer)
        }

    private inline fun sum(
        instrument: Instrument,
        monotonic: Boolean,
        now: Long,
        writer: ProtobufWriter,
        value: (series: Int) -> Unit,
    ): Int {
        var points = 0
        writer.message(SUM) {
            points = points(instrument, now, writer, value)
            writer.varint(TEMPORALITY, CUMULATIVE)
            writer.bool(MONOTONIC, monotonic)
        }
        return points
    }

    private inline fun gauge(
        instrument: Instrument,
        now: Long,
        writer: ProtobufWriter,
        value: (series: Int) -> Unit,
    ): Int {
        var points = 0
        writer.message(GAUGE) { points = points(instrument, now, writer, value) }
        return points
    }

    private inline fun points(
        instrument: Instrument,
        now: Long,
        writer: ProtobufWriter,
        value: (series: Int) -> Unit,
    ): Int {
        var points = 0
        instrument.series.forEach { series ->
            writer.message(PointFields.POINT) {
                writer.raw(encodedAttributes(series, PointFields.ATTRIBUTES))
                writer.fixed64(PointFields.START, start)
                writer.fixed64(PointFields.TIME, now)
                value(series.index)
            }
            points++
        }
        return points
    }

    private fun histogram(
        histogram: Histogram,
        now: Long,
        writer: ProtobufWriter,
    ): Int {
        val snapshot = snapshots.getOrPut(histogram, histogram::newSnapshot)
        var points = 0
        writer.message(HISTOGRAM) {
            histogram.series.forEach { series ->
                histogram.read(series.index, snapshot)
                val count = snapshot.count
                writer.message(PointFields.POINT) {
                    writer.raw(encodedAttributes(series, HISTOGRAM_ATTRIBUTES))
                    writer.fixed64(PointFields.START, start)
                    writer.fixed64(PointFields.TIME, now)
                    writer.fixed64(COUNT, count)
                    writer.double(TOTAL, snapshot.sum)
                    writer.packedFixed64(BUCKETS, snapshot.counts)
                    writer.packedDouble(BOUNDS, histogram.bounds)
                    if (snapshot.min <= snapshot.max) {
                        writer.double(MIN, snapshot.min)
                        writer.double(MAX, snapshot.max)
                    }
                }
                points++
            }
            writer.varint(TEMPORALITY, CUMULATIVE)
        }
        return points
    }

    private fun encodedAttributes(
        series: Series,
        field: Int,
    ): ByteArray =
        series.encodedAttributes ?: run {
            scratch.clear()
            scratch.attributes(field, series.attributes)
            scratch.toByteArray().also { series.encodedAttributes = it }
        }

    private companion object {
        // Metric
        const val GAUGE = 5
        const val SUM = 7
        const val HISTOGRAM = 9

        // Gauge, Sum, Histogram
        const val TEMPORALITY = 2
        const val MONOTONIC = 3
        const val CUMULATIVE = 2L

        // HistogramDataPoint
        const val COUNT = 4
        const val TOTAL = 5
        const val BUCKETS = 6
        const val BOUNDS = 7
        const val HISTOGRAM_ATTRIBUTES = 9
        const val MIN = 11
        const val MAX = 12
    }
}
