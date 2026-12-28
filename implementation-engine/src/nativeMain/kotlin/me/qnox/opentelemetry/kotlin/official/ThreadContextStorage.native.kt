/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official

import io.opentelemetry.kotlin.context.Context
import kotlin.native.concurrent.ThreadLocal

@ThreadLocal
private var current: Context? = null

internal actual fun currentThreadContext(): Context? = current

internal actual fun setCurrentThreadContext(context: Context?) {
    current = context
}
