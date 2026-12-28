/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.bindAttributes
import me.qnox.opentelemetry.kotlin.spi.withAttributes

/** A sum that can also shrink. */
public class LongUpDownCounter internal constructor(
    @PublishedApi internal val engine: MetricEngine,
    @PublishedApi internal val id: Int,
) {
    public val isEnabled: Boolean get() = engine.isEnabled(id)

    public fun add(value: Long) {
        engine.recordLong(id, value, null)
    }

    public inline fun add(
        value: Long,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        engine.withAttributes(id, { attributes() }) { engine.recordLong(id, value, it) }
    }

    /** Looks the attributes up once. The result records without any attribute work. */
    public inline fun bind(crossinline attributes: AttributeScope.() -> Unit): BoundLongUpDownCounter =
        BoundLongUpDownCounter(engine, engine.bindAttributes(id) { attributes() })
}

/** A [LongUpDownCounter] with fixed attributes. */
public class BoundLongUpDownCounter
@PublishedApi
internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun add(value: Long) {
        engine.recordBoundLong(series, value)
    }
}

/** A sum that can also shrink. */
public class DoubleUpDownCounter internal constructor(
    @PublishedApi internal val engine: MetricEngine,
    @PublishedApi internal val id: Int,
) {
    public val isEnabled: Boolean get() = engine.isEnabled(id)

    public fun add(value: Double) {
        engine.recordDouble(id, value, null)
    }

    public inline fun add(
        value: Double,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        engine.withAttributes(id, { attributes() }) { engine.recordDouble(id, value, it) }
    }

    /** Looks the attributes up once. The result records without any attribute work. */
    public inline fun bind(crossinline attributes: AttributeScope.() -> Unit): BoundDoubleUpDownCounter =
        BoundDoubleUpDownCounter(engine, engine.bindAttributes(id) { attributes() })
}

/** A [DoubleUpDownCounter] with fixed attributes. */
public class BoundDoubleUpDownCounter
@PublishedApi
internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun add(value: Double) {
        engine.recordBoundDouble(series, value)
    }
}
