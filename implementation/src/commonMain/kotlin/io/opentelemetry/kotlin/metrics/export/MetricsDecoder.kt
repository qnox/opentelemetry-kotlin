/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.metrics.export

import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.InstrumentationScopeInfoImpl
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributeValue
import io.opentelemetry.kotlin.metrics.data.AggregationTemporality
import io.opentelemetry.kotlin.metrics.data.Data
import io.opentelemetry.kotlin.metrics.data.DoublePoint
import io.opentelemetry.kotlin.metrics.data.GaugeData
import io.opentelemetry.kotlin.metrics.data.HistogramData
import io.opentelemetry.kotlin.metrics.data.HistogramPoint
import io.opentelemetry.kotlin.metrics.data.LongPoint
import io.opentelemetry.kotlin.metrics.data.MetricData
import io.opentelemetry.kotlin.metrics.data.PointData
import io.opentelemetry.kotlin.metrics.data.SumData
import io.opentelemetry.kotlin.resource.Resource

/**
 * Turns the first [length] of [bytes], an OTLP metrics request that the engine encoded, into the official data classes.
 * The engine writes cumulative sums, gauges and explicit bucket histograms, so nothing else is expected.
 */
internal fun decodeMetrics(bytes: ByteArray, length: Int, resource: Resource): List<MetricData> {
    val metrics = mutableListOf<MetricData>()
    ProtobufReader(bytes, 0, length).fields { resourceField, request ->
        if (resourceField == RESOURCE_METRICS) {
            request.message().fields { scopeField, group ->
                if (scopeField == SCOPE_METRICS) {
                    metrics += decodeScopeMetrics(group.message(), resource)
                }
            }
        }
    }
    return metrics
}

private fun decodeScopeMetrics(group: ProtobufReader, resource: Resource): List<MetricData> {
    var name = ""
    var version: String? = null
    var schemaUrl: String? = null
    val attributes = mutableMapOf<String, Any>()
    val metrics = mutableListOf<ProtobufReader>()
    group.fields { field, value ->
        when (field) {
            SCOPE -> value.message().fields { scopeField, scopeValue ->
                when (scopeField) {
                    1 -> name = scopeValue.string()
                    2 -> version = scopeValue.string()
                    3 -> scopeValue.message().attributeInto(attributes)
                }
            }
            METRIC -> metrics += value.message()
            SCHEMA_URL -> schemaUrl = value.string()
        }
    }
    val scope = InstrumentationScopeInfoImpl(name, version, schemaUrl, attributes)
    return metrics.map { decodeMetric(it, scope, resource) }
}

private fun decodeMetric(metric: ProtobufReader, scope: InstrumentationScopeInfo, resource: Resource): MetricData {
    var name = ""
    var description: String? = null
    var unit: String? = null
    var data: Data<PointData> = LongGauge(emptyList())
    metric.fields { field, value ->
        when (field) {
            1 -> name = value.string()
            2 -> description = value.string()
            3 -> unit = value.string()
            GAUGE -> data = decodeNumbers(value.message(), isGauge = true)
            SUM -> data = decodeNumbers(value.message(), isGauge = false)
            HISTOGRAM -> data = decodeHistogram(value.message())
        }
    }
    return DecodedMetric(resource, scope, name, description, unit, data)
}

private fun decodeNumbers(message: ProtobufReader, isGauge: Boolean): Data<PointData> {
    val longs = mutableListOf<LongPoint>()
    val doubles = mutableListOf<DoublePoint>()
    var isMonotonic = false
    message.fields { field, value ->
        when (field) {
            POINT -> when (val point = decodeNumber(value.message())) {
                is LongPoint -> longs += point
                is DoublePoint -> doubles += point
                else -> Unit
            }
            MONOTONIC -> isMonotonic = value.varint() != 0L
        }
    }
    return when {
        isGauge && doubles.isEmpty() -> LongGauge(longs)
        isGauge -> DoubleGauge(doubles)
        doubles.isEmpty() -> LongSum(longs, isMonotonic)
        else -> DoubleSum(doubles, isMonotonic)
    }
}

private fun decodeNumber(point: ProtobufReader): PointData {
    var start = 0L
    var time = 0L
    var bits = 0L
    var isDouble = false
    val attributes = mutableMapOf<String, Any>()
    point.fields { field, value ->
        when (field) {
            START -> start = value.fixed64()
            TIME -> time = value.fixed64()
            AS_DOUBLE, AS_LONG -> bits = value.fixed64().also { isDouble = field == AS_DOUBLE }
            NUMBER_ATTRIBUTES -> value.message().attributeInto(attributes)
        }
    }
    return if (isDouble) {
        DecodedDouble(start, time, attributes, Double.fromBits(bits))
    } else {
        DecodedLong(start, time, attributes, bits)
    }
}

private fun decodeHistogram(message: ProtobufReader): HistogramData {
    val points = mutableListOf<HistogramPoint>()
    message.fields { field, value ->
        if (field == POINT) {
            points += decodeHistogramPoint(value.message())
        }
    }
    return Histogram(points)
}

private fun decodeHistogramPoint(point: ProtobufReader): HistogramPoint {
    var start = 0L
    var time = 0L
    var count = 0L
    var sum: Double? = null
    var min: Double? = null
    var max: Double? = null
    var counts = emptyList<Long>()
    var boundaries = emptyList<Double>()
    val attributes = mutableMapOf<String, Any>()
    point.fields { field, value ->
        when (field) {
            START -> start = value.fixed64()
            TIME -> time = value.fixed64()
            COUNT -> count = value.fixed64()
            HISTOGRAM_SUM -> sum = Double.fromBits(value.fixed64())
            BUCKETS -> counts = value.message().allFixed64()
            BOUNDS -> boundaries = value.message().allFixed64().map(Double::fromBits)
            HISTOGRAM_ATTRIBUTES -> value.message().attributeInto(attributes)
            MIN -> min = Double.fromBits(value.fixed64())
            MAX -> max = Double.fromBits(value.fixed64())
        }
    }
    return DecodedHistogram(start, time, attributes, count, sum, min, max, boundaries, counts)
}

private fun ProtobufReader.attributeInto(attributes: MutableMap<String, Any>) {
    var key = ""
    var decoded: AnyValue = AnyValue.NullValue
    fields { field, value ->
        when (field) {
            1 -> key = value.string()
            2 -> decoded = value.message().anyValue()
        }
    }
    attributes[key] = decoded.toPublic()
}

private fun ProtobufReader.anyValue(): AnyValue {
    var decoded: AnyValue = AnyValue.NullValue
    fields { field, value ->
        decoded = when (field) {
            1 -> AnyValue.StringValue(value.string())
            2 -> AnyValue.BoolValue(value.varint() != 0L)
            3 -> AnyValue.LongValue(value.varint())
            4 -> AnyValue.DoubleValue(Double.fromBits(value.fixed64()))
            5 -> AnyValue.ListValue(value.message().anyValues())
            6 -> AnyValue.MapValue(value.message().anyValueMap())
            7 -> AnyValue.BytesValue(value.bytes())
            else -> decoded
        }
    }
    return decoded
}

private fun ProtobufReader.anyValues(): List<AnyValue> {
    val values = mutableListOf<AnyValue>()
    fields { _, value -> values += value.message().anyValue() }
    return values
}

private fun ProtobufReader.anyValueMap(): Map<String, AnyValue> {
    val values = mutableMapOf<String, AnyValue>()
    fields { _, entry ->
        var key = ""
        var decoded: AnyValue = AnyValue.NullValue
        entry.message().fields { field, value ->
            when (field) {
                1 -> key = value.string()
                2 -> decoded = value.message().anyValue()
            }
        }
        values[key] = decoded
    }
    return values
}

/** The form that official data classes expose, with plain values and lists where there is a setter for them. */
private fun AnyValue.toPublic(): Any = when (this) {
    is AnyValue.StringValue -> value
    is AnyValue.BoolValue -> value
    is AnyValue.LongValue -> value
    is AnyValue.DoubleValue -> value
    is AnyValue.ListValue -> toPublicList() ?: this
    else -> this
}

/** Null when a list has elements that a plain list of attributes cannot have. */
private fun AnyValue.ListValue.toPublicList(): Any? = value.map { it.toPublic() }
    .takeUnless { list -> list.any { it is AnyValue || it is List<*> } }
    ?.let { AttributeValue.fromPublic(it).toAny() }

private class DecodedMetric(
    override val resource: Resource,
    override val instrumentationScopeInfo: InstrumentationScopeInfo,
    override val name: String,
    override val description: String?,
    override val unit: String?,
    override val data: Data<PointData>,
) : MetricData

private class LongGauge(override val points: List<LongPoint>) : GaugeData.LongGaugeData

private class DoubleGauge(override val points: List<DoublePoint>) : GaugeData.DoubleGaugeData

private class LongSum(
    override val points: List<LongPoint>,
    override val isMonotonic: Boolean,
) : SumData.LongSumData {
    override val aggregationTemporality = AggregationTemporality.CUMULATIVE
}

private class DoubleSum(
    override val points: List<DoublePoint>,
    override val isMonotonic: Boolean,
) : SumData.DoubleSumData {
    override val aggregationTemporality = AggregationTemporality.CUMULATIVE
}

private class Histogram(override val points: List<HistogramPoint>) : HistogramData {
    override val aggregationTemporality = AggregationTemporality.CUMULATIVE
}

private class DecodedLong(
    override val startEpochNanos: Long,
    override val epochNanos: Long,
    override val attributes: Map<String, Any>,
    override val value: Long,
) : LongPoint

private class DecodedDouble(
    override val startEpochNanos: Long,
    override val epochNanos: Long,
    override val attributes: Map<String, Any>,
    override val value: Double,
) : DoublePoint

private class DecodedHistogram(
    override val startEpochNanos: Long,
    override val epochNanos: Long,
    override val attributes: Map<String, Any>,
    override val count: Long,
    override val sum: Double?,
    override val min: Double?,
    override val max: Double?,
    override val boundaries: List<Double>,
    override val counts: List<Long>,
) : HistogramPoint

// ExportMetricsServiceRequest, ResourceMetrics and ScopeMetrics
private const val RESOURCE_METRICS = 1
private const val SCOPE_METRICS = 2
private const val SCOPE = 1
private const val METRIC = 2
private const val SCHEMA_URL = 3

// Metric
private const val GAUGE = 5
private const val SUM = 7
private const val HISTOGRAM = 9

// Gauge, Sum and Histogram
private const val POINT = 1
private const val MONOTONIC = 3

// NumberDataPoint and HistogramDataPoint
private const val START = 2
private const val TIME = 3
private const val AS_DOUBLE = 4
private const val AS_LONG = 6
private const val NUMBER_ATTRIBUTES = 7
private const val COUNT = 4
private const val HISTOGRAM_SUM = 5
private const val BUCKETS = 6
private const val BOUNDS = 7
private const val HISTOGRAM_ATTRIBUTES = 9
private const val MIN = 11
private const val MAX = 12
