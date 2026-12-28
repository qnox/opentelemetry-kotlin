/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.error.SdkError
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.SdkErrorSeverity
import io.opentelemetry.kotlin.error.reportError

/** The error handler of the process, for an SDK that has none of its own. */
internal object ProcessErrors : SdkErrorHandler {
    override fun onError(error: SdkError) = reportError(error)
}

/** The official API never throws. An error in the caller's block goes to the official error handler instead. */
internal inline fun callUser(
    what: String,
    action: () -> Unit,
) = ProcessErrors.callUser(what, action)

internal inline fun SdkErrorHandler.callUser(
    what: String,
    action: () -> Unit,
) {
    try {
        action()
    } catch (error: Throwable) {
        reportError(SdkError.UserCodeError(error, "The block for $what threw", SdkErrorSeverity.WARNING))
    }
}

internal fun reportMisuse(
    api: String,
    message: String,
) = ProcessErrors.reportMisuse(api, message)

internal fun SdkErrorHandler.reportMisuse(
    api: String,
    message: String,
) = reportError(SdkError.ApiMisuse(api, message, SdkErrorSeverity.WARNING))
