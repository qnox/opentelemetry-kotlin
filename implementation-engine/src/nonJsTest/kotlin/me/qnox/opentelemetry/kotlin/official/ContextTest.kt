/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.context.ContextKey
import io.opentelemetry.kotlin.context.createThreadLocalCurrentContextStorage
import io.opentelemetry.kotlin.context.installContextStorage
import io.opentelemetry.kotlin.context.runWithContext
import io.opentelemetry.kotlin.context.uninstallContextStorage
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.setProcessSdkErrorHandler
import io.opentelemetry.kotlin.tracing.Span
import io.opentelemetry.kotlin.tracing.SpanContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ContextTest {
    private val tracer = testTracer()
    private val color = ContextKey.create<String>("color")
    private val size = ContextKey.create<Int>("size")

    @BeforeTest
    fun install() = assertTrue(installContextStorage(ThreadContextStorage))

    @AfterTest
    fun uninstall() = assertTrue(uninstallContextStorage(ThreadContextStorage))

    @Test
    fun `values stay readable when others are set or replaced`() {
        val red = Context.current().set(color, "red")
        val large = red.set(size, 9)
        val blue = large.set(color, "blue")
        assertEquals(listOf("red", null), listOf(red.get(color), red.get(size)))
        assertEquals(listOf<Any?>("blue", 9), listOf(blue.get(color), blue.get(size)))
        assertEquals("red", large.get(color))
        assertNull(blue.set(color, null).get(color))
        assertEquals("red", blue.set(size, 1).set(color, "red").get(color))
    }

    @Test
    fun `an attached context is current until its scope ends`() {
        val outer = Context.current()
        val red = outer.set(color, "red")
        red.runWithContext {
            assertSame(red, Context.current())
            red.set(color, "blue").runWithContext { assertEquals("blue", Context.current().get(color)) }
            assertSame(red, Context.current())
        }
        assertSame(outer, Context.current())
    }

    @Test
    fun `an official context can be attached too`() {
        Context.root().set(color, "red").runWithContext { assertEquals("red", Context.current().get(color)) }
        assertNull(Context.current().get(color))
    }

    @Test
    fun `scopes that end twice or in the wrong order say so`() {
        val errors = mutableListOf<SdkError>()
        setProcessSdkErrorHandler(null)
        assertTrue(setProcessSdkErrorHandler { errors += it })
        try {
            val first = Context.current().set(color, "red").attach()
            val second = Context.current().set(color, "blue").attach()
            assertFalse(first.detach())
            assertFalse(first.detach())
            assertFalse(second.detach())
            assertEquals("red", Context.current().get(color))
            assertTrue(Context.current().attach().detach())
            assertEquals(List(3) { "Scope.detach" }, errors.map { (it as SdkError.ApiMisuse).api })
        } finally {
            setProcessSdkErrorHandler(null)
            // The next test must not see what the wrong order left behind.
            setCurrentThreadContext(null)
        }
    }

    @Test
    fun `a context from a coroutine works with any storage`() {
        assertTrue(uninstallContextStorage(ThreadContextStorage))
        val official = createThreadLocalCurrentContextStorage()
        assertTrue(installContextStorage(official))
        try {
            val element = Context.root().asCoroutineContextElement()
            element.openTelemetryContext.set(color, "red").set(size, 9).runWithContext {
                assertEquals(listOf<Any?>("red", 9), listOf(Context.current().get(color), Context.current().get(size)))
            }
            val wrapped =
                Context
                    .root()
                    .set(color, "red")
                    .asCoroutineContextElement()
                    .openTelemetryContext
            assertEquals(listOf<Any?>("red", 9), wrapped.set(size, 9).let { listOf(it.get(color), it.get(size)) })
        } finally {
            uninstallContextStorage(official)
            installContextStorage(ThreadContextStorage)
        }
    }

    @Test
    fun `the implicit span is the parent of the next one`() {
        val parent = tracer.startSpan("parent")
        Span.storeInContext(Context.current(), parent).runWithContext {
            assertSame(parent, Span.current())
            val child = tracer.startSpan("child")
            assertEquals(parent.spanContext.traceId, child.spanContext.traceId)
            assertEquals(parent.spanContext.spanId, child.parent.spanId)
        }
        assertFalse(tracer.startSpan("other").parent.isValid)
    }

    /** Why coroutines need [withSpan]: two of them take turns on one thread, which has only one current context. */
    @Test
    fun `the implicit context of a thread mixes up coroutines`() =
        runBlocking {
            val seen = mutableMapOf<String, String>()
            coroutineScope {
                for (name in listOf("a", "b")) {
                    launch {
                        val span = tracer.startSpan(name)
                        val scope = Span.storeInContext(Context.current(), span).attach()
                        yield()
                        seen[name] = if (Span.current() === span) "own" else "other"
                        scope.detach()
                        span.end()
                    }
                }
            }
            setCurrentThreadContext(null)
            assertEquals("other", seen["a"])
        }

    @Test
    fun `the span of a coroutine follows it`() =
        runBlocking {
            coroutineScope {
                repeat(20) {
                    launch(Dispatchers.Default) {
                        tracer.withSpan("outer") { outer ->
                            yield()
                            assertSame(outer, currentSpan())
                            withContext(Dispatchers.Default) { assertSame(outer, currentSpan()) }
                            tracer.withSpan("inner") { inner ->
                                yield()
                                assertSame(inner, currentSpan())
                                assertEquals(outer.spanContext.spanId, inner.parent.spanId)
                                coroutineScope { launch { assertSame(inner, currentSpan()) } }
                            }
                            assertSame(outer, currentSpan())
                            tracer.withLeafSpan("leaf") { leaf ->
                                assertEquals(outer.spanContext.spanId, leaf.parent.spanId)
                                assertSame(outer, currentSpan())
                            }
                        }
                        assertFalse(currentSpan().spanContext.isValid)
                    }
                }
            }
        }

    @Test
    fun `a coroutine starts with the context of its thread`() {
        val parent = tracer.startSpan("parent")
        Span.storeInContext(Context.current(), parent).runWithContext {
            runBlocking {
                assertSame(parent, currentSpan())
                tracer.withSpan("child") { assertEquals(parent.spanContext.spanId, it.parent.spanId) }
            }
        }
    }

    @Test
    fun `the span of a block is a context`() =
        runBlocking {
            Context.current().set(color, "red").asCoroutineContextElement().let { red ->
                withContext(red) {
                    tracer.withSpan("outer") { outer ->
                        tracer.withSpan("inner") { inner ->
                            val context = currentContext()
                            assertEquals("red", context.get(color))
                            assertSame(inner, Span.fromContext(context))
                            assertSame(outer, Span.fromContext(Span.storeInContext(context, outer)))
                            assertSame(inner, Span.fromContext(context.set(size, 1)))
                            assertEquals(listOf<Any?>("red", 1), context.set(size, 1).let { listOf(it.get(color), it.get(size)) })
                            context.runWithContext {
                                assertSame(inner, Span.current())
                                assertEquals("red", Context.current().get(color))
                            }
                            assertFalse(Span.current().spanContext.isValid)
                        }
                    }
                }
            }
        }

    @Test
    fun `a block without a name for its span has the outer one`() =
        runBlocking {
            tracer.withSpan("outer") { outer ->
                tracer.withSpan(" ") { inner ->
                    assertFalse(inner.isRecording())
                    assertEquals(outer.spanContext.spanId, currentSpan().spanContext.spanId)
                }
                assertTrue(outer.isRecording())
            }
        }

    @Test
    fun `a span ends with its block`() =
        runBlocking {
            lateinit var span: Span
            assertEquals(
                7,
                tracer.withSpan("a") {
                    span = it
                    assertTrue(it.isRecording())
                    7
                },
            )
            assertFalse(span.isRecording())
            for (suspends in listOf(false, true)) {
                assertFailsWith<IllegalStateException> {
                    tracer.withSpan("b") {
                        span = it
                        if (suspends) yield()
                        error("broken")
                    }
                }
                assertFalse(span.isRecording())
            }
            assertFailsWith<IllegalStateException> { tracer.withLeafSpan("c") { error("broken") } }
            assertNotEquals(SpanContext.invalid.spanId, span.spanContext.spanId)
        }
}
