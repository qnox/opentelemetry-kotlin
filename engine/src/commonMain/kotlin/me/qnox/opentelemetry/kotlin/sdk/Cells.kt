/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.concurrent.atomics.AtomicLongArray
import kotlin.concurrent.atomics.atomicArrayOfNulls

/**
 * The numbers behind an instrument: [width] cells for each series and thread slot. Every slot has its
 * own memory, so threads that record at the same time do not slow each other down, and a collection
 * adds the slots up. The memory of a slot is allocated in chunks when it is first written.
 *
 * Updates are atomic, although a slot nearly always has a single writer: more threads than slots may
 * exist, and Kotlin has no cheaper ordered write. An uncontended update costs about 4 ns more than a
 * plain one.
 */
internal class Cells(
    indexes: Int,
    val width: Int,
    private val initialValue: (cell: Int) -> Long = { 0 },
) {
    private val chunksPerSlot = (indexes + CHUNK_SERIES - 1) / CHUNK_SERIES
    private val chunks = atomicArrayOfNulls<AtomicLongArray>(chunksPerSlot * threadSlots)

    /** The memory that holds [series] for [slot]. The series starts at [offset]. */
    fun chunk(
        slot: Int,
        series: Int,
    ): AtomicLongArray {
        val position = slot * chunksPerSlot + series / CHUNK_SERIES
        return chunks.loadAt(position) ?: allocate(position)
    }

    /** Like [chunk], or null when the slot has never recorded to it. */
    fun chunkOrNull(
        slot: Int,
        series: Int,
    ): AtomicLongArray? = chunks.loadAt(slot * chunksPerSlot + series / CHUNK_SERIES)

    fun offset(series: Int): Int = PADDING + series % CHUNK_SERIES * width

    private fun allocate(position: Int): AtomicLongArray {
        val values = LongArray(CHUNK_SERIES * width + 2 * PADDING)
        for (i in 0 until CHUNK_SERIES * width) values[PADDING + i] = initialValue(i % width)
        val created = AtomicLongArray(values)
        return if (chunks.compareAndSetAt(position, null, created)) created else chunks.loadAt(position)!!
    }

    private companion object {
        const val CHUNK_SERIES = 64

        /** Keeps the cells of two slots out of the same cache line. */
        const val PADDING = 8
    }
}

/** Replaces the double whose bits are at [index] with [update] of it. */
internal inline fun AtomicLongArray.updateDoubleAt(
    index: Int,
    update: (Double) -> Double,
) {
    while (true) {
        val bits = loadAt(index)
        val updated = update(Double.fromBits(bits)).toRawBits()
        if (updated == bits || compareAndSetAt(index, bits, updated)) return
    }
}
