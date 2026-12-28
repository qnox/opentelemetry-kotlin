/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.Telemetry
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi
import me.qnox.opentelemetry.kotlin.spi.TelemetryEngines
import kotlin.time.Duration

/**
 * Records telemetry and exports it. It starts no thread and no coroutine: the application calls [export]
 * whenever [nextExportIn] has passed.
 */
public interface TelemetrySdk : Telemetry {
    /**
     * Sends what is due: metrics at their interval, spans and logs when the batch delay has passed or their
     * buffer is half full. Failures do not throw. They are counted in the SDK's own metrics. Returns at once
     * while another export is running.
     */
    public suspend fun export()

    /** Time until [export] has something to do. */
    public val nextExportIn: Duration

    /**
     * Calls [listener] when the spans or logs that wait for an export fill half of [Limits.bufferedBytesPerSignal],
     * at most once until the next export of that signal. The call comes from the thread that records, so the listener
     * must do no more than wake up the coroutine that exports. A later listener replaces it.
     */
    public fun onBufferPressure(listener: () -> Unit)

    /**
     * Sends everything now, whatever the intervals, unless a server asked to wait longer. Waits for an export that is
     * running. Returns whether every exporter took everything since the last flush.
     */
    public suspend fun flush(): Boolean

    /** Records nothing from now on, and sends what is left. Returns whether every exporter took it. */
    public suspend fun shutdown(): Boolean
}

/** Builds the SDK, for example `TelemetrySdk { resource { set("service.name", "checkout") }; export(otlp) }`. */
public fun TelemetrySdk(
    configure: TelemetryConfig.() -> Unit
): TelemetrySdk = SdkTelemetry(TelemetryConfig().apply(configure))

/** Lets another API, such as the official one, record into this SDK. */
@TelemetryEngineApi
public val TelemetrySdk.engines: TelemetryEngines get() = this as SdkTelemetry
