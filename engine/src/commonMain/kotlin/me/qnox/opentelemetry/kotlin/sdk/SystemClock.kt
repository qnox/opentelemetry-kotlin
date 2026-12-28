/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.sdk

/** Nanoseconds since 1970. It can jump when the system corrects its clock. */
internal expect fun systemEpochNanos(): Long

/** Nanoseconds since an arbitrary moment. It never goes back, so durations must come from here. */
internal expect fun monotonicNanos(): Long
