package io.opentelemetry.kotlin.attributes

import io.opentelemetry.kotlin.error.NoopSdkErrorHandler
import io.opentelemetry.kotlin.init.config.SpanLimitConfig
import io.opentelemetry.kotlin.tracing.FakeSpanContext
import io.opentelemetry.kotlin.tracing.SpanLinkImpl
import io.opentelemetry.kotlin.tracing.startReadWriteSpan
import kotlin.test.Test
import kotlin.test.assertEquals

internal class LazyAttributesHolderTest {

    @Test
    fun `holder without attributes is empty`() {
        val link = SpanLinkImpl(FakeSpanContext.VALID, attributeLimit = 1, attributeValueLengthLimit = 3)
        assertEquals(emptyMap(), link.attributes)
        assertEquals(0, link.droppedAttributesCount)
    }

    @Test
    fun `event applies limits on first write`() {
        val limits = SpanLimitConfig(attributeCountPerEventLimit = 1, attributeValueLengthLimit = 3)
        val span = startReadWriteSpan(limits, NoopSdkErrorHandler)
        span.addEvent("event") {
            setStringAttribute("foo", "truncated")
            setLongAttribute("bar", 2)
        }
        val event = span.events.single()
        assertEquals(mapOf("foo" to "tru"), event.attributes)
        assertEquals(1, event.droppedAttributesCount)
    }

    @Test
    fun `link applies limits on first write`() {
        val link = SpanLinkImpl(FakeSpanContext.VALID, attributeLimit = 2, attributeValueLengthLimit = 2)
        link.setStringListAttribute("foo", listOf("abc", "d"))
        link.setBooleanAttribute("bar", true)
        link.setDoubleAttribute("baz", 1.0)
        assertEquals(mapOf("foo" to listOf("ab", "d"), "bar" to true), link.attributes)
        assertEquals(1, link.droppedAttributesCount)
    }
}
