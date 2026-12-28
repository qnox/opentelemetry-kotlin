/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.coroutines

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.qnox.opentelemetry.kotlin.sdk.TelemetrySdk
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Exports at the configured intervals, and as soon as a buffer is half full, until the coroutine is cancelled, for
 * example `scope.launch { telemetry.run() }`. It uses [TelemetrySdk.onBufferPressure]. After a cancellation it finishes
 * a request that is on its way and sends what is left, for at most [flushTimeout].
 */
public suspend fun TelemetrySdk.run(flushTimeout: Duration = 5.seconds): Nothing {
    val pressure = Channel<Unit>(Channel.CONFLATED)
    onBufferPressure { pressure.trySend(Unit) }
    // Not a child: a request that is aborted may have arrived, and would be sent a second time.
    val exports = CoroutineScope(currentCoroutineContext() + Job())
    var export: Deferred<Unit>? = null
    try {
        while (true) {
            withTimeoutOrNull(nextExportIn.coerceAtLeast(SHORTEST_PAUSE)) { pressure.receive() }
            export = exports.async { export() }
            export.await()
        }
    } finally {
        withContext(NonCancellable) {
            withTimeoutOrNull(flushTimeout) {
                export?.join()
                flush()
            }
        }
        exports.cancel()
    }
}

private val SHORTEST_PAUSE = 1.milliseconds
