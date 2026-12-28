/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ProtobufWriterTest {
    private fun written(
        write: ProtobufWriter.() -> Unit
    ): ByteArray = ProtobufWriter(initialCapacity = 1).apply(write).toByteArray()

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    @Test
    fun `numbers use the protobuf wire format`() {
        assertContentEquals(bytes(0x08, 0x96, 0x01), written { varint(1, 150) })
        assertContentEquals(bytes(0x08) + ByteArray(9) { -1 } + bytes(1), written { varint(1, -1) })
        assertContentEquals(bytes(0x11, 1, 2, 3, 4, 5, 6, 7, 8), written { fixed64(2, 0x0807060504030201) })
        assertContentEquals(bytes(0x1d, 1, 2, 3, 4), written { fixed32(3, 0x04030201) })
        assertContentEquals(bytes(0x82, 0x01, 8, 1, 2, 3, 4, 5, 6, 7, 8), written { id(16, 0x0102030405060708) })
    }

    @Test
    fun `text is valid UTF-8`() {
        listOf("", "plain", "é", "aé", "漢字", "😀 mixed é", "x".repeat(200), "é".repeat(100)).forEach { text ->
            val expected = text.encodeToByteArray()
            val message = written { string(1, text) }
            assertContentEquals(expected, message.copyOfRange(message.size - expected.size, message.size), text)
            assertEquals(1 + (if (expected.size < 128) 1 else 2) + expected.size, message.size)
        }
    }

    @Test
    fun `a lone surrogate becomes the replacement character`() {
        // Kotlin/JS cannot keep these in a string literal
        val high = Char(0xd83d)
        val low = Char(0xde00)
        val replacement = bytes(0xef, 0xbf, 0xbd)
        assertContentEquals(bytes(0x0a, 3) + replacement, written { string(1, "$high") })
        assertContentEquals(bytes(0x0a, 3) + replacement, written { string(1, "$low") })
        assertContentEquals(bytes(0x0a, 4) + replacement + bytes('a'.code), written { string(1, "${high}a") })
    }

    @Test
    fun `nested messages of any length get a correct length`() {
        for (length in listOf(0, 1, 127, 128, 16_383, 16_384)) {
            val content = ByteArray(length) { it.toByte() }
            val message =
                written {
                    message(1) { raw(content) }
                    bool(2, true)
                }
            var position = 1
            var size = 0
            var shift = 0
            do {
                val byte = message[position++].toInt()
                size = size or ((byte and 0x7f) shl shift)
                shift += 7
            } while (byte < 0)
            assertEquals(length, size)
            assertContentEquals(content, message.copyOfRange(position, position + length))
            assertContentEquals(bytes(0x10, 1), message.copyOfRange(position + length, message.size))
        }
    }

    @Test
    fun `clearing keeps the buffer`() {
        val writer = ProtobufWriter()
        writer.raw(ByteArray(1_000))
        val buffer = writer.buffer
        writer.clear()
        assertEquals(0, writer.size)
        writer.raw(ByteArray(1_000))
        assertEquals(buffer, writer.buffer)
    }
}
