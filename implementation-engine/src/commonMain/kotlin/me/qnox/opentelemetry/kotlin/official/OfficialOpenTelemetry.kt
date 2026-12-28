/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.NoopOpenTelemetry
import io.opentelemetry.kotlin.OpenTelemetry
import io.opentelemetry.kotlin.attributes.AttributesMutator
import io.opentelemetry.kotlin.config.ConfigProvider
import io.opentelemetry.kotlin.logging.Logger
import io.opentelemetry.kotlin.logging.LoggerProvider
import io.opentelemetry.kotlin.metrics.Meter
import io.opentelemetry.kotlin.metrics.MeterProvider
import io.opentelemetry.kotlin.propagation.TextMapPropagator
import io.opentelemetry.kotlin.tracing.Tracer
import io.opentelemetry.kotlin.tracing.TracerProvider
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngines

/**
 * The official OpenTelemetry API, recording into this SDK. Code that uses the official implicit context also needs
 * a storage for it: call `installContextStorage` once at the start of the program.
 */
public fun TelemetrySdk.asOpenTelemetry(
    propagator: TextMapPropagator = TextMapPropagator.composite(TextMapPropagator.w3cTraceContext, TextMapPropagator.w3cBaggage),
): OpenTelemetry = OfficialOpenTelemetry(engines, propagator)

private class OfficialOpenTelemetry(
    private val engines: TelemetryEngines,
    override val propagator: TextMapPropagator,
) : OpenTelemetry,
    TracerProvider,
    LoggerProvider,
    MeterProvider {
    override val tracerProvider: TracerProvider get() = this
    override val loggerProvider: LoggerProvider get() = this
    override val meterProvider: MeterProvider get() = this
    override val configProvider: ConfigProvider get() = NoopOpenTelemetry.configProvider

    override fun getTracer(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?,
    ): Tracer = OfficialTracer(engines.spans(scope(name, version, schemaUrl, attributes)), name)

    override fun getLogger(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?,
    ): Logger = OfficialLogger(engines.logs(scope(name, version, schemaUrl, attributes)))

    override fun getMeter(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?,
    ): Meter = OfficialMeter(engines.metrics(scope(name, version, schemaUrl, attributes)))

    private fun scope(
        name: String,
        version: String?,
        schemaUrl: String?,
        attributes: (AttributesMutator.() -> Unit)?,
    ) = ScopeDescription(name, version, schemaUrl, attributes?.let { block -> { fill(block) } })
}
