/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

internal const val SUPPLEMENTARY = 0x10000
private const val REPLACEMENT = 0xfffd

// Each `put` function writes at a position and returns the position after what it wrote.

internal fun ByteArray.putTag(
    position: Int,
    field: Int,
    wireType: Int,
): Int = putVarint(position, ((field shl 3) or wireType).toLong())

internal fun ByteArray.putVarint(
    start: Int,
    value: Long,
): Int {
    var position = start
    var rest = value
    while (rest and 0x7fL.inv() != 0L) {
        this[position++] = (rest.toInt() or 0x80).toByte()
        rest = rest ushr 7
    }
    this[position++] = rest.toByte()
    return position
}

internal fun ByteArray.putFixed64(
    start: Int,
    value: Long,
): Int {
    for (i in 0 until Long.SIZE_BYTES) this[start + i] = (value ushr (8 * i)).toByte()
    return start + Long.SIZE_BYTES
}

internal fun ByteArray.putBigEndian(
    start: Int,
    value: Long,
): Int {
    for (i in 0 until Long.SIZE_BYTES) this[start + i] = (value ushr (56 - 8 * i)).toByte()
    return start + Long.SIZE_BYTES
}

internal fun ByteArray.putCodePoint(
    start: Int,
    code: Int,
): Int {
    var position = start
    when {
        code < 0x80 -> this[position++] = code.toByte()

        code < 0x800 -> this[position++] = (0xc0 or (code shr 6)).toByte()

        code < SUPPLEMENTARY -> {
            this[position++] = (0xe0 or (code shr 12)).toByte()
            this[position++] = (0x80 or ((code shr 6) and 0x3f)).toByte()
        }

        else -> {
            this[position++] = (0xf0 or (code shr 18)).toByte()
            this[position++] = (0x80 or ((code shr 12) and 0x3f)).toByte()
            this[position++] = (0x80 or ((code shr 6) and 0x3f)).toByte()
        }
    }
    if (code >= 0x80) this[position++] = (0x80 or (code and 0x3f)).toByte()
    return position
}

internal fun varintSize(value: Int): Int {
    var size = 1
    var rest = value ushr 7
    while (rest != 0) {
        size++
        rest = rest ushr 7
    }
    return size
}

internal fun utf8Size(value: String): Int {
    var size = 0
    var i = 0
    while (i < value.length) {
        val code = codePointAt(value, i)
        i += if (code >= SUPPLEMENTARY) 2 else 1
        size +=
            when {
                code < 0x80 -> 1
                code < 0x800 -> 2
                code < SUPPLEMENTARY -> 3
                else -> 4
            }
    }
    return size
}

internal fun codePointAt(
    value: String,
    index: Int,
): Int {
    val char = value[index]
    if (!char.isSurrogate()) return char.code
    val low = if (index + 1 < value.length) value[index + 1] else ' '
    if (!char.isHighSurrogate() || !low.isLowSurrogate()) return REPLACEMENT
    return SUPPLEMENTARY + ((char.code - 0xd800) shl 10) + (low.code - 0xdc00)
}
