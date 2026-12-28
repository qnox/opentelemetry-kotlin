/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

/** Receiver of every attribute block. A key set twice keeps its last value. */
public interface AttributeScope {
    public fun set(
        key: String,
        value: String,
    )

    public fun set(
        key: String,
        value: Long,
    )

    public fun set(
        key: String,
        value: Int,
    ) {
        set(key, value.toLong())
    }

    public fun set(
        key: String,
        value: Double,
    )

    public fun set(
        key: String,
        value: Boolean,
    )
}
