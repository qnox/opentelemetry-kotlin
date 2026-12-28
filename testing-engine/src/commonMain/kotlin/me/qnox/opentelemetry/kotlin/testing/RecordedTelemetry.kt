/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

/**
 * What one instrument reported. [scope] is the name of the meter. Attribute values here and in the other classes are
 * strings, booleans, longs, doubles, byte arrays, lists and maps.
 */
public class RecordedMetric internal constructor(
    public val name: String,
    public val description: String,
    public val unit: String,
    /** False for a gauge, a histogram and a sum that can go down. */
    public val isMonotonic: Boolean,
    public val scope: String,
    public val resource: Map<String, Any?>,
    /** By attributes: a long or a double. Empty for a histogram. */
    public val values: Map<Map<String, Any?>, Number>,
    /** By attributes. Empty for the other instruments. */
    public val histograms: Map<Map<String, Any?>, RecordedHistogram>,
)

/** [buckets] has one count more than there are [boundaries]. */
public data class RecordedHistogram(
    val count: Long,
    val sum: Double,
    val boundaries: List<Double>,
    val buckets: List<Long>,
)

/** [scope] is the name of the logger. The ids are lowercase hex, and empty for a record outside any span. */
public class RecordedLog internal constructor(
    public val body: Any?,
    /** The number of the specification, 0 when it is unknown. */
    public val severityNumber: Int,
    public val severityText: String,
    public val eventName: String,
    /** Nanoseconds since 1970, 0 when it is unknown. */
    public val epochNanos: Long,
    public val traceId: String,
    public val spanId: String,
    public val attributes: Map<String, Any?>,
    public val scope: String,
    public val resource: Map<String, Any?>,
)

/** [scope] is the name of the tracer. The ids are lowercase hex. */
public class RecordedSpan internal constructor(
    public val name: String,
    public val traceId: String,
    public val spanId: String,
    /** Empty for the first span of a trace. */
    public val parentSpanId: String,
    /** The number in OTLP: 1 internal, 2 server, 3 client, 4 producer, 5 consumer. */
    public val kind: Int,
    public val startEpochNanos: Long,
    public val endEpochNanos: Long,
    public val attributes: Map<String, Any?>,
    public val events: List<RecordedEvent>,
    /** The number in OTLP: 0 unset, 1 ok, 2 error. */
    public val status: Int,
    public val statusMessage: String,
    public val scope: String,
    public val resource: Map<String, Any?>,
)

public class RecordedEvent internal constructor(
    public val name: String,
    public val epochNanos: Long,
    public val attributes: Map<String, Any?>,
)
