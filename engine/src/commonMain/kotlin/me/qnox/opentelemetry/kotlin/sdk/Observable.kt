/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.DoubleObserver
import me.qnox.opentelemetry.kotlin.LongObserver
import me.qnox.opentelemetry.kotlin.spi.InstrumentKind

/** An instrument whose values [observe] reports at each collection. */
internal class Observable(
    val kind: InstrumentKind,
    val name: String,
    val unit: String?,
    val description: String?,
    val observe: (ObservedPoints) -> Unit,
)

/** Encodes the values that an observer reports straight into [writer]. */
internal class ObservedPoints(
    private val writer: ProtobufWriter,
    private val start: Long,
    private val now: Long,
) : LongObserver,
    DoubleObserver {
    var count = 0
        private set

    override fun observe(value: Long) = point(null) { writer.fixed64(PointFields.AS_LONG, value) }

    override fun observe(
        value: Long,
        attributes: AttributeScope.() -> Unit,
    ) = point(attributes) { writer.fixed64(PointFields.AS_LONG, value) }

    override fun observe(value: Double) = point(null) { writer.double(PointFields.AS_DOUBLE, value) }

    override fun observe(
        value: Double,
        attributes: AttributeScope.() -> Unit,
    ) = point(attributes) { writer.double(PointFields.AS_DOUBLE, value) }

    private inline fun point(
        noinline attributes: (AttributeScope.() -> Unit)?,
        value: () -> Unit,
    ) {
        writer.message(PointFields.POINT) {
            if (attributes != null) {
                threadState().withAttributes {
                    it.attributes()
                    writer.attributes(PointFields.ATTRIBUTES, it)
                }
            }
            writer.fixed64(PointFields.START, start)
            writer.fixed64(PointFields.TIME, now)
            value()
        }
        count++
    }
}

/** The parts of a `NumberDataPoint` message. */
internal object PointFields {
    /** The field of the instrument message that holds its points. */
    const val POINT = 1
    const val START = 2
    const val TIME = 3
    const val AS_DOUBLE = 4
    const val AS_LONG = 6
    const val ATTRIBUTES = 7
}
