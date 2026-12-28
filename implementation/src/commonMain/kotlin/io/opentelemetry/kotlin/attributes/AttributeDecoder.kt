/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.attributes

import io.opentelemetry.kotlin.export.ProtobufReader

/** Adds the attribute in this `KeyValue` message to [attributes]. */
internal fun ProtobufReader.attributeInto(attributes: MutableMap<String, Any>) {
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
