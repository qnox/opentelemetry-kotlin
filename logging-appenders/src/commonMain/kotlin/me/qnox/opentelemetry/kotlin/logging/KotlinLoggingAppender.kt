/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.logging

import io.github.oshai.kotlinlogging.Appender
import io.github.oshai.kotlinlogging.KLoggingEvent
import io.github.oshai.kotlinlogging.KotlinLoggingConfiguration
import io.github.oshai.kotlinlogging.Level
import io.opentelemetry.kotlin.logging.LoggerProvider
import io.opentelemetry.kotlin.logging.SeverityNumber
import kotlin.time.Clock

/**
 * Sends what a program logs with kotlin-logging to OpenTelemetry, and also to [next], which is what kotlin-logging used
 * before:
 *
 * ```
 * KotlinLoggingConfiguration.direct.appender = KotlinLoggingAppender(openTelemetry.loggerProvider)
 * ```
 *
 * On the JVM, kotlin-logging writes to SLF4J by default and does not call this. Use `OpenTelemetryAppender` there.
 */
public class KotlinLoggingAppender(
    provider: LoggerProvider,
    private val next: Appender? = KotlinLoggingConfiguration.direct.appender,
) : Appender {
    private val loggers = Loggers(provider)

    override fun log(loggingEvent: KLoggingEvent) {
        next?.log(loggingEvent)
        val payload = loggingEvent.payload
        loggers[loggingEvent.loggerName].emit(
            body = loggingEvent.message,
            // Not that of the event, which on Native does not count from 1970.
            timestamp = Clock.System.now().run { epochSeconds * NANOS_PER_SECOND + nanosecondsOfSecond },
            severityNumber = loggingEvent.level.severity(),
            severityText = loggingEvent.level.name,
            exception = loggingEvent.cause,
            attributes = if (payload.isNullOrEmpty()) null else ({ payload.forEach { (key, value) -> setAttribute(key, value) } }),
        )
    }

    private fun Level.severity() =
        when (this) {
            Level.TRACE -> SeverityNumber.TRACE
            Level.DEBUG -> SeverityNumber.DEBUG
            Level.INFO -> SeverityNumber.INFO
            Level.WARN -> SeverityNumber.WARN
            Level.ERROR -> SeverityNumber.ERROR
            Level.OFF -> SeverityNumber.UNKNOWN
        }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000L
    }
}
