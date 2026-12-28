/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

import kotlin.js.Date
import kotlin.time.TimeSource

private const val NANOS_PER_MILLI = 1_000_000L

private val start = TimeSource.Monotonic.markNow()

internal actual fun systemEpochNanos(): Long = Date.now().toLong() * NANOS_PER_MILLI

internal actual fun monotonicNanos(): Long = start.elapsedNow().inWholeNanoseconds
