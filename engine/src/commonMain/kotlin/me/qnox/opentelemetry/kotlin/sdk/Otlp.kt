/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.spi.SpanRecord

/** The library that records. */
internal class Scope(
    val name: String,
    val version: String? = null,
    val schemaUrl: String? = null,
    val attributes: AttributeBuffer = AttributeBuffer(),
) {
    fun isSame(other: Scope): Boolean =
        name == other.name && version == other.version && schemaUrl == other.schemaUrl && attributes.sameAttributes(other.attributes)
}

/** The encoded `Resource` message of a program and its schema URL, which every request starts with. */
internal fun encodeResource(
    attributes: AttributeBuffer,
    schemaUrl: String? = null,
): ByteArray {
    val writer = ProtobufWriter()
    writer.message(RequestFields.RESOURCE) { writer.attributes(RESOURCE_ATTRIBUTES, attributes) }
    schemaUrl?.let { writer.string(RequestFields.SCHEMA_URL, it) }
    return writer.toByteArray()
}

/** The fields that the metrics, traces and logs requests have in common. */
internal object RequestFields {
    const val RESOURCE_GROUP = 1
    const val RESOURCE = 1
    const val SCOPE_GROUP = 2
    const val SCOPE = 1

    /** A metric, a span or a log record. */
    const val RECORD = 2
    const val SCHEMA_URL = 3
}

private const val RESOURCE_ATTRIBUTES = 1

/** A whole request with the already encoded [records] of one scope. */
internal fun ProtobufWriter.request(
    resource: ByteArray,
    scope: Scope,
    records: ProtobufWriter,
) {
    message(RequestFields.RESOURCE_GROUP) {
        raw(resource)
        message(RequestFields.SCOPE_GROUP) {
            scope(scope)
            raw(records.buffer, records.size)
            scope.schemaUrl?.let { string(RequestFields.SCHEMA_URL, it) }
        }
    }
}

internal fun ProtobufWriter.scope(scope: Scope) {
    message(RequestFields.SCOPE) {
        string(1, scope.name)
        scope.version?.let { string(2, it) }
        attributes(3, scope.attributes)
    }
}

internal fun ProtobufWriter.attributes(
    field: Int,
    attributes: AttributeBuffer,
) {
    for (i in 0 until attributes.size) {
        val key = attributes.key(i)
        when (attributes.kind(i)) {
            AttributeKind.STRING -> attribute(field, key, attributes.string(i))
            AttributeKind.BOOLEAN -> attribute(field, key, attributes.bits(i) != 0L)
            AttributeKind.LONG -> attribute(field, key, attributes.bits(i))
            AttributeKind.DOUBLE -> attribute(field, key, Double.fromBits(attributes.bits(i)))
            AttributeKind.STRUCTURE -> encodedAttribute(field, key, attributes.structure(i))
        }
    }
}

/** The parts of an `AnyValue` message. */
internal object AnyValueFields {
    const val STRING = 1
    const val BOOLEAN = 2
    const val LONG = 3
    const val DOUBLE = 4
    const val LIST = 5
    const val MAP = 6
    const val BYTES = 7
}

/** The parts of a `Span` message. Times are nanoseconds since 1970. */
internal object SpanFields {
    const val TRACE_STATE = 3
    const val ATTRIBUTES = 9
    const val DROPPED_ATTRIBUTES = 10
    const val EVENTS = 11
    const val DROPPED_EVENTS = 12
    const val LINKS = 13
    const val DROPPED_LINKS = 14
    const val FLAGS = 16
    const val TYPE = 17

    fun identity(
        writer: ProtobufWriter,
        traceHigh: Long,
        traceLow: Long,
        spanId: Long,
        parentSpanId: Long,
    ) {
        writer.id(1, traceHigh, traceLow)
        writer.id(2, spanId)
        if (parentSpanId != 0L) writer.id(4, parentSpanId)
    }

    fun description(
        writer: ProtobufWriter,
        name: String,
        kind: Int,
        start: Long,
        end: Long,
    ) {
        writer.string(5, name)
        writer.varint(6, kind.toLong())
        writer.fixed64(7, start)
        writer.fixed64(8, end)
    }

    fun event(
        writer: ProtobufWriter,
        time: Long,
        name: String,
        attributes: AttributeBuffer?,
    ) {
        writer.message(EVENTS) {
            writer.fixed64(1, time)
            writer.string(2, name)
            if (attributes != null) {
                writer.attributes(3, attributes)
                writer.count(4, attributes.dropped)
            }
        }
    }

    fun link(
        writer: ProtobufWriter,
        target: SpanRecord,
        attributes: AttributeBuffer?,
    ) {
        writer.message(LINKS) {
            writer.id(1, target.traceHigh, target.traceLow)
            writer.id(2, target.id)
            target.traceStateHeader?.let { writer.string(3, it) }
            if (attributes != null) {
                writer.attributes(4, attributes)
                writer.count(5, attributes.dropped)
            }
            writer.fixed32(6, target.linkFlags())
        }
    }

    fun status(
        writer: ProtobufWriter,
        code: Int,
        message: String?,
    ) {
        writer.message(15) {
            if (message != null) writer.string(2, message)
            writer.varint(3, code.toLong())
        }
    }
}

/** The bits that say whether a parent is remote do the same for the target of a link. An invalid target has none. */
private fun SpanRecord.linkFlags(): Int {
    if (id == 0L) return flags and SpanRecord.TRACE_FLAGS
    return flags and SpanRecord.TRACE_FLAGS or SpanRecord.HAS_PARENT or if (isRemote) SpanRecord.PARENT_IS_REMOTE else 0
}

/** Nothing for 0, as for any number in Protobuf. */
internal fun ProtobufWriter.count(
    field: Int,
    value: Int,
) {
    if (value > 0) varint(field, value.toLong())
}

/** The parts of a `LogRecord` message. */
internal object LogFields {
    const val SEVERITY_TEXT = 3
    const val ATTRIBUTES = 6
    const val DROPPED_ATTRIBUTES = 7
    const val EVENT_NAME = 12

    fun description(
        writer: ProtobufWriter,
        time: Long,
        observed: Long,
        severity: Int,
        body: Any?,
    ) {
        if (time > 0) writer.fixed64(1, time)
        writer.fixed64(11, observed)
        if (severity > 0) writer.varint(2, severity.toLong())
        // Strings are by far the most common, and are not cut here.
        if (body != null) writer.message(5) { writer.anyValue(body, Int.MAX_VALUE) }
    }

    fun identity(
        writer: ProtobufWriter,
        traceHigh: Long,
        traceLow: Long,
        spanId: Long,
        flags: Int,
    ) {
        writer.fixed32(8, flags)
        writer.id(9, traceHigh, traceLow)
        writer.id(10, spanId)
    }
}
