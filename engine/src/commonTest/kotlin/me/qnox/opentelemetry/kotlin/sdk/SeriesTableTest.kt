/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SeriesTableTest {
    @Test
    fun `equal attribute sets share a series`() {
        val table = SeriesTable()
        val first =
            table.indexOf(
                attributes {
                    set("a", "1")
                    set("b", "2")
                },
            )
        assertEquals(
            first,
            table.indexOf(
                attributes {
                    set("b", "2")
                    set("a", "1")
                },
            ),
        )
        assertTrue(first != table.indexOf(attributes { set("a", "1") }))
        assertEquals(2, table.all().size)
    }

    @Test
    fun `the caller can reuse its buffer`() {
        val table = SeriesTable()
        val buffer = attributes { set("a", "1") }
        val first = table.indexOf(buffer)
        buffer.clear()
        buffer.set("a", "2")
        table.indexOf(buffer)
        assertEquals(first, table.indexOf(attributes { set("a", "1") }))
    }

    @Test
    fun `every series keeps its index while the table grows`() {
        val table = SeriesTable()
        val indexes = List(1_000) { i -> table.indexOf(attributes { set("id", i.toLong()) }) }
        assertEquals(1_000, indexes.toSet().size)
        assertEquals(indexes, List(1_000) { i -> table.indexOf(attributes { set("id", i.toLong()) }) })
        assertTrue(indexes.all { it < table.indexes })
    }

    @Test
    fun `sets beyond the limit share the overflow series`() {
        val table = SeriesTable(limit = 4)
        val known = List(3) { i -> table.indexOf(attributes { set("id", i.toLong()) }) }
        val beyond = List(5) { i -> table.indexOf(attributes { set("id", 100L + i) }) }
        assertEquals(1, beyond.toSet().size)
        assertTrue(beyond.first() !in known)
        assertEquals(known.first(), table.indexOf(attributes { set("id", 0L) }))
        val all = table.all()
        assertEquals(4, all.size)
        assertEquals("otel.metric.overflow", all.last().attributes.key(0))
    }

    @Test
    fun `the series without attributes exists only after use`() {
        val table = SeriesTable()
        assertEquals(emptyList(), table.all())
        assertEquals(table.unattributed(), table.indexOf(attributes { }))
        assertEquals(
            0,
            table
                .all()
                .single()
                .attributes.size,
        )
    }
}
