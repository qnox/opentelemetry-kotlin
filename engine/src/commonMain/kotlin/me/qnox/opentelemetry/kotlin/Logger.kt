/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.spi.LogEngine

/** [number] is the severity number of the specification. */
public enum class Severity(
    public val number: Int,
) {
    Trace(1),
    Debug(5),
    Info(9),
    Warn(13),
    Error(17),
    Fatal(21),
}

/** Writes the log records of one library. A record belongs to the span that the call names, or to none. */
public class Logger(
    @PublishedApi internal val engine: LogEngine,
) {
    public fun isEnabled(severity: Severity): Boolean = engine.isEnabled(severity.number)

    public fun log(
        severity: Severity,
        body: String,
        span: Span? = null,
    ) {
        if (isEnabled(severity)) engine.emit(severity.number, body, span, null, null)
    }

    public fun log(
        severity: Severity,
        body: String,
        error: Throwable,
        span: Span? = null,
    ) {
        if (isEnabled(severity)) engine.emit(severity.number, body, span, error, null)
    }

    public inline fun log(
        severity: Severity,
        body: String,
        span: Span? = null,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        val scope = engine.begin(severity.number) ?: return
        try {
            scope.attributes()
            engine.emit(severity.number, body, span, null, scope)
        } finally {
            engine.end(scope)
        }
    }

    /** The body is built only when the severity is enabled. */
    public inline fun log(
        severity: Severity,
        span: Span? = null,
        body: () -> String,
    ) {
        if (isEnabled(severity)) engine.emit(severity.number, body(), span, null, null)
    }

    public fun debug(
        body: String,
        span: Span? = null,
    ) {
        log(Severity.Debug, body, span)
    }

    public inline fun debug(
        body: String,
        span: Span? = null,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        log(Severity.Debug, body, span) { attributes() }
    }

    public fun info(
        body: String,
        span: Span? = null,
    ) {
        log(Severity.Info, body, span)
    }

    public inline fun info(
        body: String,
        span: Span? = null,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        log(Severity.Info, body, span) { attributes() }
    }

    public fun warn(
        body: String,
        span: Span? = null,
    ) {
        log(Severity.Warn, body, span)
    }

    public inline fun warn(
        body: String,
        span: Span? = null,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        log(Severity.Warn, body, span) { attributes() }
    }

    public fun error(
        body: String,
        error: Throwable? = null,
        span: Span? = null,
    ) {
        if (error == null) log(Severity.Error, body, span) else log(Severity.Error, body, error, span)
    }

    public inline fun error(
        body: String,
        span: Span? = null,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        log(Severity.Error, body, span) { attributes() }
    }
}
