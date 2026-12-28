/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.metrics.export

import io.opentelemetry.kotlin.config.dsl.ExportConfigDslImpl
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.reportError
import io.opentelemetry.kotlin.export.EngineExporter
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.init.config.MetricExport
import io.opentelemetry.kotlin.init.config.MetricsConfig
import io.opentelemetry.kotlin.metrics.data.AggregationTemporality
import io.opentelemetry.kotlin.metrics.instrument.InstrumentKind
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter

/**
 * Passes collected metrics on to the official exporter. One that takes encoded requests, such as the OTLP exporter, gets
 * them as they are. For any other they are decoded.
 */
internal fun MetricExport.engineExporter(config: MetricsConfig): EngineExporter {
    // A composite guards its members against exceptions, timeouts and calls after shutdown.
    val guarded = ExportConfigDslImpl(config.clock, config.sdkErrorHandler).compositeMetricExporter(exporter)
    config.sdkErrorHandler.reportUnsupported(guarded)
    val encoded = exporter as? Exporter
    return EngineExporter(guarded) { batch ->
        encoded?.export(batch) ?: when (guarded.export(decodeMetrics(batch.bytes, batch.length, config.resource))) {
            OperationResultCode.Success -> ExportResult.Sent
            // Not to be repeated: metrics are cumulative, so the next collection includes these.
            else -> ExportResult.Rejected
        }
    }
}

private fun SdkErrorHandler.reportUnsupported(exporter: MetricExporter) {
    val delta = InstrumentKind.entries.filter { exporter.aggregationTemporality(it) == AggregationTemporality.DELTA }
    if (delta.isNotEmpty()) {
        reportUnsupported("delta temporality, which it asks for with $delta. It gets cumulative values")
    }
    val aggregations = InstrumentKind.entries.associateWith(exporter::defaultAggregation)
        .filter { (kind, aggregation) -> aggregation !in kind.supported() }
    if (aggregations.isNotEmpty()) {
        reportUnsupported("the aggregations $aggregations. It gets the default ones")
    }
}

private fun SdkErrorHandler.reportUnsupported(what: String) = reportError(
    SdkError.ApiMisuse(
        api = "MetricExporter",
        message = "This SDK does not support $what.",
        severity = SdkErrorSeverity.WARNING,
    )
)

private fun InstrumentKind.supported(): Set<DefaultAggregation> = setOf(
    DefaultAggregation.DEFAULT,
    when (this) {
        InstrumentKind.HISTOGRAM -> DefaultAggregation.EXPLICIT_BUCKET_HISTOGRAM
        InstrumentKind.GAUGE, InstrumentKind.OBSERVABLE_GAUGE -> DefaultAggregation.LAST_VALUE
        else -> DefaultAggregation.SUM
    },
)
