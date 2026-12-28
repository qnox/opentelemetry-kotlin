/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

/** Reads the fields of one message in the order in which they were written. */
internal class ProtobufReader(
    private val bytes: ByteArray,
    private var position: Int = 0,
    private val end: Int = bytes.size,
) {
    var field = 0
        private set
    private var type = 0
    private val hasMore get() = position < end

    /** Calls [read] for each field, which must read its value from the receiver. */
    inline fun forEachField(read: ProtobufReader.(field: Int) -> Unit) {
        while (next()) read(field)
    }

    private fun next(): Boolean {
        if (!hasMore) return false
        val tag = varint().toInt()
        field = tag ushr TYPE_BITS
        type = tag and TYPE_MASK
        return true
    }

    fun varint(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            val byte = bytes[position++].toLong()
            value = value or ((byte and 0x7f) shl shift)
            if (byte >= 0) return value
            shift += 7
        }
    }

    fun fixed64(): Long {
        var value = 0L
        repeat(Long.SIZE_BYTES) { value = value or ((bytes[position++].toLong() and 0xff) shl (it * Byte.SIZE_BITS)) }
        return value
    }

    fun double(): Double = Double.fromBits(fixed64())

    fun message(): ProtobufReader {
        val length = varint().toInt()
        val start = position
        position += length
        return ProtobufReader(bytes, start, position)
    }

    fun bytes(): ByteArray = message().let { bytes.copyOfRange(it.position, it.end) }

    fun string(): String = bytes().decodeToString()

    fun hex(): String = bytes().toHexString()

    /** The elements of a packed list. */
    fun <T> list(read: ProtobufReader.() -> T): List<T> {
        val elements = message()
        return buildList { while (elements.hasMore) add(elements.read()) }
    }

    fun skip() {
        when (type) {
            VARINT -> varint()
            FIXED64 -> position += Long.SIZE_BYTES
            LENGTH -> message()
            else -> position += Int.SIZE_BYTES
        }
    }

    private companion object {
        const val TYPE_BITS = 3
        const val TYPE_MASK = 7
        const val VARINT = 0
        const val FIXED64 = 1
        const val LENGTH = 2
    }
}
