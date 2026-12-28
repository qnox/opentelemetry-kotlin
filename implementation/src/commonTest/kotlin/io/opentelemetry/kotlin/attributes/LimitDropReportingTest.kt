package io.opentelemetry.kotlin.attributes

import io.opentelemetry.kotlin.FakeInstrumentationScopeInfo
import io.opentelemetry.kotlin.behavior.AttributeLimitsBehavior
import io.opentelemetry.kotlin.error.FakeSdkErrorHandler
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.init.config.SpanLimitConfig
import io.opentelemetry.kotlin.logging.SeverityNumber
import io.opentelemetry.kotlin.logging.model.LogRecordModel
import io.opentelemetry.kotlin.resource.FakeResource
import io.opentelemetry.kotlin.tracing.FakeSpanContext
import io.opentelemetry.kotlin.tracing.SpanCreationAction
import io.opentelemetry.kotlin.tracing.model.ReadWriteSpan
import io.opentelemetry.kotlin.tracing.startReadWriteSpan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class LimitDropReportingTest {

    private val limits = SpanLimitConfig(
        attributeCountLimit = 1,
        attributeValueLengthLimit = 100,
        linkCountLimit = 1,
        eventCountLimit = 1,
        attributeCountPerEventLimit = 1,
        attributeCountPerLinkLimit = 1,
    )

    private val errorHandler = FakeSdkErrorHandler()

    @Test
    fun testNoReportWithinLimits() {
        val span = createSpan()
        span.setStringAttribute("a", "1")
        span.addEvent("e") { setStringAttribute("a", "1") }
        span.addLink(FakeSpanContext.VALID) { setStringAttribute("a", "1") }

        val log = createLogRecord()
        log.setStringAttribute("a", "1")

        assertTrue(errorHandler.errors.isEmpty())
    }

    @Test
    fun testEachSpanDropKindIsReported() {
        val cases = listOf<Pair<String, ReadWriteSpan.() -> Unit>>(
            "Span.setAttribute" to {
                setStringAttribute("a", "1")
                setStringAttribute("b", "2")
            },
            "Span.addEvent" to {
                addEvent("e1")
                addEvent("e2")
            },
            "Span.addLink" to {
                addLink(FakeSpanContext.VALID)
                addLink(FakeSpanContext.VALID)
            },
            "Span.addEvent" to {
                addEvent("e") {
                    setStringAttribute("a", "1")
                    setStringAttribute("b", "2")
                }
            },
            "Span.addLink" to {
                addLink(FakeSpanContext.VALID) {
                    setStringAttribute("a", "1")
                    setStringAttribute("b", "2")
                }
            },
        )
        cases.forEach { (api, action) ->
            val handler = FakeSdkErrorHandler()
            createSpan(handler).action()

            val error = handler.apiMisuses.single()
            assertEquals(api, error.api)
            assertEquals(SdkErrorSeverity.WARNING, error.severity)
        }
    }

    @Test
    fun testReportedAtMostOncePerSpan() {
        val span = createSpan()
        repeat(3) { span.setStringAttribute("key$it", "value") }
        repeat(3) { span.addEvent("event$it") }
        repeat(3) { span.addLink(FakeSpanContext.VALID) }

        assertEquals("Span.setAttribute", errorHandler.apiMisuses.single().api)
        assertEquals(2, span.droppedAttributesCount)
        assertEquals(2, span.droppedEventsCount)
        assertEquals(2, span.droppedLinksCount)

        val other = createSpan()
        other.addEvent("e1")
        other.addEvent("e2")
        assertEquals(2, errorHandler.apiMisuses.size)
    }

    @Test
    fun testCreationTimeDropsAreReported() {
        val cases = listOf(
            createSpan { repeat(2) { setStringAttribute("key$it", "value") } },
            createSpan { repeat(2) { addLink(FakeSpanContext.VALID) } },
            createSpan { addLink(FakeSpanContext.VALID) { repeat(2) { setStringAttribute("key$it", "value") } } },
        )
        assertEquals(cases.size, errorHandler.apiMisuses.size)
        assertTrue(errorHandler.apiMisuses.all { it.api == "Tracer.startSpan" })
    }

    @Test
    fun testCreationTimeDropSuppressesLaterReports() {
        val span = createSpan { repeat(2) { setStringAttribute("key$it", "value") } }
        span.addEvent("e1")
        span.addEvent("e2")

        assertEquals("Tracer.startSpan", errorHandler.apiMisuses.single().api)
    }

    @Test
    fun testLogRecordAttributeDropReportedOnce() {
        val log = createLogRecord()
        repeat(3) { log.setStringAttribute("key$it", "value") }

        val error = errorHandler.apiMisuses.single()
        assertEquals("LogRecord.setAttribute", error.api)
        assertEquals(SdkErrorSeverity.WARNING, error.severity)
        assertEquals(2, log.droppedAttributesCount)

        createLogRecord().apply {
            setStringAttribute("a", "1")
            setStringAttribute("b", "2")
        }
        assertEquals(2, errorHandler.apiMisuses.size)
    }

    private fun createSpan(
        handler: FakeSdkErrorHandler = errorHandler,
        action: (SpanCreationAction.() -> Unit)? = null,
    ) = startReadWriteSpan(limits, handler, action = action)

    private fun createLogRecord() = LogRecordModel(
        resource = FakeResource(),
        instrumentationScopeInfo = FakeInstrumentationScopeInfo(),
        timestamp = 0L,
        observedTimestamp = 0L,
        body = null,
        eventName = null,
        severityText = null,
        severityNumber = SeverityNumber.INFO,
        spanContext = FakeSpanContext.VALID,
        logRecordLimits = AttributeLimitsBehavior(attributeCountLimit = 1),
        sdkErrorHandler = errorHandler,
    )
}
