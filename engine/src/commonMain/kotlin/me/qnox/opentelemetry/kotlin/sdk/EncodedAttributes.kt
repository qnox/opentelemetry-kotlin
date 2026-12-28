/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

// `KeyValue` messages whose key comes first. Nearly all are short and ASCII, and those are written in one pass.

internal fun ProtobufWriter.attribute(
    field: Int,
    key: String,
    value: String,
) {
    val isWritten =
        shortAttribute(field, key, AnyValueFields.STRING, WireType.BYTES, 1 + value.length) { buffer, position ->
            buffer[position] = value.length.toByte()
            buffer.putAscii(position + 1, value)
        }
    if (!isWritten) longAttribute(field, key) { string(AnyValueFields.STRING, value) }
}

internal fun ProtobufWriter.attribute(
    field: Int,
    key: String,
    value: Long,
) {
    val isWritten =
        shortAttribute(field, key, AnyValueFields.LONG, WireType.VARINT, MAX_VARINT) { buffer, position ->
            buffer.putVarint(position, value)
        }
    if (!isWritten) longAttribute(field, key) { varint(AnyValueFields.LONG, value) }
}

internal fun ProtobufWriter.attribute(
    field: Int,
    key: String,
    value: Double,
) {
    val isWritten =
        shortAttribute(field, key, AnyValueFields.DOUBLE, WireType.FIXED64, Long.SIZE_BYTES) { buffer, position ->
            buffer.putFixed64(position, value.toRawBits())
        }
    if (!isWritten) longAttribute(field, key) { double(AnyValueFields.DOUBLE, value) }
}

internal fun ProtobufWriter.attribute(
    field: Int,
    key: String,
    value: Boolean,
) {
    val isWritten =
        shortAttribute(field, key, AnyValueFields.BOOLEAN, WireType.VARINT, 1) { buffer, position ->
            buffer[position] = if (value) 1 else 0
            position + 1
        }
    if (!isWritten) longAttribute(field, key) { bool(AnyValueFields.BOOLEAN, value) }
}

/** Any value that [me.qnox.opentelemetry.kotlin.spi.AttributeSink.setStructured] takes. */
internal fun ProtobufWriter.structuredAttribute(
    field: Int,
    key: String,
    value: Any?,
    maxLength: Int,
) = longAttribute(field, key) { anyValue(value, maxLength) }

/** An attribute whose value is already encoded. */
internal fun ProtobufWriter.encodedAttribute(
    field: Int,
    key: String,
    value: ByteArray,
) = longAttribute(field, key) { raw(value) }

/** The content of an `AnyValue` message. Null has none. Strings and byte arrays are cut to [maxLength]. */
internal fun ProtobufWriter.anyValue(
    value: Any?,
    maxLength: Int,
) {
    when (value) {
        null -> Unit
        is String -> string(AnyValueFields.STRING, value.cutTo(maxLength))
        is Boolean -> bool(AnyValueFields.BOOLEAN, value)
        is Long -> varint(AnyValueFields.LONG, value)
        is Double -> double(AnyValueFields.DOUBLE, value)
        is ByteArray -> message(AnyValueFields.BYTES) { raw(value, minOf(value.size, maxLength)) }
        is List<*> -> message(AnyValueFields.LIST) { value.forEach { message(1) { anyValue(it, maxLength) } } }
        is Map<*, *> ->
            message(AnyValueFields.MAP) {
                value.forEach { (key, value) -> structuredAttribute(1, key.toString(), value, maxLength) }
            }
        else -> throw IllegalArgumentException("not a telemetry value: ${value::class.simpleName}")
    }
}

private inline fun ProtobufWriter.longAttribute(
    field: Int,
    key: String,
    value: () -> Unit,
) {
    message(field) {
        string(1, key)
        message(2, value)
    }
}

/**
 * Writes the whole message if every length in it fits into one byte and all text is ASCII, else nothing.
 * [content] puts the value, of at most [maxContent] bytes, at a position and returns its end or [NOT_ASCII].
 */
private inline fun ProtobufWriter.shortAttribute(
    field: Int,
    key: String,
    valueField: Int,
    valueType: Int,
    maxContent: Int,
    content: (buffer: ByteArray, position: Int) -> Int,
): Boolean {
    if (key.length + maxContent > MAX_SHORT) return false
    val position = reserve(MAX_VARINT + SHORT_FRAMING + key.length + maxContent)
    val buffer = buffer
    val start = buffer.putTag(position, field, WireType.BYTES) + 1
    buffer[start] = KEY_TAG
    buffer[start + 1] = key.length.toByte()
    val value = buffer.putAscii(start + 2, key)
    val end = if (value == NOT_ASCII) NOT_ASCII else content(buffer, value + VALUE_HEADER)
    if (end == NOT_ASCII) return false
    buffer[value] = VALUE_TAG
    buffer[value + 1] = (end - value - 2).toByte()
    buffer[value + 2] = (valueField shl TAG_TYPE_BITS or valueType).toByte()
    buffer[start - 1] = (end - start).toByte()
    truncate(end)
    return true
}

/** Returns the end of [text], or [NOT_ASCII]. */
private fun ByteArray.putAscii(
    position: Int,
    text: String,
): Int {
    for (i in text.indices) {
        val code = text[i].code
        if (code >= FIRST_NOT_ASCII) return NOT_ASCII
        this[position + i] = code.toByte()
    }
    return position + text.length
}

private const val NOT_ASCII = -1
private const val FIRST_NOT_ASCII = 0x80

/** Leaves room for the framing below the 128 bytes that need a longer length. */
private const val MAX_SHORT = 120
private const val SHORT_FRAMING = 6
private const val KEY_TAG: Byte = 0x0a
private const val VALUE_TAG: Byte = 0x12
private const val VALUE_HEADER = 3
private const val TAG_TYPE_BITS = 3
