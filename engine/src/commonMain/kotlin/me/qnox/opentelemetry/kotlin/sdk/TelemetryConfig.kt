/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.AttributeScope
import me.qnox.opentelemetry.kotlin.Severity
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What a [TelemetrySdk] is built from. Changes after that have no effect. */
public class TelemetryConfig internal constructor() {
    internal val resource = AttributeBuffer()
    internal var resourceSchemaUrl: String? = null
        private set
    internal val exporters = mutableListOf<Exporter>()
    internal val metricReaders = mutableListOf<MetricReader>()

    /** Adds attributes of the program that produces the telemetry. [schemaUrl] describes them. */
    public fun resource(
        schemaUrl: String? = null,
        attributes: AttributeScope.() -> Unit,
    ) {
        schemaUrl?.let { resourceSchemaUrl = it }
        resource.attributes()
    }

    public var sampler: Sampler = Sampler.ParentBased(Sampler.AlwaysOn)

    /** Log records below this are not built. */
    public var minimumSeverity: Severity = Severity.Info

    public var metricInterval: Duration = 60.seconds

    /** How long spans and logs wait for others to share a request with. */
    public var batchDelay: Duration = 5.seconds

    public val limits: Limits = Limits()

    /** Adds a destination for the encoded batches. Every batch goes to all of them, one after the other. */
    public fun export(exporter: Exporter) {
        exporters += exporter
    }

    /** Adds a destination for metrics only, with an interval of its own. */
    public fun exportMetrics(
        interval: Duration,
        exporter: Exporter,
    ) {
        metricReaders += MetricReader(interval, exporter)
    }

    /** Counts what this SDK loses in the metrics of [sdk], for an SDK that exports no metrics itself. */
    @TelemetryEngineApi
    public fun reportLossesTo(sdk: TelemetrySdk) {
        lossesTo = sdk as SdkTelemetry
    }

    internal var lossesTo: SdkTelemetry? = null
        private set

    /** The source of timestamps, for tests. */
    public var clock: Clock = Clock.System

    /** Measures intervals. */
    internal var ticks: Clock = Clock { monotonicNanos() }
    internal var backoff: Backoff = Backoff()
}

/** A destination that [TelemetryConfig.exportMetrics] added. */
internal class MetricReader(
    val interval: Duration,
    val exporter: Exporter,
)

/** Bounds on the memory that recording uses. What goes beyond is counted in the SDK's own metrics. */
public class Limits internal constructor() {
    /** Series of one instrument. Later ones share a series with the attribute `otel.metric.overflow`. */
    public var seriesPerInstrument: Int = SeriesTable.DEFAULT_LIMIT
    public var attributesPerMeasurement: Int = 16
    public var attributesPerSpan: Int = 128
    public var eventsPerSpan: Int = 128
    public var linksPerSpan: Int = 128
    public var attributesPerEvent: Int = 128
    public var attributesPerLink: Int = 128
    public var attributesPerLogRecord: Int = 128

    /** String values with more characters are cut. */
    public var attributeValueLength: Int = Int.MAX_VALUE

    /** Longer stack traces of exceptions are cut. 0 leaves them out. */
    public var stackTraceLength: Int = 16_384

    /**
     * Encoded bytes of spans, and of logs, that wait until they are sent. New ones are dropped beyond that. A signal
     * needs at most about this and one batch. An exporter that cannot send while others can keeps up to half of it.
     */
    public var bufferedBytesPerSignal: Int = ByteBudget.DEFAULT_BYTES

    /** The largest request with spans or logs, unless a single one is larger. */
    public var batchBytes: Int = 512 shl 10

    /** How deep attribute blocks that record can nest. A deeper call records without its attributes. */
    public var nestedRecordings: Int = 8
}

/** The source of timestamps. */
public fun interface Clock {
    /** Nanoseconds since 1970. */
    public fun epochNanos(): Long

    public companion object {
        public val System: Clock = SystemClock
    }
}

private object SystemClock : Clock {
    override fun epochNanos(): Long = systemEpochNanos()
}
