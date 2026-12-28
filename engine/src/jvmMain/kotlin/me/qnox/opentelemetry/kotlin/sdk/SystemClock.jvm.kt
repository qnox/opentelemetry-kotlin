/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import java.time.Instant
import java.util.concurrent.TimeUnit

internal actual fun systemEpochNanos(): Long {
    val now = Instant.now()
    return TimeUnit.SECONDS.toNanos(now.epochSecond) + now.nano
}

internal actual fun monotonicNanos(): Long = System.nanoTime()
