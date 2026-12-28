/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoggerTest {
    private val calls = mutableListOf<String>()
    private val log = Logger(RecordingLogEngine(calls))
    private val span = Tracer(RecordingSpanEngine(mutableListOf())).startSpan("a", null)

    @Test
    fun `each severity has a plain form and one with attributes`() {
        log.debug("a")
        log.debug("b", span) { set("k", 1) }
        log.info("c", span)
        log.info("d") { set("k", 1) }
        log.warn("e")
        log.warn("f") { set("k", 1) }
        log.error("g")
        log.error("h", IllegalStateException("broken"), span)
        log.error("i") { set("k", 1) }
        assertEquals(
            listOf(
                "Debug a span=null error=null null",
                "Debug b span=1 error=null {k=1}",
                "end",
                "Info c span=1 error=null null",
                "Info d span=null error=null {k=1}",
                "end",
                "Warn e span=null error=null null",
                "Warn f span=null error=null {k=1}",
                "end",
                "Error g span=null error=null null",
                "Error h span=1 error=broken null",
                "Error i span=null error=null {k=1}",
                "end",
            ),
            calls,
        )
    }

    @Test
    fun `a disabled severity runs no block`() {
        assertFalse(log.isEnabled(Severity.Trace))
        assertTrue(log.isEnabled(Severity.Fatal))
        log.log(Severity.Trace, "a")
        log.log(Severity.Trace, "b", IllegalStateException())
        log.log(Severity.Trace, "c") { error("must not run") }
        log.log(Severity.Trace) { error("must not run") }
        assertEquals(emptyList(), calls)
        log.log(Severity.Fatal) { "built" }
        assertEquals(listOf("Fatal built span=null error=null null"), calls)
    }
}
