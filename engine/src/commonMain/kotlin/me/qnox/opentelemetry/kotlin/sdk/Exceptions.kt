/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import io.opentelemetry.kotlin.exceptionType

/** The attributes that the semantic conventions define for an exception. */
internal fun AttributeBuffer.describe(
    error: Throwable,
    stackTraceLength: Int,
): AttributeBuffer {
    set("exception.type", error.exceptionType() ?: "unknown")
    error.message?.let { set("exception.message", it) }
    if (stackTraceLength > 0) set("exception.stacktrace", error.stackTraceToString().cutTo(stackTraceLength))
    return this
}
