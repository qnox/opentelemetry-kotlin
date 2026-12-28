/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.tracing

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.export.EncodedPipeline
import io.opentelemetry.kotlin.export.ShutdownState
import io.opentelemetry.kotlin.export.description
import io.opentelemetry.kotlin.resource.Resource
import io.opentelemetry.kotlin.tracing.export.SpanProcessor
import me.qnox.opentelemetry.kotlin.official.SpanContent
import me.qnox.opentelemetry.kotlin.official.SpanDecider
import me.qnox.opentelemetry.kotlin.official.SpanProcessing
import me.qnox.opentelemetry.kotlin.official.asTracer
import me.qnox.opentelemetry.kotlin.sdk.engines
import me.qnox.opentelemetry.kotlin.spi.SpanKeeper
import me.qnox.opentelemetry.kotlin.sdk.Clock as EngineClock

/** Makes tracers whose spans go to [processor], because it needs more than encoded batches. */
internal class ProcessedSpans(
    private val processor: SpanProcessor,
    private val settings: EncodedPipeline.Settings,
    private val shutdownState: ShutdownState,
) {
    /** Exports nothing. The tracers read the clock themselves, and report when it throws. */
    private val sdk = settings.sdk {
        clock = EngineClock { runCatching { settings.clock.now() }.getOrDefault(0L) }
    }

    fun tracer(scope: InstrumentationScopeInfo, decider: SpanDecider?): Tracer {
        val engine = sdk.engines.spans(scope.description())
        val processing =
            Processing(processor, engine as SpanKeeper, settings.clock, settings.resource, scope, shutdownState)
        return engine.asTracer(scope.name, settings.sdkErrorHandler, decider, processing)
    }

    private class Processing(
        override val processor: SpanProcessor,
        override val keeper: SpanKeeper,
        override val clock: Clock,
        override val resource: Resource,
        override val scope: InstrumentationScopeInfo,
        private val shutdownState: ShutdownState,
    ) : SpanProcessing {
        override val isShutdown: Boolean get() = shutdownState.isShutdown

        override fun read(data: ByteArray): SpanContent = decodeSpanContent(data)
    }
}
