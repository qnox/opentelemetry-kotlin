/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/**
 * Collects the encoded spans or log records of one scope until an export takes them. A thread encodes
 * its record straight into the buffer of its slot, so there is no object per record. A slot whose bytes from
 * [budget] are full takes one record more. When the budget has none left, it takes no records.
 */
internal class RecordQueue(
    private val budget: ByteBudget = ByteBudget(),
) {
    val stripes = Array(threadSlots) { Stripe() }

    /** What [drainTo] took from a slot. The records before [copied] are already in a batch. */
    private var taken = ProtobufWriter()
    private var takenBudget = 0
    private var copied = 0
    private var nextStripe = 0

    /** Whether the last [drainTo] left records behind because of its limit. */
    val hasMore: Boolean get() = copied < taken.size

    /**
     * Appends the record that [encode] writes, or returns false when there is no room. A record whose
     * [encode] throws leaves nothing behind.
     */
    inline fun append(
        slot: Int,
        encode: (ProtobufWriter) -> Unit,
    ): Boolean {
        val stripe = stripes[slot]
        return stripe.lock.withLock {
            val writer = stripe.writer
            if (writer.size >= stripe.reserved && !reserve(stripe)) {
                false
            } else {
                appendTo(writer, encode)
                true
            }
        }
    }

    /** To be called after an [append], without holding a lock. */
    fun reportPressure() = budget.reportPressure()

    private fun reserve(stripe: Stripe): Boolean {
        // More than once after a record that is larger than what the budget gives at a time.
        while (stripe.writer.size >= stripe.reserved) {
            val taken = budget.take()
            if (taken == 0) return false
            stripe.reserved += taken
        }
        return true
    }

    inline fun appendTo(
        writer: ProtobufWriter,
        encode: (ProtobufWriter) -> Unit,
    ) {
        val before = writer.size
        var complete = false
        try {
            writer.message(RequestFields.RECORD) { encode(writer) }
            complete = true
        } finally {
            if (!complete) writer.truncate(before)
        }
    }

    /**
     * Moves whole records to [target] and returns how many there were. It stops before the record that would bring
     * the target over [limit] bytes, and the next call goes on with that one. A target without any record takes one
     * of any size if [atLeastOne]. A recording thread waits only while its buffer is swapped for an empty one, not
     * while the records are copied. One thread at a time may call this.
     */
    fun drainTo(
        target: ProtobufWriter,
        limit: Int = Int.MAX_VALUE,
        atLeastOne: Boolean = true,
    ): Int {
        var records = copyTaken(target, limit, atLeastOne)
        var visited = 0
        while (!hasMore && visited < stripes.size) {
            take(stripes[nextStripe])
            nextStripe = (nextStripe + 1) % stripes.size
            visited++
            records += copyTaken(target, limit, atLeastOne && records == 0)
        }
        return records
    }

    private fun copyTaken(
        target: ProtobufWriter,
        limit: Int,
        atLeastOne: Boolean,
    ): Int {
        var records = 0
        var end = copied
        while (end < taken.size) {
            val next = fieldEnd(taken.buffer, end)
            val fits = target.size + (next - copied) <= limit
            if (!fits && !(atLeastOne && records == 0)) break
            end = next
            records++
        }
        target.raw(taken.buffer, size = end - copied, from = copied)
        copied = end
        if (!hasMore) {
            budget.giveBack(takenBudget)
            takenBudget = 0
        }
        return records
    }

    private fun take(stripe: Stripe) {
        val empty = taken
        empty.clear()
        copied = 0
        stripe.lock.withLock {
            taken = stripe.writer
            stripe.writer = empty
            takenBudget = stripe.reserved
            stripe.reserved = 0
        }
    }

    class Stripe {
        val lock = SpinLock()
        var writer = ProtobufWriter()
        var reserved = 0
    }
}
