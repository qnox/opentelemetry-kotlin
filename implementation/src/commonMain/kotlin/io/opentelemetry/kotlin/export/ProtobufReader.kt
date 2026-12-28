/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

/**
 * Reads a protobuf message from [bytes] between [position] and [end]. After [fields] has announced a field, exactly one of
 * the other methods reads its value, or none to skip it.
 */
internal class ProtobufReader(
    private val bytes: ByteArray,
    private var position: Int,
    private val end: Int,
) {
    /** Calls [action] with the number of each field and this reader at its value. */
    inline fun fields(action: (field: Int, value: ProtobufReader) -> Unit) {
        while (hasMore()) {
            val tag = varint().toInt()
            val next = endOfValue(tag and WIRE_TYPE_MASK)
            action(tag ushr WIRE_TYPE_BITS, this)
            moveTo(next)
        }
    }

    fun hasMore(): Boolean = position < end

    fun moveTo(next: Int) {
        position = next
    }

    fun endOfValue(wireType: Int): Int {
        val start = position
        val next = when (wireType) {
            VARINT -> varint().let { position }
            FIXED64 -> start + Long.SIZE_BYTES
            LENGTH_DELIMITED -> varint().toInt() + position
            FIXED32 -> start + Int.SIZE_BYTES
            else -> error("Unknown wire type $wireType")
        }
        position = start
        return next
    }

    fun varint(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            val byte = bytes[position++].toLong()
            value = value or ((byte and VARINT_PAYLOAD) shl shift)
            if (byte >= 0) {
                return value
            }
            shift += VARINT_BITS
        }
    }

    fun fixed64(): Long = fixed(Long.SIZE_BYTES)

    fun fixed32(): Int = fixed(Int.SIZE_BYTES).toInt()

    private fun fixed(size: Int): Long {
        var value = 0L
        for (i in 0 until size) {
            value = value or ((bytes[position++].toLong() and BYTE_MASK) shl (i * Byte.SIZE_BITS))
        }
        return value
    }

    fun message(): ProtobufReader {
        val length = varint().toInt()
        return ProtobufReader(bytes, position, position + length)
    }

    fun bytes(): ByteArray {
        val length = varint().toInt()
        return bytes.copyOfRange(position, position + length)
    }

    fun string(): String = bytes().decodeToString()

    /** The values of a packed field, for which [message] returned this reader. */
    fun allFixed64(): List<Long> = List((end - position) / Long.SIZE_BYTES) { fixed64() }

    companion object {
        const val WIRE_TYPE_BITS = 3
        const val WIRE_TYPE_MASK = 7
        private const val VARINT = 0
        private const val FIXED64 = 1
        private const val LENGTH_DELIMITED = 2
        private const val FIXED32 = 5
        private const val VARINT_BITS = 7
        private const val VARINT_PAYLOAD = 0x7FL
        private const val BYTE_MASK = 0xFFL
    }
}
