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

/** All flags there are: not sampled, sampled, random, and both. The official API makes them only as a part of a context. */
private val TRACE_FLAGS: List<TraceFlags> =
    List(4) { flags -> spanContext(ByteArray(TRACE_ID_BYTES) { 1 }, ByteArray(Long.SIZE_BYTES) { 1 }, flags, false, null).traceFlags }

internal fun traceFlagsOf(flags: Int): TraceFlags = TRACE_FLAGS[flags and TRACE_FLAGS.lastIndex]

/** Null when this context is not valid. */
internal fun SpanContext.record(): SpanRecord? = if (isValid) recordOrZero() else null

/** With ids of zero when this context is not valid. */
internal fun SpanContext.recordOrZero(): SpanRecord {
    if (this is SpanRecord) return this
    val traceId = traceIdBytes
    val flags = traceFlags
    val sampled = if (flags.isSampled) SpanRecord.SAMPLED else 0
    val random = if (flags.isRandom) SpanRecord.RANDOM_TRACE_ID else 0
    return RemoteSpanRecord(
        traceHigh = traceId.long(0),
        traceLow = traceId.long(Long.SIZE_BYTES),
        id = spanIdBytes.long(0),
        traceFlags = sampled or random,
        traceStateHeader = traceState.header(),
        isRemote = isRemote,
    )
}

internal fun spanContext(
    traceId: ByteArray,
    spanId: ByteArray,
    flags: Int,
    remote: Boolean,
    traceState: String?,
): SpanContext =
    SpanContext.create(traceId, spanId) {
        isSampled = flags and SpanRecord.SAMPLED != 0
        isRandom = flags and SpanRecord.RANDOM_TRACE_ID != 0
        isRemote = remote
        if (traceState != null) traceState { entries(traceState) { key, value -> put(key, value) } }
    }

internal fun traceStateOf(header: String?): TraceState =
    if (header == null) {
        SpanContext.invalid.traceState
    } else {
        spanContext(ByteArray(0), ByteArray(0), flags = 0, remote = false, header).traceState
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

/** 0 when there are not enough bytes. */
private fun ByteArray.long(offset: Int): Long {
    if (size < offset + Long.SIZE_BYTES) return 0
    var value = 0L
    for (i in offset until offset + Long.SIZE_BYTES) value = (value shl Byte.SIZE_BITS) or (this[i].toLong() and 0xff)
    return value
}
