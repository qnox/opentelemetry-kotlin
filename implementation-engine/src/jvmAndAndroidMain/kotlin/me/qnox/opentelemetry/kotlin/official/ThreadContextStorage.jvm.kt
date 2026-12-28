/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context

private val current = ThreadLocal<Context?>()

internal actual fun currentThreadContext(): Context? = current.get()

internal actual fun setCurrentThreadContext(context: Context?) = if (context == null) current.remove() else current.set(context)
