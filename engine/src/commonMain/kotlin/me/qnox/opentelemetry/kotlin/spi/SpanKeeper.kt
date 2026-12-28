/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.spi

/** What a [SpanEngine] also does for spans that the program reads, and that something else exports. */
@TelemetryEngineApi
public interface SpanKeeper {
    /** Ends the span like [SpanEngine.end], but does not export it. The span keeps its data, which stays as it is. */
    public fun close(span: SpanRecord)

    /** Records why the span failed. */
    public fun describe(
        span: SpanRecord,
        failure: Throwable,
    )

    /** The data of the span in an array of just its size that nothing changes, or null if there is none. */
    public fun content(span: SpanRecord): ByteArray?

    /** Keeps other threads from changing [span] until [unlock]. The caller must not call the engine meanwhile. */
    public fun lock(span: SpanRecord)

    public fun unlock(span: SpanRecord)

    /** The same object for each call of one thread, and a different one for each thread. */
    public fun currentThread(): Any
}
