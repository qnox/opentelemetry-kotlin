/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin

import me.qnox.opentelemetry.kotlin.internal.NoopLogEngine
import me.qnox.opentelemetry.kotlin.internal.NoopMetricEngine
import me.qnox.opentelemetry.kotlin.internal.NoopSpanEngine

/** Where everything starts. The application creates one and passes it on: there is no global instance. */
public interface Telemetry {
    public fun meter(
        name: String,
        version: String? = null,
    ): Meter

    public fun tracer(
        name: String,
        version: String? = null,
    ): Tracer

    public fun logger(
        name: String,
        version: String? = null,
    ): Logger

    public companion object {
        /** Records nothing. The default for libraries: `class Pool(telemetry: Telemetry = Telemetry.Noop)`. */
        public val Noop: Telemetry = NoopTelemetry
    }
}

private object NoopTelemetry : Telemetry {
    private val meter = Meter(NoopMetricEngine)
    private val tracer = Tracer(NoopSpanEngine)
    private val logger = Logger(NoopLogEngine)

    override fun meter(
        name: String,
        version: String?,
    ): Meter = meter

    override fun tracer(
        name: String,
        version: String?,
    ): Tracer = tracer

    override fun logger(
        name: String,
        version: String?,
    ): Logger = logger
}
