/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import me.qnox.opentelemetry.kotlin.sdk.Exporter
import me.qnox.opentelemetry.kotlin.spi.EncodedBatches

/** Null if [exporter] does not take encoded requests. */
internal fun BatchTelemetryConfig.encodedBatches(exporter: Any): EncodedBatches? = (exporter as? Exporter)?.let {
    EncodedBatches(
        exporter = it,
        delay = scheduleDelay,
        exportTimeout = exportTimeout,
        queueSize = maxQueueSize,
        batchSize = maxExportBatchSize,
    )
}
