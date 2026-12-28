/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

import me.qnox.opentelemetry.kotlin.AttributeScope

/** The scope that an engine hands out. An engine uses the same few of them again and again. */
@TelemetryEngineApi
public abstract class AttributeSink : AttributeScope {
    /** Belongs to an API that wraps this scope in a type of its own: kept here, the wrapper is created only once. */
    public var view: Any? = null

    /**
     * Sets a value that is a list, a map with string keys, a [ByteArray], a [String], [Boolean], [Long] or [Double],
     * or null. Lists and maps hold the same kinds of values. The value is copied.
     */
    public abstract fun setStructured(
        key: String,
        value: Any?,
    )
}
