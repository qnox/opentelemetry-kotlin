/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/** Decides at its start whether a span is recorded. */
public sealed interface Sampler {
    public data object AlwaysOn : Sampler

    public data object AlwaysOff : Sampler

    /** Records this share of the traces, chosen by trace id, so that all services with the same ratio choose the same ones. */
    public class TraceIdRatio(
        public val ratio: Double,
    ) : Sampler {
        init {
            require(ratio in 0.0..1.0) { "A sampling ratio is between 0 and 1: $ratio" }
        }

        private val threshold = ((1 - ratio) * RANDOM_VALUES).toLong()

        internal fun samples(traceIdLow: Long): Boolean = (traceIdLow and RANDOM_BITS) >= threshold

        private companion object {
            /** W3C trace context promises randomness only for the last 56 bits. */
            const val RANDOM_VALUES = 72_057_594_037_927_936.0
            const val RANDOM_BITS = (1L shl 56) - 1
        }
    }

    /** Follows the decision of the parent. [root] decides for new traces. */
    public class ParentBased(
        public val root: Sampler,
    ) : Sampler
}

/** The decision for a span without a parent. */
internal fun Sampler.samplesRoot(traceIdLow: Long): Boolean =
    when (this) {
        Sampler.AlwaysOn -> true
        Sampler.AlwaysOff -> false
        is Sampler.TraceIdRatio -> samples(traceIdLow)
        is Sampler.ParentBased -> root.samplesRoot(traceIdLow)
    }

internal fun Sampler.samplesChild(
    parentSampled: Boolean,
    traceIdLow: Long,
): Boolean = if (this is Sampler.ParentBased) parentSampled else samplesRoot(traceIdLow)
