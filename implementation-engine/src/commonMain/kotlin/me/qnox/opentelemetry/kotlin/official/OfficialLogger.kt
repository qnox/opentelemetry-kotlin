/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.logging.SeverityNumber
import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.LogEngine

internal class OfficialLogger(
    private val engine: LogEngine,
) : Logger {
    override fun enabled(
        context: Context?,
        severityNumber: SeverityNumber?,
        eventName: String?,
    ): Boolean = engine.isEnabled(severityNumber.number())

    override fun emit(
        body: Any?,
        eventName: String?,
        timestamp: Long,
        observedTimestamp: Long,
        context: Context?,
        severityNumber: SeverityNumber?,
        severityText: String?,
        exception: Throwable?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) {
        val severity = severityNumber.number()
        val scope: AttributeScope?
        if (attributes == null) {
            if (!engine.isEnabled(severity)) return
            scope = null
        } else {
            scope = engine.begin(severity) ?: return
        }
        try {
            if (attributes != null) (scope as AttributeSink).fill(attributes)
            engine.emit(
                severity,
                contentOf(body),
                spanOf(context ?: Context.current()),
                exception,
                scope,
                severityText,
                eventName,
                if (timestamp > 0) timestamp else LogEngine.UNKNOWN,
                maxOf(observedTimestamp, LogEngine.NOW),
            )
        } finally {
            if (scope != null) engine.end(scope)
        }
    }

    private fun contentOf(body: Any?): Any? =
        when (body) {
            null, is String, is Boolean, is Long, is Double -> body
            is AnyValue -> body.content()
            else -> body.toString()
        }

    private fun SeverityNumber?.number(): Int = this?.value ?: 0
}
