/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.logback

import ch.qos.logback.classic.AsyncAppender
import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.joran.JoranConfigurator
import ch.qos.logback.classic.util.LogbackMDCAdapter
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.logging.data.LogRecordData
import io.opentelemetry.kotlin.logging.export.InMemoryLogRecordExporter
import io.opentelemetry.kotlin.logging.export.batchLogRecordProcessor
import io.opentelemetry.kotlin.logging.export.inMemoryLogRecordExporter
import kotlinx.coroutines.runBlocking
import org.slf4j.helpers.NOPLoggerFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpenTelemetryAppenderTest {
    private lateinit var exporter: InMemoryLogRecordExporter
    private val openTelemetry =
        createOpenTelemetry {
            loggerProvider {
                export { batchLogRecordProcessor(inMemoryLogRecordExporter().also { exporter = it }) }
            }
        }
    private val exported get() = exporter.exportedLogRecords
    private val mdc = LogbackMDCAdapter()
    private val context = LoggerContext().apply { mdcAdapter = mdc }
    private val logger = context.getLogger("shop.Cart").apply { level = Level.TRACE }

    private fun configure(settings: String = "") {
        val xml =
            """
            <configuration>
              <appender name="OTEL" class="${OpenTelemetryAppender::class.java.name}">$settings</appender>
              <root level="TRACE"><appender-ref ref="OTEL"/></root>
            </configuration>
            """
        JoranConfigurator().apply { context = this@OpenTelemetryAppenderTest.context }.doConfigure(xml.byteInputStream())
    }

    private fun recorded(settings: String = ""): List<LogRecordData> {
        configure(settings)
        OpenTelemetryAppender.install(openTelemetry, context)
        logger.trace("a")
        logger.debug("b")
        mdc.put("trace_id", "abc")
        logger.info("c {}", 1)
        logger.atWarn().addKeyValue("count", 3).log("d")
        logger.error("e", IllegalStateException("broken"))
        runBlocking { openTelemetry.forceFlush() }
        return exported
    }

    @Test
    fun `what is logged is exported`() {
        val before = System.currentTimeMillis() * 1_000_000
        val logs = recorded()
        assertEquals(listOf<Any?>("a", "b", "c 1", "d", "e"), logs.map { it.body })
        assertEquals(
            listOf(1 to "TRACE", 5 to "DEBUG", 9 to "INFO", 13 to "WARN", 17 to "ERROR"),
            logs.map {
                it.severityNumber?.value to
                    it.severityText
            },
        )
        assertEquals(listOf("shop.Cart"), logs.map { it.instrumentationScopeInfo.name }.distinct())
        assertEquals(emptyMap(), logs[2].attributes)
        assertEquals(mapOf<String, Any?>("count" to 3L), logs[3].attributes)
        assertEquals("java.lang.IllegalStateException", logs[4].attributes["exception.type"])
        assertTrue("OpenTelemetryAppenderTest" in logs[4].attributes["exception.stacktrace"] as String)
        assertTrue(logs.all { it.timestamp!! in before..System.currentTimeMillis() * 1_000_000 + 1_000_000 })
    }

    @Test
    fun `values of the mdc are exported on request`() {
        val logs = recorded("<mdcAttributesIncluded>trace_*, request.??</mdcAttributesIncluded>")
        assertEquals(emptyMap(), logs[1].attributes)
        assertEquals(mapOf<String, Any?>("trace_id" to "abc", "count" to 3L), logs[3].attributes)
    }

    private fun mdcOf(settings: String): Set<String> {
        mdc.put("request.id", "1")
        mdc.put("requestXid", "2")
        mdc.put("request.long", "3")
        return recorded(settings)[3].attributes.keys - "count"
    }

    @Test
    fun `patterns of included keys match whole keys`() {
        assertEquals(setOf("request.id"), mdcOf("<mdcAttributesIncluded>request.??</mdcAttributesIncluded>"))
    }

    @Test
    fun `excluded keys win over included ones`() {
        val excluded = "<mdcAttributesExcluded>request.*</mdcAttributesExcluded>"
        assertEquals(setOf("requestXid"), mdcOf("<mdcAttributesIncluded>request*</mdcAttributesIncluded>$excluded"))
    }

    @Test
    fun `with excluded keys only all others are exported`() {
        assertEquals(setOf("requestXid", "trace_id"), mdcOf("<mdcAttributesExcluded>request.*</mdcAttributesExcluded>"))
    }

    @Test
    fun `what is logged before the install is exported after it up to a limit`() {
        configure("<numLogsCapturedBeforeOtelInstall>2</numLogsCapturedBeforeOtelInstall>")
        val before = System.currentTimeMillis() * 1_000_000
        repeat(3) { logger.info("early {}", it) }
        val after = System.currentTimeMillis() * 1_000_000 + 1_000_000
        OpenTelemetryAppender.install(openTelemetry, context)
        logger.info("late")
        runBlocking { openTelemetry.forceFlush() }
        assertEquals(listOf<Any?>("early 0", "early 1", "late"), exported.map { it.body })
        assertTrue(exported.take(2).all { it.timestamp!! in before..after })
        assertEquals(1, context.statusManager.copyOfStatusList.count { "Dropped a log event" in it.message })
    }

    @Test
    fun `an appender behind another one is found`() {
        val inner = OpenTelemetryAppender().apply { context = this@OpenTelemetryAppenderTest.context }
        val outer = AsyncAppender().apply { context = this@OpenTelemetryAppenderTest.context }
        inner.start()
        outer.addAppender(inner)
        outer.start()
        context.getLogger("ROOT").addAppender(outer)
        OpenTelemetryAppender.install(openTelemetry, context)
        logger.info("a")
        outer.stop()
        runBlocking { openTelemetry.forceFlush() }
        assertEquals(listOf<Any?>("a"), exported.map { it.body })
    }

    @Test
    fun `without logback nothing is installed`() {
        OpenTelemetryAppender.install(openTelemetry, NOPLoggerFactory())
        assertEquals(emptyList(), exported)
    }
}
