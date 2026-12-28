/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit

/** What the engine does with [batch] after this response. */
internal fun OtlpResponse.toExportResult(batch: Batch): ExportResult = when (this) {
    is OtlpResponse.Success, is OtlpResponse.PartialSuccess -> ExportResult.Sent
    is OtlpResponse.UnretryableError -> ExportResult.Rejected
    is OtlpResponse.Unknown -> ExportResult.Retry
    is OtlpResponse.RetryableError -> {
        batch.retryAfterSeconds = retryAfterMs?.milliseconds?.toLong(DurationUnit.SECONDS)?.toInt() ?: 0
        ExportResult.Retry
    }
}
