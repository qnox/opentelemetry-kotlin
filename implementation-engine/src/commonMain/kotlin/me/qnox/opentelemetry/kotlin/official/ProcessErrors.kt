/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.guard
import io.opentelemetry.kotlin.error.reportError

/** The error handler of the process, for an SDK that has none of its own. */
internal object ProcessErrors : SdkErrorHandler {
    override fun onError(error: SdkError) = reportToProcess(error)
}

/** Outside of [ProcessErrors], where the same call would mean the extension of [SdkErrorHandler] and never end. */
private fun reportToProcess(error: SdkError) = reportError(error)

/** The official API never throws. An error in the caller's block goes to the error handler instead. */
internal inline fun SdkErrorHandler.callUser(
    /** What failed if [action] throws. */
    what: String,
    action: () -> Unit,
) {
    try {
        action()
    } catch (error: Throwable) {
        guard("$what failed") { throw error }
    }
}

internal fun reportMisuse(
    api: String,
    message: String,
) = ProcessErrors.reportMisuse(api, message)

internal fun SdkErrorHandler.reportMisuse(
    api: String,
    message: String,
) = this.reportError(SdkError.ApiMisuse(api, message, SdkErrorSeverity.WARNING))
