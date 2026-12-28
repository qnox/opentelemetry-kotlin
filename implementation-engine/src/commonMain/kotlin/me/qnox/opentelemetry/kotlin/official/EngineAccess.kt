/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.init.ExportConfigDsl
import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.tracing.SpanContext
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.SpanRecord
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi
import kotlin.time.Duration

// What the `implementation` module and the extensions of this one need to know about each other.

/** A [Meter] that records into an engine, so that the extensions can add instruments to it. */
@TelemetryEngineApi
public interface EngineMeter {
    /** The engine for an instrument called [instrument], or one that records nothing if the name is not allowed. */
    public fun engineFor(instrument: String): MetricEngine
}

/** The official instruments on this engine. The names are not checked. */
@TelemetryEngineApi
public fun MetricEngine.asMeter(): Meter = OfficialMeter(this)

/** Sets attributes of this sink with the official setters. */
@TelemetryEngineApi
public fun AttributeSink.asMutator(): AttributesMutator = attributeView()

/** This value as [AttributeSink.setStructured] takes it. */
@TelemetryEngineApi
public fun AnyValue.toEngineValue(): Any? = content()

/** This context as an engine reads it, or null when it is not valid. */
@TelemetryEngineApi
public fun SpanContext.toSpanRecord(): SpanRecord? = record()

/** A meter provider's configuration that takes exporters. */
@TelemetryEngineApi
public interface MetricExportConfig {
    public fun exportMetrics(
        interval: Duration,
        exporter: ExportConfigDsl.() -> MetricExporter,
    )
}
