/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/**
 * Attributes and events of an open span, kept as the encoded fields of its `Span` message. The span
 * needs one byte array for all of them, and its end copies them as they are.
 */
internal object SpanData {
    /**
     * Where the attribute with the same key as the encoded [entry] starts in [data], [size] when no attribute has
     * that key, or -1 when the span has no room for another one.
     */
    fun position(
        data: ByteArray,
        size: Int,
        entry: ProtobufWriter,
        maxAttributes: Int,
    ): Int {
        val key = fieldContent(entry.buffer, 0)
        // The key is the first field of the entry, with its length in front, so equal bytes mean equal keys.
        val keyBytes = fieldContent(entry.buffer, key) + fieldLength(entry.buffer, key) - key
        var attributes = 0
        var position = 0
        while (position < size) {
            if (data[position] == entry.buffer[0]) {
                if (sameBytes(data, fieldContent(data, position), entry.buffer, key, keyBytes)) return position
                attributes++
            }
            position = fieldEnd(data, position)
        }
        return if (attributes < maxAttributes) size else -1
    }

    /** Of the encoded [field], whose tag tells it apart from the other ones here. */
    fun firstByte(field: Int): Byte = (field shl 3 or WireType.BYTES).toByte()

    /** How many fields that start with [firstByte] are in [data]. */
    fun count(
        data: ByteArray,
        size: Int,
        firstByte: Byte,
    ): Int {
        var count = 0
        var position = 0
        while (position < size) {
            if (data[position] == firstByte) count++
            position = fieldEnd(data, position)
        }
        return count
    }

    /** Removes the field at [position] and returns the new size. */
    fun remove(
        data: ByteArray,
        size: Int,
        position: Int,
    ): Int {
        val next = fieldEnd(data, position)
        data.copyInto(data, position, next, size)
        return size - (next - position)
    }

    /** [data] with room for [added] more bytes. A replaced array goes back to [state]. */
    fun withRoom(
        state: ThreadState,
        data: ByteArray?,
        size: Int,
        added: Int,
    ): ByteArray {
        if (data == null) return state.takeSpanBuffer(added)
        if (data.size - size >= added) return data
        val grown = data.copyOf(maxOf(data.size * 2, size + added))
        state.recycleSpanBuffer(data)
        return grown
    }

    private fun sameBytes(
        one: ByteArray,
        oneStart: Int,
        other: ByteArray,
        otherStart: Int,
        length: Int,
    ): Boolean {
        if (oneStart + length > one.size) return false
        for (i in 0 until length) if (one[oneStart + i] != other[otherStart + i]) return false
        return true
    }
}
