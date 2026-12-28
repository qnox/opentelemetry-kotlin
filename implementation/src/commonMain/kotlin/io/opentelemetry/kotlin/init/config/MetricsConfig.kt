// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin.init.config

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.ClockImpl
import io.opentelemetry.kotlin.ThreadSafe
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.metrics.export.MetricExporter
import io.opentelemetry.kotlin.resource.Resource
import kotlin.time.Duration

/**
 * Configuration for the Metrics API.
 */
@ThreadSafe
internal class MetricsConfig(

    /**
     * A resource to append to metrics.
     */
    val resource: Resource,

    /**
     * Handler used to report errors and misuse of the SDK.
     */
    val sdkErrorHandler: SdkErrorHandler,

    /**
     * Where metrics are sent to.
     */
    val exports: List<MetricExport> = emptyList(),

    /**
     * The source of timestamps.
     */
    val clock: Clock = ClockImpl(),
)

/**
 * An exporter that gets all metrics every [interval].
 */
internal class MetricExport(
    val interval: Duration,
    val exporter: MetricExporter,
)
