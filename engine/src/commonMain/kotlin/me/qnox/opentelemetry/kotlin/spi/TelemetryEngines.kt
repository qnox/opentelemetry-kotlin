/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

import me.qnox.opentelemetry.kotlin.internal.NoopLogEngine
import me.qnox.opentelemetry.kotlin.internal.NoopMetricEngine
import me.qnox.opentelemetry.kotlin.internal.NoopSpanEngine

/** Gives another API direct access to what records the telemetry. Equal scopes share an engine. */
@TelemetryEngineApi
public interface TelemetryEngines {
    public fun metrics(scope: ScopeDescription): MetricEngine

    public fun spans(scope: ScopeDescription): SpanEngine

    public fun logs(scope: ScopeDescription): LogEngine
}

/** Record nothing. */
@TelemetryEngineApi
public object NoopTelemetryEngines : TelemetryEngines {
    override fun metrics(scope: ScopeDescription): MetricEngine = NoopMetricEngine

    override fun spans(scope: ScopeDescription): SpanEngine = NoopSpanEngine

    override fun logs(scope: ScopeDescription): LogEngine = NoopLogEngine
}

/** The library that records. */
@TelemetryEngineApi
public class ScopeDescription(
    public val name: String,
    public val version: String? = null,
    public val schemaUrl: String? = null,
    public val attributes: (AttributeSink.() -> Unit)? = null,
)
