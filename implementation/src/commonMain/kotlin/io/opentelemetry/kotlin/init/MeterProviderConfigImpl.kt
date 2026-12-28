// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.init

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.ClockImpl
import io.opentelemetry.kotlin.config.dsl.ExportConfigDslImpl
import io.opentelemetry.kotlin.config.dsl.ResourceConfigDslImpl
import io.opentelemetry.kotlin.config.validateOrUseDefault
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.guardOrDefault
import io.opentelemetry.kotlin.init.config.MetricExport
import io.opentelemetry.kotlin.init.config.MetricsConfig
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.resource.Resource
import me.qnox.opentelemetry.kotlin.official.MetricExportConfig
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class MeterProviderConfigImpl(
    private val sdkErrorHandler: SdkErrorHandler,
    private val resourceConfig: ResourceConfigDslImpl = ResourceConfigDslImpl(),
    private val clock: Clock = ClockImpl(),
) : MeterProviderConfigDsl, ResourceConfigDsl by resourceConfig, MetricExportConfig {

    private class ExportAction(
        val interval: Duration,
        val exporter: ExportConfigDsl.() -> MetricExporter,
    )

    private val exportActions = mutableListOf<ExportAction>()

    override fun exportMetrics(interval: Duration, exporter: ExportConfigDsl.() -> MetricExporter) {
        val validInterval = validateOrUseDefault(
            sdkErrorHandler = sdkErrorHandler,
            api = "MeterProviderConfigDsl.export",
            configParameterName = "interval",
            value = interval,
            default = DEFAULT_INTERVAL,
        ) { it.isPositive() }
        exportActions += ExportAction(validInterval, exporter)
    }

    fun generateMetricsConfig(base: Resource): MetricsConfig = MetricsConfig(
        resource = base.merge(resourceConfig.toBehavior().toResource()),
        sdkErrorHandler = sdkErrorHandler,
        exports = exportActions.mapNotNull(::createExport),
        clock = clock,
    )

    private fun createExport(action: ExportAction): MetricExport? =
        sdkErrorHandler.guardOrDefault(null, "Failed to create the metric exporter, metrics are not sent to it") {
            MetricExport(action.interval, action.exporter(ExportConfigDslImpl(clock, sdkErrorHandler)))
        }

    private companion object {
        val DEFAULT_INTERVAL = 60.seconds
    }
}
