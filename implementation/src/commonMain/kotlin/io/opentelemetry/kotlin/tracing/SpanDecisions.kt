/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.attributes.AttributeContainer
import io.opentelemetry.kotlin.attributes.EmptyAttributeContainer
import io.opentelemetry.kotlin.attributes.LazyAttributesHolder
import io.opentelemetry.kotlin.attributes.copyAttributes
import io.opentelemetry.kotlin.attributes.typedAttributesOrConvert
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.error.guard
import io.opentelemetry.kotlin.error.userCode
import io.opentelemetry.kotlin.factory.IdGenerator
import io.opentelemetry.kotlin.init.config.SpanLimitConfig
import io.opentelemetry.kotlin.propagation.utils.isValidTraceIdBytes
import io.opentelemetry.kotlin.tracing.model.SpanCreationCollector
import io.opentelemetry.kotlin.tracing.model.SpanLink
import io.opentelemetry.kotlin.tracing.sampling.Sampler
import io.opentelemetry.kotlin.tracing.sampling.SamplingResult
import me.qnox.opentelemetry.kotlin.official.SpanDecider
import me.qnox.opentelemetry.kotlin.official.SpanDecision
import me.qnox.opentelemetry.kotlin.official.addDropped

/** Asks the id generator and the sampler about each new span. */
internal class SpanDecisions(
    private val idGenerator: IdGenerator,
    private val sampler: Sampler,
    private val spanLimitConfig: SpanLimitConfig,
    private val sdkErrorHandler: SdkErrorHandler,
) : SpanDecider {

    override fun decide(
        name: String,
        context: Context,
        parent: SpanContext,
        kind: SpanKind,
        action: (SpanCreationAction.() -> Unit)?,
    ): Decided {
        // only inherit parent trace ID if it matches the format
        val parentTraceIdBytes = parent.traceIdBytes
        val inheritTraceId = parent.isValid && parentTraceIdBytes.isValidTraceIdBytes()

        val traceIdBytes = when {
            inheritTraceId -> parentTraceIdBytes
            else -> userCode { idGenerator.generateTraceIdBytes() }
        }
        val randomTraceId = when {
            inheritTraceId -> parent.traceFlags.isRandom
            else -> userCode { idGenerator.generatesRandomTraceIds }
        }
        val spanIdBytes = userCode { idGenerator.generateSpanIdBytes() }

        val collector = action?.let { block ->
            SpanCreationCollector(spanLimitConfig, sdkErrorHandler).also {
                sdkErrorHandler.guard("SpanCreationAction failed") { block(it) }
            }
        }

        val result = userCode {
            sampler.shouldSample(
                context = context,
                traceIdBytes = traceIdBytes,
                name = name,
                spanKind = kind,
                attributes = collector?.attributes ?: EmptyAttributeContainer,
                links = collector?.links.orEmpty()
            )
        }

        val decision = userCode { result.decision }
        val spanContext = calculateSpanContext(
            traceIdBytes = traceIdBytes,
            spanIdBytes = spanIdBytes,
            sampled = decision == SamplingResult.Decision.RECORD_AND_SAMPLE,
            randomTraceId = randomTraceId,
            samplerTraceState = userCode { result.traceState },
        )
        return Decided(spanContext, decision != SamplingResult.Decision.DROP, collector, result)
    }

    private fun calculateSpanContext(
        traceIdBytes: ByteArray,
        spanIdBytes: ByteArray,
        sampled: Boolean,
        randomTraceId: Boolean,
        samplerTraceState: TraceState,
    ): SpanContext {
        // invalid IDs are replaced with all zeros
        return SpanContext.create(traceIdBytes, spanIdBytes) {
            isSampled = sampled
            isRandom = randomTraceId
            val entries = samplerTraceState.asMap()
            if (entries.isNotEmpty()) {
                traceState {
                    entries.forEach { (key, value) -> put(key, value) }
                }
            }
        }
    }

    class Decided(
        override val context: SpanContext,
        override val isRecorded: Boolean,
        private val collector: SpanCreationCollector?,
        private val result: SamplingResult,
    ) : SpanDecision {
        private val attributes: AttributeContainer? get() = collector?.attributes
        private val links: List<SpanLink> get() = collector?.links.orEmpty()
        override val droppedAttributes: Int get() = collector?.droppedAttributesCount ?: 0
        override val droppedLinks: Int get() = collector?.droppedLinksCount ?: 0
        override val hasDroppedLinkAttributes: Boolean get() = links.any { it.droppedAttributes > 0 }
        private val SpanLink.droppedAttributes: Int get() = (this as? LazyAttributesHolder)?.droppedAttributesCount ?: 0

        override fun describe(span: SpanCreationAction) {
            for (link in links) {
                span.addLink(link.spanContext) {
                    copyAttributes(link)
                    addDropped(link.droppedAttributes)
                }
            }
            attributes?.let { span.copyAttributes(it) }
            span.copyAttributes(userCode { result.attributes.typedAttributesOrConvert() })
        }
    }
}
