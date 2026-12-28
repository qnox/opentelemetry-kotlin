/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

/**
 * The data of one span. The object that callers see as their span extends it, so that a span is a single object
 * whichever API is in front of the engine.
 */
@TelemetryEngineApi
public abstract class SpanRecord(
    public var spanName: String,
    /** The number of the span kind in OTLP. */
    public val kindNumber: Int,
) {
    public var traceHigh: Long = 0
        internal set
    public var traceLow: Long = 0
        internal set

    /** 0 for a span without a trace. */
    public var id: Long = 0
        internal set

    /** 0 for the first span of a trace. */
    public var parentId: Long = 0
        internal set

    /** The `tracestate` header that came with the trace. */
    public var traceStateHeader: String? = null
        internal set
    public var startNanos: Long = 0
        internal set

    /** The trace flags of W3C, and what is known about the parent, with the bits of OTLP and [PARENT_IS_SAMPLED]. */
    public var flags: Int = 0
        internal set
    public val sampled: Boolean get() = flags and SAMPLED != 0

    /** Whether this is a span of another process. */
    public open val isRemote: Boolean get() = false

    /** Whether the span takes data. It stays true after the end. A sampler can ask for this without sampling it. */
    public var recorded: Boolean = false
        internal set
    public var ended: Boolean = false
        internal set

    /** 0 is unset, 1 is ok and 2 is an error, as in OTLP. */
    public var statusNumber: Int = 0
        private set
    public var statusMessage: String? = null
        private set

    /** The kind of operation in the terms of a semantic convention, such as `http.client`. */
    public var spanType: String? = null

    /** Attributes, events and links in a form that only the engine knows. Null until the first one. */
    public var data: ByteArray? = null
        internal set
    public var dataSize: Int = 0
        internal set

    /** What did not fit into the span. */
    public var droppedAttributes: Int = 0
    public var droppedEvents: Int = 0
    public var droppedLinks: Int = 0
    public val hasDropped: Boolean get() = (droppedAttributes or droppedEvents or droppedLinks) != 0

    /** Whether the span still takes data. */
    public val active: Boolean get() = recorded && !ended

    /** Ok is final. An error replaces unset, and only it has a [message]. */
    public fun status(
        number: Int,
        message: String?,
    ) {
        if (!active || number == 0 || statusNumber == OK) return
        statusNumber = number
        statusMessage = if (number == ERROR) message else null
    }

    public companion object {
        public const val OK: Int = 1
        public const val ERROR: Int = 2

        // Bits of the flags
        public const val SAMPLED: Int = 1
        public const val RANDOM_TRACE_ID: Int = 2
        public const val HAS_PARENT: Int = 1 shl 8
        public const val PARENT_IS_REMOTE: Int = 1 shl 9

        /** Not a part of OTLP. */
        public const val PARENT_IS_SAMPLED: Int = 1 shl 16
        internal const val TRACE_FLAGS = 0xff
        internal const val OTLP_FLAGS = 0x3ff
    }
}

/** A span that another process or another implementation made, as the parent or the link of a span. */
@TelemetryEngineApi
public class RemoteSpanRecord(
    traceHigh: Long,
    traceLow: Long,
    id: Long,
    /** Of W3C. */
    traceFlags: Int,
    traceStateHeader: String?,
    override val isRemote: Boolean = true,
) : SpanRecord("", 0) {
    init {
        this.traceHigh = traceHigh
        this.traceLow = traceLow
        this.id = id
        this.traceStateHeader = traceStateHeader
        flags = traceFlags and TRACE_FLAGS
        ended = true
    }
}
