/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.init.ExportConfigDsl
import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanCreationAction
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.Tracer
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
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

/** Counts attributes that did not even get here as dropped too. */
@TelemetryEngineApi
public fun AttributesMutator.addDropped(count: Int) {
    if (this is AttributeView) sink.dropped += count
}

/** This value as [AttributeSink.setStructured] takes it. */
@TelemetryEngineApi
public fun AnyValue.toEngineValue(): Any? = content()

/** This context as an engine reads it, or null when it is not valid. */
@TelemetryEngineApi
public fun SpanContext.toSpanRecord(): SpanRecord? = record()

/** The official tracer on this engine, for the scope [name]. Without a [decider] the engine makes ids and samples. */
@TelemetryEngineApi
public fun SpanEngine.asTracer(
    name: String,
    errors: SdkErrorHandler,
    decider: SpanDecider?,
): Tracer = OfficialTracer(this, name, errors, decider)

/** Decides about new spans for samplers and id generators that a program wrote. */
@TelemetryEngineApi
public fun interface SpanDecider {
    public fun decide(
        name: String,
        context: Context,
        parent: SpanContext,
        kind: SpanKind,
        action: (SpanCreationAction.() -> Unit)?,
    ): SpanDecision
}

@TelemetryEngineApi
public interface SpanDecision {
    /** Of the new span. */
    public val context: SpanContext
    public val isRecorded: Boolean

    /** What did not fit into the span before it started. */
    public val droppedAttributes: Int
    public val droppedLinks: Int

    /** Gives the span the attributes and links that it starts with. */
    public fun describe(span: SpanCreationAction)
}

/** A meter provider's configuration that takes exporters. */
@TelemetryEngineApi
public interface MetricExportConfig {
    public fun exportMetrics(
        interval: Duration,
        exporter: ExportConfigDsl.() -> MetricExporter,
    )
}
