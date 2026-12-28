/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.attributes.attributeInto
import io.opentelemetry.kotlin.export.ProtobufReader
import io.opentelemetry.kotlin.tracing.data.SpanEventData
import io.opentelemetry.kotlin.tracing.data.SpanLinkData
import me.qnox.opentelemetry.kotlin.official.SpanContent

/** Reads the attributes, events and links of a span, which the engine keeps as the fields of an OTLP `Span`. */
internal fun decodeSpanContent(data: ByteArray): SpanContent {
    val attributes = mutableMapOf<String, Any>()
    val events = mutableListOf<SpanEventData>()
    val links = mutableListOf<SpanLinkData>()
    ProtobufReader(data, 0, data.size).fields { field, value ->
        when (field) {
            ATTRIBUTE -> value.message().attributeInto(attributes)
            EVENT -> events += decodeEvent(value.message())
            LINK -> links += decodeLink(value.message())
        }
    }
    return SpanContent(attributes, events, links)
}

private fun decodeEvent(event: ProtobufReader): SpanEventData {
    var timestamp = 0L
    var name = ""
    var dropped = 0
    val attributes = mutableMapOf<String, Any>()
    event.fields { field, value ->
        when (field) {
            1 -> timestamp = value.fixed64()
            2 -> name = value.string()
            3 -> value.message().attributeInto(attributes)
            4 -> dropped = value.varint().toInt()
        }
    }
    return DecodedEvent(name, timestamp, attributes, dropped)
}

private fun decodeLink(link: ProtobufReader): SpanLinkData {
    var traceId = NO_BYTES
    var spanId = NO_BYTES
    var state = ""
    var flags = 0
    var dropped = 0
    val attributes = mutableMapOf<String, Any>()
    link.fields { field, value ->
        when (field) {
            1 -> traceId = value.bytes()
            2 -> spanId = value.bytes()
            3 -> state = value.string()
            4 -> value.message().attributeInto(attributes)
            5 -> dropped = value.varint().toInt()
            6 -> flags = value.fixed32()
        }
    }
    val target = SpanContext.create(traceId, spanId) {
        isSampled = flags and SAMPLED != 0
        isRandom = flags and RANDOM_TRACE_ID != 0
        isRemote = flags and REMOTE != 0
        if (state.isNotEmpty()) {
            traceState {
                state.split(',').forEach { put(it.substringBefore('='), it.substringAfter('=')) }
            }
        }
    }
    return DecodedLink(target, attributes, dropped)
}

private class DecodedEvent(
    override val name: String,
    override val timestamp: Long,
    override val attributes: Map<String, Any>,
    override val droppedAttributesCount: Int,
) : SpanEventData

private class DecodedLink(
    override val spanContext: SpanContext,
    override val attributes: Map<String, Any>,
    override val droppedAttributesCount: Int,
) : SpanLinkData

private val NO_BYTES = ByteArray(0)

// Fields of a Span
private const val ATTRIBUTE = 9
private const val EVENT = 11
private const val LINK = 13

// Flags of a Link
private const val SAMPLED = 1
private const val RANDOM_TRACE_ID = 2
private const val REMOTE = 1 shl 9
