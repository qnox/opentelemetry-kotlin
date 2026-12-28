/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/** The aggregated state of one instrument. The aggregation is cumulative: collecting changes nothing. */
internal sealed class Instrument(
    val name: String,
    val unit: String?,
    val description: String?,
    seriesLimit: Int,
) {
    val series = SeriesTable(seriesLimit)
    open val monotonic: Boolean get() = false

    abstract fun recordLong(
        slot: Int,
        series: Int,
        value: Long,
    )

    abstract fun recordDouble(
        slot: Int,
        series: Int,
        value: Double,
    )
}

internal class LongSum(
    name: String,
    unit: String? = null,
    description: String? = null,
    override val monotonic: Boolean,
    seriesLimit: Int = SeriesTable.DEFAULT_LIMIT,
) : Instrument(name, unit, description, seriesLimit) {
    private val cells = Cells(series.indexes, width = 1)

    /** A monotonic sum ignores a negative [value]. */
    fun add(
        slot: Int,
        series: Int,
        value: Long,
    ) {
        if (monotonic && value < 0) return
        cells.chunk(slot, series).fetchAndAddAt(cells.offset(series), value)
    }

    override fun recordLong(
        slot: Int,
        series: Int,
        value: Long,
    ) = add(slot, series, value)

    override fun recordDouble(
        slot: Int,
        series: Int,
        value: Double,
    ) = add(slot, series, value.toLong())

    fun value(series: Int): Long {
        var sum = 0L
        for (slot in 0 until threadSlots) sum += cells.chunkOrNull(slot, series)?.loadAt(cells.offset(series)) ?: 0
        return sum
    }
}

internal class DoubleSum(
    name: String,
    unit: String? = null,
    description: String? = null,
    override val monotonic: Boolean,
    seriesLimit: Int = SeriesTable.DEFAULT_LIMIT,
) : Instrument(name, unit, description, seriesLimit) {
    private val cells = Cells(series.indexes, width = 1)

    /** Ignores NaN, which would spoil the sum forever. A monotonic sum ignores a negative [value]. */
    fun add(
        slot: Int,
        series: Int,
        value: Double,
    ) {
        if (value.isNaN() || (monotonic && value < 0)) return
        cells.chunk(slot, series).updateDoubleAt(cells.offset(series)) { it + value }
    }

    override fun recordLong(
        slot: Int,
        series: Int,
        value: Long,
    ) = add(slot, series, value.toDouble())

    override fun recordDouble(
        slot: Int,
        series: Int,
        value: Double,
    ) = add(slot, series, value)

    fun value(series: Int): Double {
        var sum = 0.0
        for (slot in 0 until threadSlots) {
            val chunk = cells.chunkOrNull(slot, series) ?: continue
            sum += Double.fromBits(chunk.loadAt(cells.offset(series)))
        }
        return sum
    }
}

/** Keeps the last value of each series, from whichever thread it came. */
internal class LongGauge(
    name: String,
    unit: String? = null,
    description: String? = null,
    seriesLimit: Int = SeriesTable.DEFAULT_LIMIT,
) : Instrument(name, unit, description, seriesLimit) {
    private val cells = Cells(series.indexes, width = 1)

    fun set(
        series: Int,
        value: Long,
    ) = cells.chunk(SHARED_SLOT, series).storeAt(cells.offset(series), value)

    override fun recordLong(
        slot: Int,
        series: Int,
        value: Long,
    ) = set(series, value)

    override fun recordDouble(
        slot: Int,
        series: Int,
        value: Double,
    ) = set(series, value.toLong())

    fun value(series: Int): Long = cells.chunk(SHARED_SLOT, series).loadAt(cells.offset(series))
}

internal class DoubleGauge(
    name: String,
    unit: String? = null,
    description: String? = null,
    seriesLimit: Int = SeriesTable.DEFAULT_LIMIT,
) : Instrument(name, unit, description, seriesLimit) {
    private val cells = Cells(series.indexes, width = 1)

    fun set(
        series: Int,
        value: Double,
    ) = cells.chunk(SHARED_SLOT, series).storeAt(cells.offset(series), value.toRawBits())

    override fun recordLong(
        slot: Int,
        series: Int,
        value: Long,
    ) = set(series, value.toDouble())

    override fun recordDouble(
        slot: Int,
        series: Int,
        value: Double,
    ) = set(series, value)

    fun value(series: Int): Double = Double.fromBits(cells.chunk(SHARED_SLOT, series).loadAt(cells.offset(series)))
}

private const val SHARED_SLOT = 0

/** A histogram with fixed buckets. Bucket `i` counts the values up to and including `bounds[i]`. */
internal class Histogram(
    name: String,
    unit: String? = null,
    description: String? = null,
    bounds: DoubleArray = DEFAULT_BOUNDS,
    seriesLimit: Int = SeriesTable.DEFAULT_LIMIT,
) : Instrument(name, unit, description, seriesLimit) {
    val bounds: DoubleArray = bounds.copyOf()
    private val sumCell = bounds.size + 1
    private val minCell = bounds.size + 2
    private val maxCell = bounds.size + 3
    private val cells =
        Cells(series.indexes, width = bounds.size + 4) { cell ->
            when (cell) {
                minCell -> Double.POSITIVE_INFINITY.toRawBits()
                maxCell -> Double.NEGATIVE_INFINITY.toRawBits()
                else -> 0
            }
        }

    init {
        require(bounds.all(Double::isFinite)) { "Histogram bounds must be finite: ${bounds.contentToString()}" }
        require((1 until bounds.size).all { bounds[it - 1] < bounds[it] }) {
            "Histogram bounds must increase: ${bounds.contentToString()}"
        }
    }

    /**
     * Ignores NaN, and infinity, which would spoil the sum. A collection between the updates below can
     * see a value in its bucket and not yet in the sum. The next collection has both.
     */
    fun record(
        slot: Int,
        series: Int,
        value: Double,
    ) {
        if (!value.isFinite()) return
        val chunk = cells.chunk(slot, series)
        val offset = cells.offset(series)
        chunk.fetchAndAddAt(offset + bucket(value), 1)
        chunk.updateDoubleAt(offset + sumCell) { it + value }
        chunk.updateDoubleAt(offset + minCell) { if (value < it) value else it }
        chunk.updateDoubleAt(offset + maxCell) { if (value > it) value else it }
    }

    override fun recordLong(
        slot: Int,
        series: Int,
        value: Long,
    ) = record(slot, series, value.toDouble())

    override fun recordDouble(
        slot: Int,
        series: Int,
        value: Double,
    ) = record(slot, series, value)

    private fun bucket(value: Double): Int {
        var low = 0
        var high = bounds.size
        while (high - low > LINEAR_SEARCH) {
            val middle = (low + high) ushr 1
            if (value > bounds[middle]) low = middle + 1 else high = middle
        }
        while (low < high && value > bounds[low]) low++
        return low
    }

    /** Reads [series] into [into], which must come from [newSnapshot]. */
    fun read(
        series: Int,
        into: HistogramSnapshot,
    ) {
        into.clear()
        val offset = cells.offset(series)
        for (slot in 0 until threadSlots) {
            val chunk = cells.chunkOrNull(slot, series) ?: continue
            for (i in into.counts.indices) into.counts[i] += chunk.loadAt(offset + i)
            into.sum += Double.fromBits(chunk.loadAt(offset + sumCell))
            into.min = minOf(into.min, Double.fromBits(chunk.loadAt(offset + minCell)))
            into.max = maxOf(into.max, Double.fromBits(chunk.loadAt(offset + maxCell)))
        }
    }

    fun newSnapshot() = HistogramSnapshot(bounds.size + 1)

    companion object {
        private const val LINEAR_SEARCH = 8

        /** The default of the specification. */
        val DEFAULT_BOUNDS =
            doubleArrayOf(0.0, 5.0, 10.0, 25.0, 50.0, 75.0, 100.0, 250.0, 500.0, 750.0, 1000.0, 2500.0, 5000.0, 7500.0, 10000.0)
    }
}

/** A reusable copy of one histogram series. */
internal class HistogramSnapshot(
    buckets: Int,
) {
    val counts = LongArray(buckets)
    var sum = 0.0
    var min = Double.POSITIVE_INFINITY
    var max = Double.NEGATIVE_INFINITY

    /** Derived from the buckets, so the two always agree. */
    val count: Long
        get() {
            var total = 0L
            for (bucket in counts) total += bucket
            return total
        }

    fun clear() {
        counts.fill(0)
        sum = 0.0
        min = Double.POSITIVE_INFINITY
        max = Double.NEGATIVE_INFINITY
    }
}
