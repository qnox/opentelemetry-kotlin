/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import kotlin.coroutines.CoroutineContext

/** Carries an [openTelemetryContext] with a coroutine and its children, on every target. */
public interface OpenTelemetryContextElement : CoroutineContext.Element {
    public val openTelemetryContext: Context

    override val key: CoroutineContext.Key<*> get() = Key

    public companion object Key : CoroutineContext.Key<OpenTelemetryContextElement>
}
