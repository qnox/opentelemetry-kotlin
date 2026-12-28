/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RecordQueueTest {
    @Test
    fun `an export takes the records of all slots once`() {
        val queue = RecordQueue()
        repeat(threadSlots) { slot -> assertTrue(queue.append(slot) { it.varint(1, slot.toLong()) }) }
        val target = ProtobufWriter()
        assertEquals(threadSlots, queue.drainTo(target))
        assertEquals(threadSlots * 4, target.size)
        assertEquals(0, queue.drainTo(target))
        assertEquals(threadSlots * 4, target.size)
    }

    @Test
    fun `an export with a limit goes on with the next record`() {
        val queue = RecordQueue()
        repeat(threadSlots) { slot -> queue.append(slot) { it.varint(1, slot.toLong()) } }
        val target = ProtobufWriter()
        assertEquals(2, queue.drainTo(target, limit = 9))
        queue.append(0) { it.varint(1, 0) }
        target.clear()
        assertEquals(1, queue.drainTo(target, limit = 1))
        assertContentEquals(byteArrayOf(0x12, 2, 8, 2), target.toByteArray())
        assertEquals(threadSlots - 2, queue.drainTo(target))
    }

    @Test
    fun `queues drop records when their shared budget is used up`() {
        val budget = ByteBudget(bytes = 10)
        val queue = RecordQueue(budget)
        val accepted = List(5) { queue.append(0) { it.varint(1, 1) } }
        assertEquals(listOf(true, true, true, false, false), accepted)
        assertTrue(budget.isHalfUsed)
        assertFalse(RecordQueue(budget).append(1) { it.varint(1, 1) })
        assertEquals(3, queue.drainTo(ProtobufWriter()))
        assertFalse(budget.isHalfUsed)
        assertTrue(queue.append(0) { it.varint(1, 1) })
    }

    @Test
    fun `a large record does not keep the next ones out`() {
        val queue = RecordQueue(ByteBudget(bytes = 64 shl 10))
        val accepted = List(3) { queue.append(0) { it.raw(ByteArray(20_000)) } }
        assertEquals(listOf(true, true, true), accepted)
        assertEquals(3, queue.drainTo(ProtobufWriter()))
    }

    @Test
    fun `a record that fails to encode leaves nothing behind`() {
        val queue = RecordQueue()
        queue.append(0) { it.varint(1, 1) }
        assertFailsWith<IllegalStateException> {
            queue.append(0) {
                it.varint(1, 2)
                error("broken")
            }
        }
        queue.append(0) { it.varint(1, 3) }
        val target = ProtobufWriter()
        assertEquals(2, queue.drainTo(target))
        assertContentEquals(byteArrayOf(0x12, 2, 8, 1, 0x12, 2, 8, 3), target.toByteArray())
    }
}
