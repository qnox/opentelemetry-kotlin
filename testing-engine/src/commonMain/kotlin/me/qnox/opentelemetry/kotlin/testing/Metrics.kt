/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

internal fun ProtobufReader.metric(origin: Origin): RecordedMetric {
    var name = ""
    var description = ""
    var unit = ""
    var isMonotonic = false
    val values = mutableMapOf<Map<String, Any?>, Number>()
    val histograms = mutableMapOf<Map<String, Any?>, RecordedHistogram>()
    forEachField { field ->
        when (field) {
            1 -> name = string()
            2 -> description = string()
            3 -> unit = string()
            // A gauge or a sum.
            5, 7 ->
                message().run {
                    forEachField {
                        when (it) {
                            1 -> message().number(values)
                            3 -> isMonotonic = varint() != 0L
                            else -> skip()
                        }
                    }
                }
            9 -> message().run { forEachField { if (it == 1) message().histogram(histograms) else skip() } }
            else -> skip()
        }
    }
    return RecordedMetric(name, description, unit, isMonotonic, origin.scope, origin.resource, values, histograms)
}

private fun ProtobufReader.number(points: MutableMap<Map<String, Any?>, Number>) {
    val attributes = mutableMapOf<String, Any?>()
    var value: Number = 0L
    forEachField { field ->
        when (field) {
            4 -> value = double()
            6 -> value = fixed64()
            7 -> attributes.put(message())
            else -> skip()
        }
    }
    points[attributes] = value
}

private fun ProtobufReader.histogram(points: MutableMap<Map<String, Any?>, RecordedHistogram>) {
    val attributes = mutableMapOf<String, Any?>()
    var count = 0L
    var sum = 0.0
    var boundaries = emptyList<Double>()
    var buckets = emptyList<Long>()
    forEachField { field ->
        when (field) {
            4 -> count = fixed64()
            5 -> sum = double()
            6 -> buckets = list { fixed64() }
            7 -> boundaries = list { double() }
            9 -> attributes.put(message())
            else -> skip()
        }
    }
    points[attributes] = RecordedHistogram(count, sum, boundaries, buckets)
}
