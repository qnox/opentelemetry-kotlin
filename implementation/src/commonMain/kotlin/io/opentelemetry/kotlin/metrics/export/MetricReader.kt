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
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.init.config.MetricExport
import io.opentelemetry.kotlin.init.config.MetricsConfig
import io.opentelemetry.kotlin.metrics.data.AggregationTemporality
import io.opentelemetry.kotlin.metrics.instrument.InstrumentKind
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter
import kotlin.concurrent.Volatile
import kotlin.time.Duration

/**
 * Passes collected metrics on to an official exporter. One that takes encoded requests, such as the OTLP exporter, gets
 * them as they are. For any other they are decoded.
 */
internal class MetricReader(
    export: MetricExport,
    private val config: MetricsConfig,
) : Exporter {
    val interval: Duration = export.interval

    private val encoded = export.exporter as? Exporter

    // A composite guards its members against exceptions, timeouts and calls after shutdown.
    private val exporter = ExportConfigDslImpl(config.clock, config.sdkErrorHandler).compositeMetricExporter(export.exporter)

    @Volatile private var hasUnsent = false

    init {
        reportUnsupported(config.sdkErrorHandler)
    }

    override suspend fun export(batch: Batch): ExportResult {
        val result = encoded?.export(batch) ?: exportDecoded(batch)
        hasUnsent = result != ExportResult.Sent
        return result
    }

    /** Not repeated after a failure: metrics are cumulative, so the next collection includes these. */
    private suspend fun exportDecoded(batch: Batch): ExportResult {
        val metrics = decodeMetrics(batch.bytes, batch.length, config.resource)
        return when (exporter.export(metrics)) {
            OperationResultCode.Success -> ExportResult.Sent
            else -> ExportResult.Rejected
        }
    }

    suspend fun forceFlush(): OperationResultCode = resultAfter(exporter.forceFlush())

    suspend fun shutdown(): OperationResultCode = resultAfter(exporter.shutdown())

    private fun resultAfter(result: OperationResultCode): OperationResultCode =
        if (hasUnsent) OperationResultCode.Failure else result

    private fun reportUnsupported(sdkErrorHandler: SdkErrorHandler) {
        val delta = InstrumentKind.entries.filter { exporter.aggregationTemporality(it) == AggregationTemporality.DELTA }
        if (delta.isNotEmpty()) {
            sdkErrorHandler.reportUnsupported("delta temporality, which it asks for with $delta. It gets cumulative values")
        }
        val aggregations = InstrumentKind.entries.associateWith(exporter::defaultAggregation)
            .filter { (kind, aggregation) -> aggregation !in kind.supported() }
        if (aggregations.isNotEmpty()) {
            sdkErrorHandler.reportUnsupported("the aggregations $aggregations. It gets the default ones")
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
}
