/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import me.qnox.opentelemetry.kotlin.spi.SpanRecord

/** The W3C `traceparent` header: `00-<trace id>-<span id>-<flags>`. */
internal class TraceContext private constructor(
    val traceIdHigh: Long,
    val traceIdLow: Long,
    val spanId: Long,
    val flags: Int,
) {
    companion object {
        const val LENGTH = 55
        private const val TRACE_ID = 3
        private const val SPAN_ID = 36
        private const val FLAGS = 53
        private const val DIGITS = 16
        private const val HEX = "0123456789abcdef"
        private val SEPARATORS = intArrayOf(2, 35, 52)

        fun write(
            span: SpanRecord,
            target: ByteArray,
            offset: Int,
        ) {
            hex(0, 2, target, offset)
            for (separator in SEPARATORS) target[offset + separator] = '-'.code.toByte()
            hex(span.traceHigh, DIGITS, target, offset + TRACE_ID)
            hex(span.traceLow, DIGITS, target, offset + TRACE_ID + DIGITS)
            hex(span.id, DIGITS, target, offset + SPAN_ID)
            hex((span.flags and SpanRecord.TRACE_FLAGS).toLong(), 2, target, offset + FLAGS)
        }

        private fun hex(
            value: Long,
            digits: Int,
            target: ByteArray,
            offset: Int,
        ) {
            for (i in 0 until digits) {
                target[offset + i] = HEX[(value ushr (4 * (digits - 1 - i))).toInt() and 0xf].code.toByte()
            }
        }

        /** Null when [header] is not valid, and the span then starts a new trace. */
        fun parse(header: String): TraceContext? {
            if (!hasValidForm(header)) return null
            val high = number(header, TRACE_ID, DIGITS)
            val low = number(header, TRACE_ID + DIGITS, DIGITS)
            val spanId = number(header, SPAN_ID, DIGITS)
            if ((high or low) == 0L || spanId == 0L) return null
            return TraceContext(high, low, spanId, number(header, FLAGS, 2).toInt())
        }

        /** A version after 00 may add fields at the end. Version ff is invalid. */
        private fun hasValidForm(header: String): Boolean {
            if (header.length < LENGTH || header.startsWith("ff")) return false
            if (header.length > LENGTH && (header.startsWith("00") || header[LENGTH] != '-')) return false
            return (0 until LENGTH).all { if (it in SEPARATORS) header[it] == '-' else header[it] in HEX }
        }

        private fun number(
            header: String,
            start: Int,
            digits: Int,
        ): Long {
            var number = 0L
            for (i in start until start + digits) number = (number shl 4) or HEX.indexOf(header[i]).toLong()
            return number
        }
    }
}
