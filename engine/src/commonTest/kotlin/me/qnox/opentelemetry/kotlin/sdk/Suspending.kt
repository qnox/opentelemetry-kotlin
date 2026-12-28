/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine

/** Runs [action], which must not wait for anything outside it. */
fun <T> runToEnd(action: suspend () -> T): T {
    var result: Result<T>? = null
    action.startCoroutine(Continuation(EmptyCoroutineContext) { result = it })
    return checkNotNull(result) { "still suspended" }.getOrThrow()
}

/** Starts [action] and returns whether it has finished, now or later. */
fun start(action: suspend () -> Unit): () -> Boolean {
    var isFinished = false
    action.startCoroutine(
        Continuation(EmptyCoroutineContext) {
            it.getOrThrow()
            isFinished = true
        },
    )
    return { isFinished }
}
