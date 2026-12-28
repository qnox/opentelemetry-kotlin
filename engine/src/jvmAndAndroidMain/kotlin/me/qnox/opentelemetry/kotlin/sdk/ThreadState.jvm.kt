/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

private val currentThread = object : ThreadLocal<ThreadState>() {
    override fun initialValue(): ThreadState = newThreadState()
}

internal actual fun threadState(): ThreadState = checkNotNull(currentThread.get())

internal actual fun availableProcessors(): Int = Runtime.getRuntime().availableProcessors()

internal actual fun yieldThread() = Thread.yield()
