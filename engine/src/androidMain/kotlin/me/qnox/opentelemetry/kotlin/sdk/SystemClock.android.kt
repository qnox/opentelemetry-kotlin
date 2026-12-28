/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

private const val NANOS_PER_MILLI = 1_000_000L

// java.time needs a newer Android than the library supports
internal actual fun systemEpochNanos(): Long = System.currentTimeMillis() * NANOS_PER_MILLI

internal actual fun monotonicNanos(): Long = System.nanoTime()
