/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk.benchmark

/** Objects per operation. Operations that are not listed allocate none. */
internal val allowedObjects: Map<String, Int> = mapOf(
    "span: coroutine that suspends once, no span, exported in batches of 512" to 1,
    // the two spans on top of what the coroutine needs
    "span: same coroutine, parent and suspended child, exported in batches of 512" to 5,
    // per request, however many records it holds
    "export: one request with metrics" to 15,
)
