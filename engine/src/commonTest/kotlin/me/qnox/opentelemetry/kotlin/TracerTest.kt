/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TracerTest {
    private val calls = mutableListOf<String>()
    private val tracer = Tracer(RecordingSpanEngine(calls))

    @Test
    fun `spans name their parent and end with their block`() {
        val result =
            tracer.withSpan("root", null) { root ->
                tracer.withSpan("child", root, SpanKind.Client) { child -> child.parentSpanId }
            }
        tracer.withSpan("remote", { if (it == "traceparent") "header" else null }) { }
        tracer.startSpan("open", null).apply {
            end()
            end()
        }
        assertEquals(1, result)
        assertEquals(
            listOf(
                "start root parent=null Internal",
                "start child parent=1 Client",
                "end 2 failure=null",
                "end 1 failure=null",
                "start remote remote=header,null Server",
                "end 3 failure=null",
                "start open parent=null Internal",
                "end 4 failure=null",
            ),
            calls,
        )
    }

    @Test
    fun `a failure ends the span and goes on`() {
        assertFailsWith<IllegalStateException> { tracer.withSpan("root", null) { error("broken") } }
        assertEquals("end 1 failure=broken", calls.last())
    }

    private fun Span.setEverything() {
        set("a", "text")
        set("b", 1)
        set("c", 2L)
        set("d", 0.5)
        set("e", true)
        recordException(IllegalStateException("cause"))
        event("plain")
        event("detailed") { set("k", 1) }
        setStatus(StatusCode.Error, "broken")
    }

    @Test
    fun `a span records what it is given until it ends`() {
        val span = tracer.startSpan("root", null)
        calls.clear()
        span.setEverything()
        val expected =
            listOf(
                "1 a=text",
                "1 b=1",
                "1 c=2",
                "1 d=0.5d",
                "1 e=true",
                "1 exception cause",
                "1 event plain null",
                "1 event detailed {k=1}",
                "end event",
            )
        assertEquals(expected, calls)
        assertEquals(listOf(1L, 2L, 1L, 10L), listOf(span.traceIdHigh, span.traceIdLow, span.spanId, span.startEpochNanos))
        assertFalse(span.isEnded)
        span.end()
        assertTrue(span.isEnded)
        span.setEverything()
        assertEquals(expected + "end 1 failure=null", calls)
    }

    @Test
    fun `a span that is not sampled records nothing`() {
        val span = Tracer(RecordingSpanEngine(calls, sampled = false)).startSpan("root", null)
        calls.clear()
        span.setEverything()
        span.inject { _, _ -> error("no trace") }
        assertEquals(emptyList(), calls)
        assertEquals(StatusCode.Unset, span.statusCode)
    }

    @Test
    fun `an ok status is final and has no description`() {
        val span = tracer.startSpan("root", null)
        span.setStatus(StatusCode.Error, "broken")
        span.setStatus(StatusCode.Unset)
        assertEquals(StatusCode.Error to "broken", span.statusCode to span.statusDescription)
        span.setStatus(StatusCode.Ok, "ignored")
        span.setStatus(StatusCode.Error, "late")
        assertEquals(StatusCode.Ok to "", span.statusCode to span.statusDescription)
    }

    @Test
    fun `a span writes its propagation headers`() {
        val headers = mutableMapOf<String, String>()
        tracer.startSpan("root", null).inject { name, value -> headers[name] = value }
        assertEquals(mapOf("traceparent" to "parent-1"), headers)
        tracer.withSpan("remote", { it }) { span ->
            span.inject { name, value -> headers[name] = value }
            val bytes = ByteArray(2)
            assertEquals(1, span.writeTraceparent(bytes, 1))
            assertContentEquals(byteArrayOf(0, 2), bytes)
        }
        assertEquals(mapOf("traceparent" to "parent-2", "tracestate" to "tracestate"), headers)
    }
}
