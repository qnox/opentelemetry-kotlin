/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.sdkGuardOrDefaultSuspend
import io.opentelemetry.kotlin.ioDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import kotlin.time.Duration.Companion.milliseconds

/** Lets [sdk] export in the background until the shutdown, and closes the official exporters after it. */
internal class ExportLoop(
    private val signal: String,
    private val sdk: TelemetrySdk,
    private val exporters: List<EngineExporter>,
    private val sdkErrorHandler: SdkErrorHandler,
) : TelemetryCloseable {
    private val pressure = Channel<Unit>(Channel.CONFLATED)
    private val scope = CoroutineScope(
        SupervisorJob() + ioDispatcher + telemetryExceptionHandler("$signal export", sdkErrorHandler)
    )
    private val exports: Job

    init {
        sdk.onBufferPressure { pressure.trySend(Unit) }
        exports = scope.launch { exportWhenDue() }
    }

    private suspend fun CoroutineScope.exportWhenDue() {
        while (isActive) {
            withTimeoutOrNull(sdk.nextExportIn.coerceAtLeast(SHORTEST_PAUSE)) { pressure.receive() }
            sdkErrorHandler.sdkGuardOrDefaultSuspend(Unit, "$signal export failed") { sdk.export() }
        }
    }

    override suspend fun forceFlush(): OperationResultCode {
        if (!scope.isActive) {
            return OperationResultCode.Success
        }
        return resultOf(sdk.flush(), exporters.map { it.forceFlush() })
    }

    /** Goes on in the background when the caller stops waiting, so that the exporters are always shut down. */
    override suspend fun shutdown(): OperationResultCode {
        val result = scope.async {
            val isSent = sdk.shutdown()
            exports.cancelAndJoin()
            resultOf(isSent, exporters.map { it.shutdown() })
        }
        result.invokeOnCompletion { scope.cancel() }
        return result.await()
    }

    private fun resultOf(isSent: Boolean, results: List<OperationResultCode>): OperationResultCode = when {
        isSent -> results.firstOrNull { it != OperationResultCode.Success } ?: OperationResultCode.Success
        else -> OperationResultCode.Failure
    }

    private companion object {
        val SHORTEST_PAUSE = 1.milliseconds
    }
}
