/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.concurrent.Volatile
import kotlin.concurrent.atomics.AtomicArray
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.atomicArrayOfNulls

/** One attribute set of an instrument. */
internal class Series(
    val index: Int,
    val attributes: AttributeBuffer,
) {
    /** The encoded attributes. Only the thread that collects reads or writes it. */
    var encodedAttributes: ByteArray? = null
}

/**
 * Gives every attribute set of an instrument a small index. Finding a known set takes no lock and
 * allocates nothing. Sets beyond [limit] share the overflow series, as the specification asks.
 */
internal class SeriesTable(
    private val limit: Int = DEFAULT_LIMIT,
) {
    private val table = AtomicReference<AtomicArray<Series?>>(atomicArrayOfNulls(INITIAL_CAPACITY))
    private val lock = SpinLock()

    @Volatile private var unattributed: Series? = null

    @Volatile private var overflow: Series? = null
    private var count = 0

    /** One more than the largest index this table gives out. */
    val indexes: Int get() = limit + FIRST_INDEX

    /** The series without attributes. */
    fun unattributed(): Int {
        if (unattributed == null) lock.withLock { unattributed = unattributed ?: Series(UNATTRIBUTED_INDEX, AttributeBuffer()) }
        return UNATTRIBUTED_INDEX
    }

    /** The series of [attributes], which the caller may reuse afterwards. */
    fun indexOf(attributes: AttributeBuffer): Int {
        if (attributes.size == 0) return unattributed()
        val series = find(table.load(), attributes) ?: insert(attributes)
        return series.index
    }

    private fun find(
        entries: AtomicArray<Series?>,
        attributes: AttributeBuffer,
    ): Series? {
        val mask = entries.size - 1
        var position = attributes.hash and mask
        while (true) {
            val series = entries.loadAt(position) ?: return null
            if (series.attributes.sameAttributes(attributes)) return series
            position = (position + 1) and mask
        }
    }

    private fun insert(attributes: AttributeBuffer): Series =
        lock.withLock {
            val known = find(table.load(), attributes)
            when {
                known != null -> known
                // The overflow series counts towards the limit.
                count >= limit - 1 -> overflow ?: Series(OVERFLOW_INDEX, overflowAttributes()).also { overflow = it }
                else -> Series(FIRST_INDEX + count, attributes.copy()).also(::add)
            }
        }

    private fun add(series: Series) {
        var entries = table.load()
        if ((count + 1) * 2 > entries.size) {
            val grown = atomicArrayOfNulls<Series>(entries.size * 2)
            forEachEntry(entries) { place(grown, it) }
            entries = grown
        }
        place(entries, series)
        count++
        table.store(entries)
    }

    private fun place(
        entries: AtomicArray<Series?>,
        series: Series,
    ) {
        val mask = entries.size - 1
        var position = series.attributes.hash and mask
        while (entries.loadAt(position) != null) position = (position + 1) and mask
        entries.storeAt(position, series)
    }

    /** Calls [action] for every series that exists now. */
    inline fun forEach(action: (Series) -> Unit) {
        unattributed?.let(action)
        forEachEntry(table.load(), action)
        overflow?.let(action)
    }

    private inline fun forEachEntry(
        entries: AtomicArray<Series?>,
        action: (Series) -> Unit,
    ) {
        for (i in 0 until entries.size) entries.loadAt(i)?.let(action)
    }

    companion object {
        const val DEFAULT_LIMIT = 2_000
        private const val INITIAL_CAPACITY = 16
        private const val UNATTRIBUTED_INDEX = 0
        const val OVERFLOW_INDEX = 1
        private const val FIRST_INDEX = 2

        private fun overflowAttributes() = AttributeBuffer().apply { set("otel.metric.overflow", true) }
    }
}
