/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.logging

import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.logging.LoggerProvider
import kotlin.concurrent.Volatile

/** Finds the logger of a name without the lock of the provider. */
internal class Loggers(
    private val provider: LoggerProvider,
) {
    @Volatile private var known = emptyMap<String, Logger>()

    operator fun get(name: String): Logger =
        known[name]
            // Two threads can lose one another's entry. Then the provider finds the logger again.
            ?: provider.getLogger(name).also { known = known + (name to it) }
}
