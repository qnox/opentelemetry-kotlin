/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.tracing.Tracer
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription

/** Records spans that are not exported. */
internal fun testTracer(): Tracer = TelemetrySdk { }.engines.spans(ScopeDescription("test")).asTracer("test", ProcessErrors, null)
