/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.TraceFlags
import io.opentelemetry.kotlin.tracing.TraceState
import me.qnox.opentelemetry.kotlin.spi.RemoteSpanRecord
import me.qnox.opentelemetry.kotlin.spi.SpanRecord

// Between the ids of the official API, which are strings and byte arrays, and those of an engine, which are numbers.

private const val TRACE_ID_BYTES = 16
private const val HEX_DIGITS = 16

/** The official API makes flags only as a part of a context. */
internal val SAMPLED: TraceFlags =
    spanContext(
        ByteArray(TRACE_ID_BYTES) {
            1
        },
        ByteArray(Long.SIZE_BYTES) { 1 },
        true,
        false,
        null,
    ).traceFlags
internal val NOT_SAMPLED: TraceFlags = SpanContext.invalid.traceFlags

/** Null when this context is not valid. */
internal fun SpanContext.record(): SpanRecord? {
    if (this is SpanRecord) return this
    if (!isValid) return null
    val traceId = traceIdBytes
    return RemoteSpanRecord(traceId.long(0), traceId.long(Long.SIZE_BYTES), spanIdBytes.long(0), isSampled, traceState.header())
}

internal fun spanContext(
    traceId: ByteArray,
    spanId: ByteArray,
    sampled: Boolean,
    remote: Boolean,
    traceState: String?,
): SpanContext =
    SpanContext.create(traceId, spanId) {
        isSampled = sampled
        isRemote = remote
        if (traceState != null) traceState { entries(traceState) { key, value -> put(key, value) } }
    }

internal fun traceStateOf(header: String?): TraceState =
    if (header == null) {
        SpanContext.invalid.traceState
    } else {
        spanContext(ByteArray(0), ByteArray(0), sampled = false, remote = false, header).traceState
    }

private inline fun entries(
    header: String,
    action: (key: String, value: String) -> Unit,
) {
    for (entry in header.split(',')) {
        val key = entry.substringBefore('=').trim()
        if ('=' in entry) action(key, entry.substringAfter('=').trimEnd())
    }
}

private fun TraceState.header(): String? {
    if (this === SpanContext.invalid.traceState) return null
    return asMap().entries.joinToString(",") { "${it.key}=${it.value}" }.ifEmpty { null }
}

internal fun hex(value: Long): String = value.toULong().toString(16).padStart(HEX_DIGITS, '0')

internal fun bytes(value: Long): ByteArray =
    ByteArray(Long.SIZE_BYTES) {
        (value ushr (Long.SIZE_BITS - Byte.SIZE_BITS * (it + 1))).toByte()
    }

private fun ByteArray.long(offset: Int): Long {
    var value = 0L
    for (i in offset until offset + Long.SIZE_BYTES) value = (value shl Byte.SIZE_BITS) or (this[i].toLong() and 0xff)
    return value
}
