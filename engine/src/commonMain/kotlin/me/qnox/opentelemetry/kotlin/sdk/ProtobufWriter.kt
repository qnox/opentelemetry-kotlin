/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/**
 * Writes protobuf messages into one growing buffer, which [clear] keeps for the next batch.
 *
 * Every method works on a local copy of the position. Kotlin/Native keeps a local in a register, but
 * loads and stores a field for each byte, which made encoding five times slower.
 */
internal class ProtobufWriter(
    initialCapacity: Int = 256,
) {
    var buffer: ByteArray = ByteArray(initialCapacity)
        private set

    /** In the middle of an array, so that writers of two threads do not share a cache line. */
    private val cursor = IntArray(PADDED_INTS)

    val size: Int get() = cursor[PADDED_INDEX]

    fun clear() = truncate(0)

    /** Drops everything after the first [size] bytes. */
    fun truncate(size: Int) {
        cursor[PADDED_INDEX] = size
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    fun varint(
        field: Int,
        value: Long,
    ) {
        var position = reserve(2 * MAX_VARINT)
        position = buffer.putTag(position, field, WireType.VARINT)
        cursor[PADDED_INDEX] = buffer.putVarint(position, value)
    }

    fun bool(
        field: Int,
        value: Boolean,
    ) = varint(field, if (value) 1 else 0)

    fun fixed64(
        field: Int,
        value: Long,
    ) {
        var position = reserve(MAX_VARINT + Long.SIZE_BYTES)
        position = buffer.putTag(position, field, WireType.FIXED64)
        cursor[PADDED_INDEX] = buffer.putFixed64(position, value)
    }

    fun double(
        field: Int,
        value: Double,
    ) = fixed64(field, value.toRawBits())

    fun fixed32(
        field: Int,
        value: Int,
    ) {
        var position = reserve(MAX_VARINT + Int.SIZE_BYTES)
        position = buffer.putTag(position, field, WireType.FIXED32)
        for (i in 0 until Int.SIZE_BYTES) buffer[position++] = (value ushr (8 * i)).toByte()
        cursor[PADDED_INDEX] = position
    }

    /** Big-endian bytes, the form of trace and span ids. */
    fun id(
        field: Int,
        high: Long,
        low: Long,
    ) {
        var position = putIdHeader(field, 2 * Long.SIZE_BYTES)
        position = buffer.putBigEndian(position, high)
        cursor[PADDED_INDEX] = buffer.putBigEndian(position, low)
    }

    fun id(
        field: Int,
        value: Long,
    ) {
        val position = putIdHeader(field, Long.SIZE_BYTES)
        cursor[PADDED_INDEX] = buffer.putBigEndian(position, value)
    }

    fun packedFixed64(
        field: Int,
        values: LongArray,
    ) {
        var position = reserve(2 * MAX_VARINT + values.size * Long.SIZE_BYTES)
        position = buffer.putTag(position, field, WireType.BYTES)
        position = buffer.putVarint(position, (values.size * Long.SIZE_BYTES).toLong())
        for (value in values) position = buffer.putFixed64(position, value)
        cursor[PADDED_INDEX] = position
    }

    fun packedDouble(
        field: Int,
        values: DoubleArray,
    ) {
        var position = reserve(2 * MAX_VARINT + values.size * Long.SIZE_BYTES)
        position = buffer.putTag(position, field, WireType.BYTES)
        position = buffer.putVarint(position, (values.size * Long.SIZE_BYTES).toLong())
        for (value in values) position = buffer.putFixed64(position, value.toRawBits())
        cursor[PADDED_INDEX] = position
    }

    /** [value] in UTF-8. A surrogate without its pair becomes `U+FFFD`, because UTF-8 cannot hold it. */
    fun string(
        field: Int,
        value: String,
    ) {
        val length = value.length
        var position = reserve(2 * MAX_VARINT + length)
        position = buffer.putTag(position, field, WireType.BYTES)
        val target = buffer
        // Text is nearly always ASCII: write it as such, and start over when it is not.
        val start = buffer.putVarint(position, length.toLong())
        var i = 0
        while (i < length) {
            val code = value[i].code
            if (code >= 0x80) break
            target[start + i] = code.toByte()
            i++
        }
        cursor[PADDED_INDEX] = if (i == length) start + length else putUnicode(position, value)
    }

    private fun putUnicode(
        lengthPosition: Int,
        value: String,
    ): Int {
        val size = utf8Size(value)
        cursor[PADDED_INDEX] = lengthPosition
        var position = reserve(MAX_VARINT + size)
        position = buffer.putVarint(position, size.toLong())
        var i = 0
        while (i < value.length) {
            val code = codePointAt(value, i)
            i += if (code >= SUPPLEMENTARY) 2 else 1
            position = buffer.putCodePoint(position, code)
        }
        return position
    }

    /** Already encoded fields. */
    fun raw(
        bytes: ByteArray,
        size: Int = bytes.size,
        from: Int = 0,
    ) {
        val position = reserve(size)
        bytes.copyInto(buffer, position, from, from + size)
        cursor[PADDED_INDEX] = position + size
    }

    /** Starts a nested message. Give the result to [endMessage]. */
    fun beginMessage(field: Int): Int {
        var position = reserve(MAX_VARINT + 1)
        position = buffer.putTag(position, field, WireType.BYTES)
        // Most messages are short, so the length gets one byte, and a longer message moves at its end.
        cursor[PADDED_INDEX] = position + 1
        return position + 1
    }

    fun endMessage(start: Int) {
        val length = size - start
        val extra = varintSize(length) - 1
        if (extra > 0) {
            reserve(extra)
            buffer.copyInto(buffer, start + extra, start, start + length)
        }
        buffer.putVarint(start - 1, length.toLong())
        cursor[PADDED_INDEX] = start + extra + length
    }

    inline fun message(
        field: Int,
        content: () -> Unit,
    ) {
        val start = beginMessage(field)
        content()
        endMessage(start)
    }

    private fun putIdHeader(
        field: Int,
        size: Int,
    ): Int {
        var position = reserve(MAX_VARINT + 1 + size)
        position = buffer.putTag(position, field, WireType.BYTES)
        buffer[position] = size.toByte()
        return position + 1
    }

    /** Makes room for [bytes] more bytes and returns the current position. */
    fun reserve(bytes: Int): Int {
        val position = size
        if (buffer.size - position < bytes) buffer = buffer.copyOf(maxOf(buffer.size * 2, position + bytes))
        return position
    }
}

internal object WireType {
    const val VARINT = 0
    const val FIXED64 = 1
    const val BYTES = 2
    const val FIXED32 = 5
}

/** The most bytes that a varint takes. */
internal const val MAX_VARINT = 10
