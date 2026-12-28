/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

package me.qnox.opentelemetry.kotlin.official.benchmark

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.export.OperationResultCode
import io.opentelemetry.kotlin.logging.data.LogRecordData
import io.opentelemetry.kotlin.logging.export.LogRecordExporter
import io.opentelemetry.kotlin.metrics.data.MetricData
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.tracing.data.SpanData
import io.opentelemetry.kotlin.tracing.export.SpanExporter
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import me.qnox.opentelemetry.kotlin.sdk.Exporter

// These take encoded batches like the OTLP exporters, and send them nowhere.

internal object DroppedSpans : SpanExporter, Exporter {
    override suspend fun export(batch: Batch): ExportResult = ExportResult.Sent

    override suspend fun export(telemetry: List<SpanData>): OperationResultCode = error("The engine sends encoded batches")

    override suspend fun forceFlush(): OperationResultCode = OperationResultCode.Success

    override suspend fun shutdown(): OperationResultCode = OperationResultCode.Success
}

internal object DroppedLogs : LogRecordExporter, Exporter {
    override suspend fun export(batch: Batch): ExportResult = ExportResult.Sent

    override suspend fun export(telemetry: List<LogRecordData>): OperationResultCode = error("The engine sends encoded batches")

    override suspend fun forceFlush(): OperationResultCode = OperationResultCode.Success

    override suspend fun shutdown(): OperationResultCode = OperationResultCode.Success
}

internal object DroppedMetrics : MetricExporter, Exporter {
    override suspend fun export(batch: Batch): ExportResult = ExportResult.Sent

    override suspend fun export(telemetry: List<MetricData>): OperationResultCode = error("The engine sends encoded batches")

    override suspend fun forceFlush(): OperationResultCode = OperationResultCode.Success

    override suspend fun shutdown(): OperationResultCode = OperationResultCode.Success
}
