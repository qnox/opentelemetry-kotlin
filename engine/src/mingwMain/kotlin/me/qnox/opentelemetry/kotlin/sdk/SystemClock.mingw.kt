/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalForeignApi::class, ExperimentalNativeApi::class)

package me.qnox.opentelemetry.kotlin.sdk

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import platform.posix.CLOCK_MONOTONIC
import platform.posix.CLOCK_REALTIME
import platform.posix.clock_gettime
import platform.posix.timespec
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.concurrent.ThreadLocal
import kotlin.native.ref.createCleaner

/** The memory `clock_gettime` writes to, allocated once per thread and freed after the thread ends. */
private class ClockMemory {
    val time: CPointer<timespec> = nativeHeap.alloc<timespec>().ptr

    /** Frees [time] once this object is gone, so it has to live as long. */
    val cleaner = createCleaner(time) { nativeHeap.free(it) }
}

@ThreadLocal
private val clockMemory = ClockMemory()

internal actual fun systemEpochNanos(): Long = read(CLOCK_REALTIME.convert())

internal actual fun monotonicNanos(): Long = read(CLOCK_MONOTONIC.convert())

private fun read(clock: Int): Long {
    val time = clockMemory.time
    clock_gettime(clock.convert(), time)
    return time.pointed.tv_sec.convert<Long>() * NANOS_PER_SECOND + time.pointed.tv_nsec.convert<Long>()
}

private const val NANOS_PER_SECOND = 1_000_000_000L
