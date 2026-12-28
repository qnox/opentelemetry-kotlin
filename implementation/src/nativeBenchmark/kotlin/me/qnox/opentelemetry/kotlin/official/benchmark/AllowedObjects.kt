/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official.benchmark

/** A flush of all providers for every 2048 operations, see `flush: nothing recorded`. */
internal const val EXPORT_SHARE = 0.35

/** Objects per operation. Operations that are not listed allocate none. */
internal val allowedObjects: Map<String, Int> =
    attributeBlocks() + spans() + contexts() + coroutines() + ownProcessor() + ("flush: nothing recorded" to 600)

/**
 * The block of an official interface function is an object, because kotlinc-native cannot see that nothing keeps it
 * once a program has more than a few of them.
 */
private fun attributeBlocks() = mapOf(
    "metric: long add, 2 string attributes" to 1,
    "metric: long add, string + long attribute" to 1,
    "metric: double add, 2 string attributes" to 1,
    "metric: added counter, 1 attribute" to 1,
    "metric: added histogram, 1 attribute" to 1,
    "metric: 10 blocks" to 10,
    // the boxed number
    "log: long body" to 1,
)

/** The span itself. */
private fun spans() = mapOf(
    "span: start + end" to 1,
    "span: start + end, child" to 1,
    "span: start + 1 attribute + end" to 1,
    "span: start with 1 attribute in its block + end" to 1,
    "span: start + 5 attributes + end" to 1,
    // and the block of the event
    "span: start + event with 1 attribute + end" to 2,
    "span: not sampled" to 1,
)

private fun contexts() = mapOf(
    "context: set, from the current context" to 1,
    "context: set, from the official root" to 7,
    "context: attach + detach, from the current context" to 1,
    "context: attach + detach, from the official root" to 6,
    // 2 spans, a context and a scope
    "context: parent made current + child" to 4,
)

/** With a processor that the program wrote: the span or the log record, and one encoded array for the attributes. */
private fun ownProcessor() = mapOf(
    "own processor: span, start + end" to 1,
    "own processor: span, start + 1 attribute + end" to 2,
    "own processor: log, string body" to 1,
)

/** A coroutine that is comparable, but has no span, needs 3. */
private fun coroutines() = mapOf(
    "coroutine: suspends once, no span" to 1,
    "coroutine: suspends once, has a frame and a captured value, no span" to 3,
    "coroutine: read the current span" to 1,
    "coroutine: withLeafSpan, suspends once" to 4,
    "coroutine: withSpan, does not suspend" to 5,
    "coroutine: withSpan, suspends once" to 5,
    "coroutine: withSpan in a context with 2 elements, suspends once" to 6,
    "coroutine: withSpan around withLeafSpan, suspends once" to 8,
)
