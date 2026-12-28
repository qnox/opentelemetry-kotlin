/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.FakeInstrumentationScopeInfo
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.clock.FakeClock
import io.opentelemetry.kotlin.error.SdkErrorHandler
import io.opentelemetry.kotlin.export.EncodedPipeline
import io.opentelemetry.kotlin.export.MutableShutdownState
import io.opentelemetry.kotlin.export.ShutdownState
import io.opentelemetry.kotlin.factory.IdGenerator
import io.opentelemetry.kotlin.factory.IdGeneratorImpl
import io.opentelemetry.kotlin.init.config.SpanLimitConfig
import io.opentelemetry.kotlin.resource.FakeResource
import io.opentelemetry.kotlin.resource.Resource
import io.opentelemetry.kotlin.tracing.export.FakeSpanProcessor
import io.opentelemetry.kotlin.tracing.export.SpanProcessor
import io.opentelemetry.kotlin.tracing.model.ReadWriteSpan
import io.opentelemetry.kotlin.tracing.sampling.AlwaysOnSampler
import io.opentelemetry.kotlin.tracing.sampling.Sampler
import kotlin.test.assertEquals

/** The tracer that a provider with [processor] makes. The upstream tests know it by this name. */
internal typealias TracerImpl = Tracer

@Suppress("LongParameterList", "FunctionNaming")
internal fun TracerImpl(
    clock: Clock,
    processor: SpanProcessor?,
    idGenerator: IdGenerator,
    scope: InstrumentationScopeInfo,
    resource: Resource,
    spanLimitConfig: SpanLimitConfig,
    shutdownState: ShutdownState,
    sampler: Sampler = AlwaysOnSampler,
    sdkErrorHandler: SdkErrorHandler,
): Tracer {
    if (processor == null) {
        return PropagatingNoopTracer(sdkErrorHandler)
    }
    val settings = EncodedPipeline.Settings(
        resource = resource,
        clock = clock,
        sdkErrorHandler = sdkErrorHandler,
        metrics = null,
        limits = {
            attributesPerSpan = spanLimitConfig.attributeCountLimit
            eventsPerSpan = spanLimitConfig.eventCountLimit
            linksPerSpan = spanLimitConfig.linkCountLimit
            attributesPerEvent = spanLimitConfig.attributeCountPerEventLimit
            attributesPerLink = spanLimitConfig.attributeCountPerLinkLimit
            attributeValueLength = spanLimitConfig.attributeValueLengthLimit
        },
    )
    return ProcessedSpans(processor, settings, shutdownState)
        .tracer(scope, SpanDecisions(idGenerator, sampler, spanLimitConfig, sdkErrorHandler))
}

/** A started span as [processor] sees it. */
internal fun startReadWriteSpan(
    limits: SpanLimitConfig,
    errorHandler: SdkErrorHandler,
    clock: Clock = FakeClock(),
    processor: FakeSpanProcessor = FakeSpanProcessor(),
    action: (SpanCreationAction.() -> Unit)? = null,
): ReadWriteSpan {
    val tracer = TracerImpl(
        clock = clock,
        processor = processor,
        idGenerator = IdGeneratorImpl(),
        scope = FakeInstrumentationScopeInfo(),
        resource = FakeResource(),
        spanLimitConfig = limits,
        shutdownState = MutableShutdownState(),
        sdkErrorHandler = errorHandler,
    )
    tracer.startSpan("span", startTimestamp = 1L, action = action)
    return processor.startCalls.last()
}

/** For a context that is not the object that the program gave, but says the same. */
internal fun assertSameContext(expected: SpanContext, actual: SpanContext) {
    assertEquals(expected.traceId, actual.traceId)
    assertEquals(expected.spanId, actual.spanId)
    assertEquals(expected.traceFlags.isSampled, actual.traceFlags.isSampled)
    assertEquals(expected.traceFlags.isRandom, actual.traceFlags.isRandom)
    assertEquals(expected.isValid, actual.isValid)
    assertEquals(expected.isRemote, actual.isRemote)
    assertEquals(expected.traceState.asMap(), actual.traceState.asMap())
}
