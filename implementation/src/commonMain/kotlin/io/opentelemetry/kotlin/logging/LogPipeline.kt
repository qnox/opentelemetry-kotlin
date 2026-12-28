/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.logging

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.attributes.DEFAULT_ATTRIBUTE_LIMIT
import io.opentelemetry.kotlin.attributes.DEFAULT_ATTRIBUTE_VALUE_LENGTH_LIMIT
import io.opentelemetry.kotlin.attributes.fill
import io.opentelemetry.kotlin.behavior.AttributeLimitsBehavior
import io.opentelemetry.kotlin.behavior.limitOrUnset
import io.opentelemetry.kotlin.export.EngineExporter
import io.opentelemetry.kotlin.export.ExportLoop
import io.opentelemetry.kotlin.export.TelemetryCloseable
import io.opentelemetry.kotlin.export.exportTo
import io.opentelemetry.kotlin.init.config.LoggingConfig
import me.qnox.opentelemetry.kotlin.Severity
import me.qnox.opentelemetry.kotlin.sdk.Signal
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.EncodedBatches
import me.qnox.opentelemetry.kotlin.spi.LogEngine
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import kotlin.time.Duration.Companion.days
import me.qnox.opentelemetry.kotlin.sdk.Clock as EngineClock

/**
 * Encodes the log records of one logger provider in the call that emits them, and sends them as the batch processor
 * that [batches] describes would.
 */
internal class LogPipeline private constructor(
    private val sdk: TelemetrySdk,
    exports: ExportLoop,
) : TelemetryCloseable by exports {

    fun engineOf(library: InstrumentationScopeInfo): LogEngine = sdk.engines.logs(
        ScopeDescription(library.name, library.version, library.schemaUrl) { fill(library.attributes) }
    )

    companion object {
        /** [metrics] counts the records that are lost. */
        fun create(
            batches: EncodedBatches,
            config: LoggingConfig,
            clock: Clock,
            limits: AttributeLimitsBehavior,
            metrics: TelemetrySdk?,
        ): LogPipeline {
            val exporter = EngineExporter(checkNotNull(config.processor), batches.exporter::export)
            val sdk = TelemetrySdk {
                resource(config.resource.schemaUrl) { fill(config.resource.attributes) }
                this.clock = EngineClock { clock.now() }
                // Each logger has a minimum of its own.
                minimumSeverity = Severity.Trace
                this.limits.attributesPerLogRecord = limitOrUnset(limits.attributeCountLimit) ?: DEFAULT_ATTRIBUTE_LIMIT
                this.limits.attributeValueLength =
                    limitOrUnset(limits.attributeValueLengthLimit) ?: DEFAULT_ATTRIBUTE_VALUE_LENGTH_LIMIT
                // This SDK gets no metrics, so it need not wake up for them.
                metricInterval = NEVER
                metrics?.let(::reportLossesTo)
                exportTo(exporter, batches, Signal.Logs)
            }
            return LogPipeline(sdk, ExportLoop("Log", sdk, listOf(exporter), config.sdkErrorHandler))
        }

        private val NEVER = 10_000.days
    }
}
