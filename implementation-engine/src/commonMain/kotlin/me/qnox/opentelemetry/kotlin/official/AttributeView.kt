/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.error.SdkErrorHandler
import me.qnox.opentelemetry.kotlin.spi.AttributeSink

/** An engine's scope as the receiver of an official attribute block. */
internal class AttributeView(
    val sink: AttributeSink,
) : StructuredAttributes {
    override fun setStringAttribute(
        key: String,
        value: String,
    ) = sink.set(key, value)

    override fun setLongAttribute(
        key: String,
        value: Long,
    ) = sink.set(key, value)

    override fun setDoubleAttribute(
        key: String,
        value: Double,
    ) = sink.set(key, value)

    override fun setBooleanAttribute(
        key: String,
        value: Boolean,
    ) = sink.set(key, value)

    override fun setStructured(
        key: String,
        value: Any?,
    ) = sink.setStructured(key, value)
}

/** Runs [attributes] on this scope. What they set before they throw is kept. */
internal fun AttributeSink.fill(
    attributes: AttributesMutator.() -> Unit,
    errors: SdkErrorHandler,
    what: String = "Attributes",
) {
    val target = attributeView()
    errors.callUser(what) { target.attributes() }
}

/** The official setters of this scope. */
internal fun AttributeSink.attributeView(): AttributesMutator {
    val known = view as? AttributeView
    return known ?: AttributeView(this).also { view = it }
}
