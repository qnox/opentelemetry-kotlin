/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

/** Marks what an implementation of this API builds on. Code that only records telemetry has no use for it. */
@RequiresOptIn("Only for implementations of the telemetry API")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS, AnnotationTarget.PROPERTY)
public annotation class TelemetryEngineApi
