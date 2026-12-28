/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

import me.qnox.opentelemetry.kotlin.AttributeScope

/** What a [me.qnox.opentelemetry.kotlin.Logger] records into. */
@TelemetryEngineApi
public abstract class LogEngine {
    /** [severityNumber] is 0 when it is not known. */
    public abstract fun isEnabled(severityNumber: Int): Boolean

    /** An empty scope that the caller gives back with [end], or null when the severity is disabled. Scopes nest. */
    public abstract fun begin(severityNumber: Int): AttributeSink?

    public abstract fun end(scope: AttributeScope)

    /**
     * [body] is a value that [AttributeSink.setStructured] takes. [span] is null for a record outside any span.
     * The times are nanoseconds since 1970, [NOW] or [UNKNOWN].
     */
    public abstract fun emit(
        severityNumber: Int,
        body: Any?,
        span: SpanRecord?,
        error: Throwable?,
        attributes: AttributeScope?,
        severityText: String? = null,
        eventName: String? = null,
        epochNanos: Long = NOW,
        observedEpochNanos: Long = NOW,
    )

    public companion object {
        /** Instead of a time: the engine reads its clock. */
        public const val NOW: Long = 0

        /** Instead of a time: the record goes without it. */
        public const val UNKNOWN: Long = -1
    }
}
