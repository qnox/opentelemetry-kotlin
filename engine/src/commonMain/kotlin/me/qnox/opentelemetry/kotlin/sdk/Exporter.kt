/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

public enum class Signal { Metrics, Traces, Logs }

/** One encoded OTLP request, the first [length] of [bytes]. It is only valid during the call that receives it. */
public class Batch internal constructor(
    public val signal: Signal,
    internal val request: ProtobufWriter = ProtobufWriter(),
) {

    public val bytes: ByteArray get() = request.buffer

    public val length: Int get() = request.size

    /** The number of spans or log records. 0 for metrics. */
    public var items: Int = 0
        internal set

    /** An exporter sets this before it returns [ExportResult.Retry], when the server said how long to wait. */
    public var retryAfterSeconds: Int = 0
}

public enum class ExportResult {
    Sent,

    /** The same batch can succeed later. */
    Retry,

    /** The batch will never succeed. It is dropped and counted. */
    Rejected,
}

/**
 * A destination for encoded batches. It belongs to one [TelemetrySdk], which waits for the answer, so it must end by
 * itself when the server does not answer. An exception counts as [ExportResult.Retry].
 */
public fun interface Exporter {
    /**
     * The number of batches of spans or log records that this exporter takes at the same time. With more than one, the
     * SDK calls it from coroutines of their own, and a server can get the batches in another order.
     */
    public val maxConcurrentBatches: Int get() = 1

    public suspend fun export(batch: Batch): ExportResult
}
