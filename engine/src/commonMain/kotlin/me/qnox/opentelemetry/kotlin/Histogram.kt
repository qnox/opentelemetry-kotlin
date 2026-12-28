/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.bindAttributes
import me.qnox.opentelemetry.kotlin.spi.withAttributes

/** The distribution of the recorded values. */
public class LongHistogram internal constructor(
    @PublishedApi internal val engine: MetricEngine,
    @PublishedApi internal val id: Int,
) {
    public val isEnabled: Boolean get() = engine.isEnabled(id)

    public fun record(value: Long) {
        engine.recordLong(id, value, null)
    }

    public inline fun record(
        value: Long,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        engine.withAttributes(id, { attributes() }) { engine.recordLong(id, value, it) }
    }

    /** Looks the attributes up once. The result records without any attribute work. */
    public inline fun bind(crossinline attributes: AttributeScope.() -> Unit): BoundLongHistogram =
        BoundLongHistogram(engine, engine.bindAttributes(id) { attributes() })
}

/** A [LongHistogram] with fixed attributes. */
public class BoundLongHistogram
@PublishedApi
internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun record(value: Long) {
        engine.recordBoundLong(series, value)
    }
}

/** The distribution of the recorded values. */
public class DoubleHistogram internal constructor(
    @PublishedApi internal val engine: MetricEngine,
    @PublishedApi internal val id: Int,
) {
    public val isEnabled: Boolean get() = engine.isEnabled(id)

    public fun record(value: Double) {
        engine.recordDouble(id, value, null)
    }

    public inline fun record(
        value: Double,
        crossinline attributes: AttributeScope.() -> Unit,
    ) {
        engine.withAttributes(id, { attributes() }) { engine.recordDouble(id, value, it) }
    }

    /** Looks the attributes up once. The result records without any attribute work. */
    public inline fun bind(crossinline attributes: AttributeScope.() -> Unit): BoundDoubleHistogram =
        BoundDoubleHistogram(engine, engine.bindAttributes(id) { attributes() })
}

/** A [DoubleHistogram] with fixed attributes. */
public class BoundDoubleHistogram
@PublishedApi
internal constructor(
    private val engine: MetricEngine,
    private val series: Long,
) {
    public fun record(value: Double) {
        engine.recordBoundDouble(series, value)
    }
}
