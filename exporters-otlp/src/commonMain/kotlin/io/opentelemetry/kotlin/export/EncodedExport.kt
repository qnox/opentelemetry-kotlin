/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import io.opentelemetry.kotlin.ReportOnce
import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.reportError
import me.qnox.opentelemetry.kotlin.sdk.Batch
import me.qnox.opentelemetry.kotlin.sdk.ExportResult
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.DurationUnit

/** What the engine does with [batch] after this response. */
internal fun OtlpResponse.toExportResult(batch: Batch): ExportResult = when (this) {
    is OtlpResponse.Success, is OtlpResponse.PartialSuccess -> ExportResult.Sent
    is OtlpResponse.UnretryableError -> ExportResult.Rejected
    is OtlpResponse.Unknown -> ExportResult.Retry
    is OtlpResponse.RetryableError -> ExportResult.Retry.also {
        batch.retryAfterSeconds = retryAfterMs?.milliseconds?.toLong(DurationUnit.SECONDS)?.toInt() ?: 0
    }
}

/** Tells a program that set `maxConcurrentRequests` that the engine sends its requests one after another. */
internal class ConcurrencyWarning(
    private val maxConcurrentRequests: Int,
    private val isConfigured: Boolean,
    private val sdkErrorHandler: SdkErrorHandler,
) {
    private val report = ReportOnce()

    fun reportOnce() {
        if (isConfigured && maxConcurrentRequests > 1 && report.tryAcquire()) {
            sdkErrorHandler.reportError(
                SdkError.ApiMisuse(
                    "OtlpHttpExporterConfig",
                    "maxConcurrentRequests = $maxConcurrentRequests has no effect with the SDK's batch processors, " +
                        "which send one request at a time.",
                    SdkErrorSeverity.WARNING,
                )
            )
        }
    }
}
