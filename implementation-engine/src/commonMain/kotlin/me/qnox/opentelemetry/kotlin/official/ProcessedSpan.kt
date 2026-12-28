/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.Clock
import io.opentelemetry.kotlin.ClockProvider
import io.opentelemetry.kotlin.InstrumentationScopeInfo
import io.opentelemetry.kotlin.context.Context
import io.opentelemetry.kotlin.resource.Resource
import io.opentelemetry.kotlin.tracing.SpanContext
import io.opentelemetry.kotlin.tracing.SpanDataImpl
import io.opentelemetry.kotlin.tracing.SpanKind
import io.opentelemetry.kotlin.tracing.StatusData
import io.opentelemetry.kotlin.tracing.data.SpanData
import io.opentelemetry.kotlin.tracing.data.SpanEventData
import io.opentelemetry.kotlin.tracing.data.SpanLinkData
import io.opentelemetry.kotlin.tracing.model.ReadWriteSpan
import me.qnox.opentelemetry.kotlin.spi.SpanRecord
import kotlin.concurrent.Volatile

/**
 * A span for a processor that the program wrote. The processor gets the span itself, and reads from the encoded
 * attributes, events and links only what it asks for. Nothing changes the span after its end, so it is its own snapshot.
 */
internal class ProcessedSpan(
    source: SpanSource,
    private val processing: SpanProcessing,
    name: String,
    kindNumber: Int,
    /** Null for the one that the span itself knows. */
    private val decidedParent: SpanContext?,
) : OfficialSpan(source, name, kindNumber),
    ReadWriteSpan,
    ClockProvider {
    private val keeper get() = processing.keeper

    /** Made when something asks for it, or set by a processor. */
    @Volatile private var context: SpanContext? = null
    private var isContextReplaced = false

    /** 0 until the end begins. */
    @Volatile private var phase = STARTED
    private var endNanos = 0L

    /** The thread that ends the span, while the processor may still change it. */
    private var endingThread: Any? = null

    /** What was read after the end. */
    @Volatile private var finalContent: SpanContent? = null

    override val takesData: Boolean
        get() = active && (phase == STARTED || (phase == ENDING && endingThread === keeper.currentThread()))

    override val record: SpanRecord get() = if (isContextReplaced) spanContext.recordOrZero() else this

    /** A copy, because a program may compare it with others or keep it for longer than the span. */
    override var spanContext: SpanContext
        get() = context ?: detached().also { locked { if (context == null) context = it } }
        set(value) =
            locked {
                if (takesData) {
                    context = value
                    isContextReplaced = true
                }
            }

    override val parent: SpanContext get() = decidedParent ?: super.parent

    override val name: String get() = spanName
    override val spanKind: SpanKind get() = spanKindOf(kindNumber)
    override val status: StatusData get() = locked { statusData() }
    override val startTimestamp: Long get() = startNanos
    override val endTimestamp: Long? get() = locked { endTime() }
    override val isEnded: Boolean get() = ended
    override val clock: Clock get() = processing.clock
    override val resource: Resource get() = processing.resource
    override val instrumentationScopeInfo: InstrumentationScopeInfo get() = processing.scope
    override val attributes: Map<String, Any> get() = content().attributes
    override val events: List<SpanEventData> get() = content().events
    override val links: List<SpanLinkData> get() = content().links
    override val droppedAttributesCount: Int get() = droppedAttributes
    override val droppedEventsCount: Int get() = droppedEvents
    override val droppedLinksCount: Int get() = droppedLinks

    override fun toSpanData(): SpanData {
        if (ended) return this
        val content = content()
        val context = spanContext
        return locked {
            SpanDataImpl(
                name = spanName,
                status = statusData(),
                parent = parent,
                spanContext = context,
                spanKind = spanKind,
                spanType = spanType,
                startTimestamp = startNanos,
                endTimestamp = endTime(),
                attributes = content.attributes,
                events = content.events,
                droppedEventsCount = droppedEvents,
                links = content.links,
                droppedLinksCount = droppedLinks,
                resource = resource,
                instrumentationScopeInfo = instrumentationScopeInfo,
                isEnded = false,
                droppedAttributesCount = droppedAttributes,
            )
        }
    }

    private fun statusData(): StatusData =
        when (statusNumber) {
            OK -> StatusData.Ok
            ERROR -> StatusData.Error(statusMessage)
            else -> StatusData.Unset
        }

    private fun endTime(): Long? = if (phase == STARTED) null else endNanos

    private fun content(): SpanContent {
        finalContent?.let { return it }
        val isFinal = ended
        val content = keeper.content(this)?.let(processing::read) ?: SpanContent.EMPTY
        if (isFinal) finalContent = content
        return content
    }

    override fun rename(name: String) = locked { if (takesData) super.rename(name) }

    override fun setStatus(status: StatusData) = locked { if (takesData) super.setStatus(status) }

    /** For the processor, once the span has everything that it starts with. */
    fun started(parentContext: Context) =
        source.errors.callUser("SpanProcessor.onStart") {
            if (processing.processor.isStartRequired()) processing.processor.onStart(this, parentContext)
        }

    override fun endWith(failure: Throwable) {
        if (takesData) keeper.describe(this, failure)
        end()
    }

    override fun end(timestamp: Long) {
        if (!recorded || phase != STARTED) return
        var time = timestamp
        // Without a time the span still ends.
        if (timestamp <= 0) source.errors.callUser("Clock.now") { time = clock.now() }
        locked {
            if (phase != STARTED) return
            endNanos = time
            endingThread = keeper.currentThread()
            phase = ENDING
        }
        val processor = processing.processor
        source.errors.callUser("SpanProcessor.onEnding") {
            if (processor.isOnEndingRequired()) processor.onEnding(this)
        }
        keeper.close(this)
        endingThread = null
        source.errors.callUser("SpanProcessor.onEnd") {
            if (processor.isEndRequired()) processor.onEnd(this)
        }
    }

    private inline fun <T> locked(action: () -> T): T {
        keeper.lock(this)
        try {
            return action()
        } finally {
            keeper.unlock(this)
        }
    }

    private companion object {
        const val STARTED = 0
        const val ENDING = 1
    }
}
