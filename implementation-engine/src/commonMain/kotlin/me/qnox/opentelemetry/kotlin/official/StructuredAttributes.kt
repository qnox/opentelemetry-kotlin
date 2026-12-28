/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import me.qnox.opentelemetry.kotlin.spi.AttributeSink

/** Turns the setters of the official API into three kinds of calls. */
internal interface StructuredAttributes : AttributesMutator {
    /** For what [AttributeSink.setStructured] takes. */
    fun setStructured(
        key: String,
        value: Any?,
    )

    override fun setBooleanListAttribute(
        key: String,
        value: List<Boolean>,
    ) = setStructured(key, value)

    override fun setStringListAttribute(
        key: String,
        value: List<String>,
    ) = setStructured(key, value)

    override fun setLongListAttribute(
        key: String,
        value: List<Long>,
    ) = setStructured(key, value)

    override fun setDoubleListAttribute(
        key: String,
        value: List<Double>,
    ) = setStructured(key, value)

    override fun setByteArrayAttribute(
        key: String,
        value: ByteArray,
    ) = setStructured(key, value)

    override fun setAnyValueAttribute(
        key: String,
        value: AnyValue,
    ) = when (value) {
        // The same value as the plain setters, so that a metric series does not depend on the setter.
        is AnyValue.StringValue -> setStringAttribute(key, value.value)
        is AnyValue.BoolValue -> setBooleanAttribute(key, value.value)
        is AnyValue.LongValue -> setLongAttribute(key, value.value)
        is AnyValue.DoubleValue -> setDoubleAttribute(key, value.value)
        else -> setAnyValue(key, value)
    }

    /** Reads the lists and maps in [value], which can be the program's own. */
    fun setAnyValue(
        key: String,
        value: AnyValue,
    ) = setStructured(key, value.content())
}

/** What [AttributeSink.setStructured] takes for this value. */
internal fun AnyValue.content(): Any? =
    when (this) {
        AnyValue.NullValue -> null
        is AnyValue.StringValue -> value
        is AnyValue.BoolValue -> value
        is AnyValue.LongValue -> value
        is AnyValue.DoubleValue -> value
        is AnyValue.BytesValue -> value
        is AnyValue.ListValue -> value.map { it.content() }
        is AnyValue.MapValue -> value.mapValues { it.value.content() }
    }
