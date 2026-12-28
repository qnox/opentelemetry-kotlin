package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.InstrumentationScopeInfoImpl
import io.opentelemetry.kotlin.clock.FakeClock
import io.opentelemetry.kotlin.error.NoopSdkErrorHandler
import io.opentelemetry.kotlin.export.MutableShutdownState
import io.opentelemetry.kotlin.factory.FakeIdGenerator
import io.opentelemetry.kotlin.resource.FakeResource
import io.opentelemetry.kotlin.tracing.export.FakeSpanProcessor
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class SpanEndTest {

    private val key = InstrumentationScopeInfoImpl("key", null, null, emptyMap())
    private lateinit var tracer: TracerImpl
    private lateinit var clock: FakeClock
    private lateinit var processor: FakeSpanProcessor

    @BeforeTest
    fun setUp() {
        clock = FakeClock()
        processor = FakeSpanProcessor()
        tracer = TracerImpl(
            clock = clock,
            processor = processor,
            scope = key,
            resource = FakeResource(),
            spanLimitConfig = fakeSpanLimitsConfig,
            idGenerator = FakeIdGenerator(),
            shutdownState = MutableShutdownState(),
            sdkErrorHandler = NoopSdkErrorHandler,
        )
    }

    @Test
    fun testSpanEndWithExplicitTimestamp() {
        val timestamp = 100L
        val span = tracer.startSpan("test")
        span.end(timestamp)
        assertSpanTimestamp(timestamp)
    }

    @Test
    fun testSpanEndWithImplicitTimestamp() {
        val timestamp = 50L
        clock.time = timestamp
        val span = tracer.startSpan("test")
        span.end()
        assertSpanTimestamp(timestamp)
    }

    @Test
    fun testSpanEndWithZeroTimestampUsesClock() {
        val timestamp = 50L
        clock.time = timestamp
        val span = tracer.startSpan("test")
        span.end(0)
        assertSpanTimestamp(timestamp)
    }

    @Test
    fun testSpanEndWithNegativeTimestampUsesClock() {
        val timestamp = 50L
        clock.time = timestamp
        val span = tracer.startSpan("test")
        span.end(-1)
        assertSpanTimestamp(timestamp)
    }

    @Test
    fun testSpanIsRecording() {
        val span = tracer.startSpan("test")
        assertTrue(span.isRecording())
        span.end()
        assertFalse(span.isRecording())
    }

    @Test
    fun testMultipleEndCalls() {
        val span = tracer.startSpan("test")
        assertTrue(span.isRecording())

        val timestamp = 100L
        span.end(timestamp)
        assertFalse(span.isRecording())

        span.end(80)
        assertFalse(span.isRecording())

        span.end()
        assertFalse(span.isRecording())

        assertSpanTimestamp(timestamp)
    }

    @Test
    fun testSpanProcessorContainingEndCall() {
        var startCallCount = 0
        var endCallCount = 0

        processor.startAction = { rwSpan, _ ->
            startCallCount++
            assertTrue(rwSpan.isRecording())
            rwSpan.end()
        }
        processor.endAction = { rSpan ->
            endCallCount++
            assertTrue(rSpan.isEnded)
        }

        val span = tracer.startSpan("test")
        assertFalse(span.isRecording())
        span.end()
        assertFalse(span.isRecording())

        assertEquals(1, startCallCount)
        assertEquals(1, endCallCount)
        assertSpanTimestamp(clock.now())
    }

    @Test
    fun testOnEndReceivesImmutableSnapshot() {
        tracer.startSpan("test") {
            setStringAttribute("key", "value")
        }.end()

        val endedSpan = processor.endCalls.single()

        // already a snapshot
        assertSame(endedSpan, endedSpan.toSpanData())

        // the span that the callbacks got cannot change it any more
        processor.endingCalls.single().apply {
            setName("changed")
            setStringAttribute("key", "changed")
            setStringAttribute("other", "value")
            setStatus(StatusData.Error("changed"))
            addEvent("changed")
            addLink(FakeSpanContext.VALID)
        }
        assertEquals("test", endedSpan.name)
        assertEquals(mapOf("key" to "value"), endedSpan.attributes)
        assertEquals(StatusData.Unset, endedSpan.status)
        assertTrue(endedSpan.events.isEmpty())
        assertTrue(endedSpan.links.isEmpty())
    }

    @Test
    fun testOnEndSnapshotCapturesOnEndingChanges() {
        processor.endingAction = { rwSpan ->
            rwSpan.setName("renamed")
            rwSpan.setStringAttribute("key", "value")
        }

        tracer.startSpan("test").end()

        with(processor.endCalls.single()) {
            assertEquals("renamed", name)
            assertEquals(mapOf("key" to "value"), attributes)
        }
    }

    @Test
    fun testOnEndNotInvokedWhenNotRequired() {
        processor.endRequired = false

        tracer.startSpan("test").end()

        assertTrue(processor.endCalls.isEmpty())
    }

    private fun assertSpanTimestamp(timestamp: Long) {
        val readableSpan = processor.startCalls.single()
        assertEquals(timestamp, readableSpan.endTimestamp)

        val endedSpan = processor.endCalls.single()
        assertEquals(timestamp, endedSpan.endTimestamp)
    }
}
