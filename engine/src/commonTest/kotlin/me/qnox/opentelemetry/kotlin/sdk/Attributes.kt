/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

internal fun attributes(fill: AttributeBuffer.() -> Unit): AttributeBuffer = AttributeBuffer().apply(fill)

internal fun SeriesTable.all(): List<Series> = buildList { this@all.forEach(::add) }
