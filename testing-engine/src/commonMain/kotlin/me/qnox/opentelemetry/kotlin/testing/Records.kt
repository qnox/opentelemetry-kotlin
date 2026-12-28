/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

internal fun ProtobufReader.log(origin: Origin): RecordedLog {
    var time = 0L
    var severity = 0
    var severityText = ""
    var eventName = ""
    var body: Any? = null
    var traceId = ""
    var spanId = ""
    val attributes = mutableMapOf<String, Any?>()
    forEachField { field ->
        when (field) {
            1 -> time = fixed64()
            2 -> severity = varint().toInt()
            3 -> severityText = string()
            5 -> body = message().value()
            6 -> attributes.put(message())
            9 -> traceId = hex()
            10 -> spanId = hex()
            12 -> eventName = string()
            else -> skip()
        }
    }
    return RecordedLog(
        body,
        severity,
        severityText,
        eventName,
        time,
        traceId,
        spanId,
        attributes,
        origin.scope,
        origin.resource,
    )
}

internal fun ProtobufReader.span(origin: Origin): RecordedSpan {
    val ids = arrayOf("", "", "")
    val times = longArrayOf(0, 0)
    var name = ""
    var kind = 0
    var status = 0 to ""
    val attributes = mutableMapOf<String, Any?>()
    val events = mutableListOf<RecordedEvent>()
    forEachField { field ->
        when (field) {
            1 -> ids[0] = hex()
            2 -> ids[1] = hex()
            4 -> ids[2] = hex()
            5 -> name = string()
            6 -> kind = varint().toInt()
            7 -> times[0] = fixed64()
            8 -> times[1] = fixed64()
            9 -> attributes.put(message())
            11 -> events += message().event()
            15 -> status = message().status()
            else -> skip()
        }
    }
    return RecordedSpan(
        name,
        ids[0],
        ids[1],
        ids[2],
        kind,
        times[0],
        times[1],
        attributes,
        events,
        status.first,
        status.second,
        origin.scope,
        origin.resource,
    )
}

private fun ProtobufReader.event(): RecordedEvent {
    var time = 0L
    var name = ""
    val attributes = mutableMapOf<String, Any?>()
    forEachField { field ->
        when (field) {
            1 -> time = fixed64()
            2 -> name = string()
            3 -> attributes.put(message())
            else -> skip()
        }
    }
    return RecordedEvent(name, time, attributes)
}

private fun ProtobufReader.status(): Pair<Int, String> {
    var code = 0
    var message = ""
    forEachField { field ->
        when (field) {
            2 -> message = string()
            3 -> code = varint().toInt()
            else -> skip()
        }
    }
    return code to message
}
