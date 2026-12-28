/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalApi::class)

package me.qnox.opentelemetry.kotlin.official.benchmark

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.OpenTelemetrySdk
import io.opentelemetry.kotlin.export.OperationResultCode
import kotlinx.coroutines.runBlocking
import me.qnox.opentelemetry.kotlin.benchmark.Scenario
import me.qnox.opentelemetry.kotlin.benchmark.loop
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
import kotlin.coroutines.intrinsics.startCoroutineUninterceptedOrReturn
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.coroutines.resume

/** Hands over what [action] recorded in batches of 2048, so that the buffers do not fill. */
internal inline fun OpenTelemetrySdk.exported(
    name: String,
    crossinline action: (Int) -> Unit,
): Scenario {
    return Scenario(
        name,
        loop { i ->
            action(i)
            if (i and 2047 == 2047) {
                flush(this)
            }
        },
        threadSafe = false,
    )
}

internal fun flush(otel: OpenTelemetrySdk) = runBlocking { check(otel.forceFlush() == OperationResultCode.Success) }

private var suspended: Continuation<Unit>? = null

internal suspend fun suspendOnce() =
    suspendCoroutineUninterceptedOrReturn {
        suspended = it
        COROUTINE_SUSPENDED
    }

private class Completion(
    override val context: CoroutineContext,
) : Continuation<Unit> {
    override fun resumeWith(result: Result<Unit>) = result.getOrThrow()
}

private class Element(
    override val key: CoroutineContext.Key<Element>,
) : CoroutineContext.Element

private class ElementKey : CoroutineContext.Key<Element>

private val inEmptyContext = Completion(EmptyCoroutineContext)

/** Like a coroutine that has a job and a dispatcher. */
private val inContext = Completion(Element(ElementKey()) + Element(ElementKey()))

internal fun runSuspending(action: suspend () -> Unit) = run(action, inEmptyContext)

internal fun runInContext(action: suspend () -> Unit) = run(action, inContext)

private fun run(
    action: suspend () -> Unit,
    completion: Completion,
) {
    action.startCoroutineUninterceptedOrReturn(completion)
    val waiting = suspended
    suspended = null
    waiting?.resume(Unit)
}
