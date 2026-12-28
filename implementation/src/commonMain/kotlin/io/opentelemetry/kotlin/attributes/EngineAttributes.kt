/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.attributes

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.official.asMutator
import me.qnox.opentelemetry.kotlin.spi.AttributeSink

/** Copies official attributes into a scope of the engine. */
internal fun AttributeScope.fill(attributes: TypedAttributeContainer) {
    val target = (this as AttributeSink).asMutator()
    for ((key, value) in attributes.typedAttributes) value.applyTo(key, target)
}

/** Copies attributes from the form that official data classes expose. */
internal fun AttributeScope.fill(attributes: Map<String, Any>) {
    val target = (this as AttributeSink).asMutator()
    for ((key, value) in attributes) AttributeValue.fromPublic(value).applyTo(key, target)
}

/** Describes [exception] with the attributes that this scope does not have yet. */
internal fun AttributeSink.addExceptionAttributes(exception: Throwable) {
    AbsentAttributes(this).setExceptionAttributes(exception)
}

private class AbsentAttributes(
    private val target: AttributeSink,
) : AttributesMutator by target.asMutator() {
    override fun setStringAttribute(key: String, value: String) {
        if (key !in target) {
            target.set(key, value)
        }
    }
}
