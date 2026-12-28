/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.init.ExportConfigDsl
import io.opentelemetry.kotlin.init.MeterProviderConfigDsl
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Sends all metrics to the exporter that [action] creates, every [interval] and on a flush. Each call adds an exporter,
 * for example `meterProvider { export { otlpHttpMetricExporter() } }`.
 *
 * The official API has no option for this yet.
 */
public fun MeterProviderConfigDsl.export(
    interval: Duration = 60.seconds,
    action: ExportConfigDsl.() -> MetricExporter,
) {
    val config = this as? MetricExportConfig
    if (config == null) {
        reportMisuse("MeterProviderConfigDsl.export", "This OpenTelemetry implementation cannot export metrics")
    } else {
        config.exportMetrics(interval, action)
    }
}
