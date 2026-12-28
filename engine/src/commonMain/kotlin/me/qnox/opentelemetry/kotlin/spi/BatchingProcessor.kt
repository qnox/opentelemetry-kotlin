/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

import me.qnox.opentelemetry.kotlin.sdk.Exporter
import kotlin.time.Duration

/** A processor of another API that does no more than collect batches for an exporter. */
@TelemetryEngineApi
public interface BatchingProcessor {
    /** What an engine needs to do the same with encoded telemetry, or null if the exporter does not take that. */
    public val encodedBatches: EncodedBatches?
}

@TelemetryEngineApi
public class EncodedBatches(
    public val exporter: Exporter,
    public val delay: Duration,
    public val exportTimeout: Duration,
    /** In spans or log records. */
    public val queueSize: Int,
    /** In spans or log records. */
    public val batchSize: Int,
)
