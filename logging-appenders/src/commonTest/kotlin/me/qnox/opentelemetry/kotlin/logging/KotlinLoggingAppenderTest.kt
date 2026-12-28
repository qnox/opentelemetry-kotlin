/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.logging

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.DirectLoggerFactory
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.opentelemetry.kotlin.createOpenTelemetry
import io.opentelemetry.kotlin.logging.export.InMemoryLogRecordExporter
import io.opentelemetry.kotlin.logging.export.batchLogRecordProcessor
import io.opentelemetry.kotlin.logging.export.inMemoryLogRecordExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KotlinLoggingAppenderTest {
    private val direct = KotlinLoggingConfiguration.direct
    private val factory = KotlinLoggingConfiguration.loggerFactory
    private val appender = direct.appender
    private val printed = mutableListOf<String?>()
    private lateinit var exporter: InMemoryLogRecordExporter
    private val openTelemetry =
        createOpenTelemetry {
            loggerProvider {
                export { batchLogRecordProcessor(inMemoryLogRecordExporter().also { exporter = it }) }
            }
        }
    private val exported get() = exporter.exportedLogRecords

    @BeforeTest
    fun install() {
        KotlinLoggingConfiguration.loggerFactory = DirectLoggerFactory
        direct.logLevel = Level.TRACE
        direct.appender =
            object : Appender {
                override fun log(loggingEvent: KLoggingEvent) {
                    printed += loggingEvent.message
                }
            }
        direct.appender = KotlinLoggingAppender(openTelemetry.loggerProvider)
    }

    @AfterTest
    fun restore() {
        direct.logLevel = Level.INFO
        direct.appender = appender
        KotlinLoggingConfiguration.loggerFactory = factory
    }

    /** The SDK exports on a dispatcher of its own, so its timeouts must not run on the virtual time of [runTest]. */
    private fun test(body: suspend () -> Unit) = runTest { withContext(Dispatchers.Default) { body() } }

    @Test
    fun `what is logged is exported and still printed`() =
        test {
            val logger = DirectLoggerFactory.logger("shop.Cart")
            logger.trace { "a" }
            logger.debug { "b" }
            logger.info { "c" }
            logger.warn { "d" }
            logger.error(IllegalStateException("broken")) { "e" }
            DirectLoggerFactory.logger("shop.Stock").atInfo {
                message = "f"
                payload = mapOf("count" to 3, "ratio" to 0.5f, "full" to true, "item" to listOf("x"), "none" to null)
            }
            openTelemetry.forceFlush()

            assertEquals(listOf<String?>("a", "b", "c", "d", "e", "f"), printed)
            val logs = exported
            assertEquals(printed.toList<Any?>(), logs.map { it.body })
            assertEquals(listOf(1, 5, 9, 13, 17, 9), logs.map { it.severityNumber?.value })
            assertEquals("ERROR", logs[4].severityText)
            assertEquals("broken", logs[4].attributes["exception.message"])
            // Outside of the JVM, an exporter in the program gets no stack frames.
            assertTrue("IllegalStateException: broken" in logs[4].attributes["exception.stacktrace"] as String)
            assertEquals(listOf("shop.Cart", "shop.Stock"), logs.map { it.instrumentationScopeInfo.name }.distinct())
            assertEquals(mapOf<String, Any?>("count" to 3L, "ratio" to 0.5, "full" to true, "item" to "[x]"), logs[5].attributes)
            assertTrue(logs.all { it.timestamp!! > 1_700_000_000_000_000_000 })
        }
}
