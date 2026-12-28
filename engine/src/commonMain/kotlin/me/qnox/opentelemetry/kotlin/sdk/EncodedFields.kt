/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

// Reading fields that [ProtobufWriter] wrote. All of them have a one-byte tag, a length and a content.

/** Where the field after the one at [position] starts. */
internal fun fieldEnd(
    data: ByteArray,
    position: Int,
): Int = fieldContent(data, position) + fieldLength(data, position)

/** Where the content of the field at [position] starts. */
internal fun fieldContent(
    data: ByteArray,
    position: Int,
): Int {
    var index = position + 1
    while (data[index] < 0) index++
    return index + 1
}

internal fun fieldLength(
    data: ByteArray,
    position: Int,
): Int {
    var length = 0
    var shift = 0
    var index = position + 1
    while (true) {
        val byte = data[index++].toInt()
        length = length or ((byte and 0x7f) shl shift)
        if (byte >= 0) return length
        shift += 7
    }
}
