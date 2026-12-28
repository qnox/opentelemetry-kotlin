/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.concurrent.atomics.AtomicInt
import kotlin.random.Random

/**
 * Working space of one thread, so that a recording call finds it with a single lookup. It holds no telemetry
 * between calls, and every [TelemetrySdk] can use it.
 */
internal class ThreadState(
    /** Chooses the cells and buffers this thread writes. Threads can share a slot, so writes stay atomic. */
    val slot: Int,
) {
    private var attributeBuffers = Array(INITIAL_DEPTH) { AttributeBuffer(this) }
    var attributeDepth = 0
        private set
    private val spanBuffers = arrayOfNulls<ByteArray>(MAX_SPAN_BUFFERS)
    private var spanBufferCount = 0

    /** For bytes that are only needed within one call. */
    val writer = ProtobufWriter()
    val ids = IdGenerator(Random.nextLong(), Random.nextLong())

    /**
     * An empty scratch buffer until [releaseAttributes]. The calls nest, because the code that fills
     * one buffer may itself record telemetry.
     */
    fun acquireAttributes(): AttributeBuffer {
        val depth = attributeDepth
        if (depth == attributeBuffers.size) attributeBuffers += AttributeBuffer(this)
        attributeDepth = depth + 1
        val buffer = attributeBuffers[depth]
        buffer.clear()
        return buffer
    }

    fun releaseAttributes() {
        attributeDepth--
    }

    /** An array of at least [size] bytes with any content. */
    fun takeSpanBuffer(size: Int): ByteArray {
        if (spanBufferCount > 0 && size <= SPAN_BUFFER_BYTES) {
            val buffer = spanBuffers[--spanBufferCount]!!
            spanBuffers[spanBufferCount] = null
            return buffer
        }
        return ByteArray(maxOf(size, SPAN_BUFFER_BYTES))
    }

    /** Keeps [buffer] for another span, unless there are enough or it is unusually large. Nothing else may use it. */
    fun recycleSpanBuffer(buffer: ByteArray) {
        if (spanBufferCount < MAX_SPAN_BUFFERS && buffer.size <= MAX_SPAN_BUFFER_BYTES) spanBuffers[spanBufferCount++] = buffer
    }

    inline fun <T> withAttributes(action: (AttributeBuffer) -> T): T {
        val attributes = acquireAttributes()
        try {
            return action(attributes)
        } finally {
            releaseAttributes()
        }
    }

    private companion object {
        const val INITIAL_DEPTH = 2
        const val SPAN_BUFFER_BYTES = 256
        const val MAX_SPAN_BUFFERS = 16
        const val MAX_SPAN_BUFFER_BYTES = 4096
    }
}

/** A power of two with room for every core, so that threads which run at the same time rarely share a slot. */
internal val threadSlots: Int = slotsFor(availableProcessors())

internal fun slotsFor(processors: Int): Int {
    var slots = MIN_SLOTS
    while (slots < processors * 2 && slots < MAX_SLOTS) slots *= 2
    return slots
}

private const val MIN_SLOTS = 4
private const val MAX_SLOTS = 64

private val startedThreads = AtomicInt(0)

internal fun newThreadState(): ThreadState = ThreadState(startedThreads.fetchAndAdd(1) and (threadSlots - 1))

/** The calling thread's state, created on first use. */
internal expect fun threadState(): ThreadState

internal expect fun availableProcessors(): Int

/** Lets another thread run, for a lock whose holder may have been descheduled. */
internal expect fun yieldThread()
