/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import platform.posix.sched_yield
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private object CurrentThread {
    val state = newThreadState()
}

internal actual fun threadState(): ThreadState = CurrentThread.state

@OptIn(ExperimentalNativeApi::class)
internal actual fun availableProcessors(): Int = Platform.getAvailableProcessors()

internal actual fun yieldThread() {
    sched_yield()
}
