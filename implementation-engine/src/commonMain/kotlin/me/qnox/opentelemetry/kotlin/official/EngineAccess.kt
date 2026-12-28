/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.attributes.AnyValue
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.init.ExportConfigDsl
import io.opentelemetry.kotlin.metrics.DoubleGauge
import io.opentelemetry.kotlin.metrics.DoubleUpDownCounter
import io.opentelemetry.kotlin.metrics.LongGauge
import io.opentelemetry.kotlin.metrics.LongUpDownCounter
import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.resource.Resource
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanCreationAction
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.Tracer
import io.opentelemetry.kotlin.tracing.data.SpanEventData
import io.opentelemetry.kotlin.tracing.data.SpanLinkData
import io.opentelemetry.kotlin.tracing.export.SpanProcessor
import me.qnox.opentelemetry.kotlin.spi.AttributeSink
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.SpanEngine
import me.qnox.opentelemetry.kotlin.spi.SpanKeeper
import me.qnox.opentelemetry.kotlin.spi.SpanRecord
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi
import kotlin.time.Duration

// What the `implementation` module and the extensions of this one need to know about each other.

/** A [Meter] that records into an engine, so that the extensions can add instruments to it. */
@TelemetryEngineApi
public interface EngineMeter {
    /** The engine for an instrument called [instrument], or one that records nothing if the name is not allowed. */
    public fun engineFor(instrument: String): MetricEngine

    /** Gets the errors of code that the program passed to an instrument. */
    public val errors: SdkErrorHandler
}

/** Makes the official instruments that are not observable. The names are not checked. */
@TelemetryEngineApi
public class EngineInstruments(
    private val engine: MetricEngine,
    private val errors: SdkErrorHandler,
) {
    public fun createLongGauge(
        name: String,
        unit: String?,
        description: String?,
    ): LongGauge = OfficialLongGauge(engine, errors, name, unit, description)

    public fun createDoubleGauge(
        name: String,
        unit: String?,
        description: String?,
    ): DoubleGauge = OfficialDoubleGauge(engine, errors, name, unit, description)

    public fun createLongUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
    ): LongUpDownCounter = OfficialLongUpDownCounter(engine, errors, name, unit, description)

    public fun createDoubleUpDownCounter(
        name: String,
        unit: String?,
        description: String?,
    ): DoubleUpDownCounter = OfficialDoubleUpDownCounter(engine, errors, name, unit, description)
}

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
    processing: SpanProcessing? = null,
): Tracer = OfficialTracer(this, name, errors, decider, processing)

/** Gives the spans of one tracer to a processor that the program wrote, instead of exporting them. */
@TelemetryEngineApi
public interface SpanProcessing {
    public val processor: SpanProcessor

    /** The engine of the tracer. */
    public val keeper: SpanKeeper
    public val clock: Clock
    public val resource: Resource
    public val scope: InstrumentationScopeInfo
    public val isShutdown: Boolean

    /** Decodes what [SpanKeeper.content] returns. */
    public fun read(data: ByteArray): SpanContent
}

@TelemetryEngineApi
public class SpanContent(
    public val attributes: Map<String, Any>,
    public val events: List<SpanEventData>,
    public val links: List<SpanLinkData>,
) {
    public companion object {
        public val EMPTY: SpanContent = SpanContent(emptyMap(), emptyList(), emptyList())
    }
}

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
    public val hasDroppedLinkAttributes: Boolean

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
