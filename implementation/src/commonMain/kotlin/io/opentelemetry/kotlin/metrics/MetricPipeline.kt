/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.metrics

import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.attributes.fill
import io.opentelemetry.kotlin.export.ExportLoop
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.export.TelemetryCloseable
import io.opentelemetry.kotlin.export.guarded
import io.opentelemetry.kotlin.init.config.MetricsConfig
import io.opentelemetry.kotlin.metrics.export.engineExporter
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.MetricEngine
import me.qnox.opentelemetry.kotlin.spi.ScopeDescription
import kotlin.time.Duration.Companion.days

/** Records the metrics of one meter provider and sends them to its exporters at their intervals. */
internal class MetricPipeline(config: MetricsConfig) : TelemetryCloseable {
    private val exporters = config.exports.map { it.engineExporter(config) }
    val sdk = TelemetrySdk {
        resource(config.resource.schemaUrl) { fill(config.resource.attributes) }
        clock = config.clock.guarded(config.sdkErrorHandler)
        limits.attributesPerMeasurement = ATTRIBUTES_PER_MEASUREMENT
        // This SDK gets no spans or logs, so it need not wake up for them.
        batchDelay = NEVER
        config.exports.zip(exporters) { export, exporter -> exportMetrics(export.interval, exporter) }
    }
    private val exports: ExportLoop? = when {
        exporters.isEmpty() -> null
        else -> ExportLoop("Metric", sdk, exporters, config.sdkErrorHandler)
    }

    fun engineOf(library: InstrumentationScopeInfo): MetricEngine = sdk.engines.metrics(
        ScopeDescription(library.name, library.version, library.schemaUrl) { fill(library.attributes) }
    )

    override suspend fun forceFlush(): OperationResultCode = exports?.forceFlush() ?: OperationResultCode.Success

    override suspend fun shutdown(): OperationResultCode {
        if (exports != null) {
            return exports.shutdown()
        }
        sdk.shutdown()
        return OperationResultCode.Success
    }

    private companion object {
        /** The specification exempts measurements from the attribute limits. This bounds their memory. */
        const val ATTRIBUTES_PER_MEASUREMENT = 128
        val NEVER = 10_000.days
    }
}
