/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.logback

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxy
import ch.qos.logback.core.UnsynchronizedAppenderBase
import ch.qos.logback.core.spi.AppenderAttachable
import io.opentelemetry.kotlin.OpenTelemetry
import io.opentelemetry.kotlin.logging.SeverityNumber
import me.qnox.opentelemetry.kotlin.logging.Loggers
import me.qnox.opentelemetry.kotlin.logging.setAttribute
import org.slf4j.ILoggerFactory
import org.slf4j.LoggerFactory

/**
 * Sends what a program logs through Logback to OpenTelemetry. It is named in `logback.xml`:
 *
 * ```
 * <appender name="OpenTelemetry" class="me.qnox.opentelemetry.kotlin.logback.OpenTelemetryAppender">
 *     <mdcAttributesIncluded>*</mdcAttributesIncluded>
 * </appender>
 * ```
 *
 * and gets the program's OpenTelemetry with [install]. What is logged before is kept, up to
 * [numLogsCapturedBeforeOtelInstall] events, and sent then.
 *
 * The class and its settings are named as in the OpenTelemetry instrumentation for Java, which has more of them. The
 * program must have Logback 1.3 or later as a dependency.
 */
public class OpenTelemetryAppender : UnsynchronizedAppenderBase<ILoggingEvent>() {
    /** The MDC keys to send as attributes: patterns with `*` and `?`, separated by commas. */
    public var mdcAttributesIncluded: String? = null

    /** The MDC keys not to send. Without [mdcAttributesIncluded], all others are sent. */
    public var mdcAttributesExcluded: String? = null

    public var numLogsCapturedBeforeOtelInstall: Int = 1000

    private var included = emptyList<Regex>()
    private var excluded = emptyList<Regex>()

    @Volatile private var loggers: Loggers? = null
    private val waiting = ArrayDeque<ILoggingEvent>()

    override fun start() {
        included = patterns(mdcAttributesIncluded)
        excluded = patterns(mdcAttributesExcluded)
        super.start()
    }

    /** Sends what waits, and from now on everything, to [openTelemetry]. */
    public fun setOpenTelemetry(openTelemetry: OpenTelemetry) {
        val installed = Loggers(openTelemetry.loggerProvider)
        synchronized(waiting) {
            loggers = installed
            waiting.forEach { emit(installed, it) }
            waiting.clear()
        }
    }

    override fun append(event: ILoggingEvent) {
        val installed = loggers ?: synchronized(waiting) { loggers ?: return keep(event) }
        emit(installed, event)
    }

    private fun keep(event: ILoggingEvent) {
        if (waiting.size < numLogsCapturedBeforeOtelInstall) {
            event.prepareForDeferredProcessing()
            waiting += event
        } else {
            addWarn("Dropped a log event, because $numLogsCapturedBeforeOtelInstall wait for OpenTelemetryAppender.install")
        }
    }

    private fun emit(
        loggers: Loggers,
        event: ILoggingEvent,
    ) {
        val pairs = event.keyValuePairs.orEmpty()
        val mdc = if (included.isEmpty() && excluded.isEmpty()) emptyMap() else event.mdcPropertyMap.filterKeys(::isIncluded)
        loggers[event.loggerName].emit(
            body = event.formattedMessage,
            timestamp = event.instant.run { epochSecond * NANOS_PER_SECOND + nano },
            severityNumber = event.level.severity(),
            severityText = event.level.toString(),
            exception = (event.throwableProxy as? ThrowableProxy)?.throwable,
            attributes =
                if (pairs.isEmpty() && mdc.isEmpty()) {
                    null
                } else {
                    {
                        mdc.forEach { (key, value) -> setAttribute(key, value) }
                        pairs.forEach { setAttribute(it.key, it.value) }
                    }
                },
        )
    }

    private fun isIncluded(key: String) = (included.isEmpty() || included.any { it.matches(key) }) && excluded.none { it.matches(key) }

    public companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000L

        /** Gives [openTelemetry] to every [OpenTelemetryAppender] that the Logback configuration names. */
        @JvmStatic
        @JvmOverloads
        public fun install(
            openTelemetry: OpenTelemetry,
            loggerFactory: ILoggerFactory = LoggerFactory.getILoggerFactory(),
        ) {
            (loggerFactory as? LoggerContext)?.loggerList?.forEach { install(openTelemetry, it) }
        }

        private fun install(
            openTelemetry: OpenTelemetry,
            appenders: AppenderAttachable<*>,
        ) {
            for (appender in appenders.iteratorForAppenders()) {
                when (appender) {
                    is OpenTelemetryAppender -> appender.setOpenTelemetry(openTelemetry)
                    is AppenderAttachable<*> -> install(openTelemetry, appender)
                }
            }
        }
    }
}

private fun patterns(list: String?): List<Regex> =
    list
        .orEmpty()
        .split(',')
        .map(String::trim)
        .filter(String::isNotEmpty)
        .map { pattern ->
            pattern
                .map {
                    when (it) {
                        '*' -> ".*"
                        '?' -> "."
                        else -> Regex.escape(it.toString())
                    }
                }.joinToString("")
                .toRegex()
        }

private fun Level.severity() =
    when (toInt()) {
        Level.TRACE_INT -> SeverityNumber.TRACE
        Level.DEBUG_INT -> SeverityNumber.DEBUG
        Level.INFO_INT -> SeverityNumber.INFO
        Level.WARN_INT -> SeverityNumber.WARN
        Level.ERROR_INT -> SeverityNumber.ERROR
        else -> SeverityNumber.UNKNOWN
    }
