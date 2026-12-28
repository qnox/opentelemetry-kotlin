/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

// lazy, because it uses properties of other files that may not be initialized yet when this file is
private val state by lazy(LazyThreadSafetyMode.NONE) { newThreadState() }

internal actual fun threadState(): ThreadState = state

internal actual fun availableProcessors(): Int = 1

internal actual fun yieldThread() = Unit
