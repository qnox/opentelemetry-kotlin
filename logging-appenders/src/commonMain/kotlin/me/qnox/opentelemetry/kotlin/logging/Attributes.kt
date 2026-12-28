/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.logging

import io.opentelemetry.kotlin.attributes.AttributesMutator

/** Numbers and booleans keep their type. Everything else that is not null becomes a string. */
internal fun AttributesMutator.setAttribute(
    key: String,
    value: Any?,
) {
    when (value) {
        null -> Unit
        is Boolean -> setBooleanAttribute(key, value)
        is Long -> setLongAttribute(key, value)
        is Int, is Short, is Byte -> setInteger(key, (value as Number).toDouble())
        is Double, is Float -> setDoubleAttribute(key, (value as Number).toDouble())
        else -> setStringAttribute(key, value.toString())
    }
}

/** On JS, each number that is not a [Long] is an [Int], also one with a fraction. */
private fun AttributesMutator.setInteger(
    key: String,
    value: Double,
) {
    val rounded = value.toLong()
    if (rounded.toDouble() == value) setLongAttribute(key, rounded) else setDoubleAttribute(key, value)
}
