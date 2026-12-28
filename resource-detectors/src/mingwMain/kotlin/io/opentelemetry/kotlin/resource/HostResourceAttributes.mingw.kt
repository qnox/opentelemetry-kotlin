/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.resource

import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.OsAttributes
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import platform.windows.GetModuleHandleW
import platform.windows.GetProcAddress
import platform.windows.OSVERSIONINFOW

@OptIn(IncubatingApi::class)
internal actual fun detectHostResourceAttributes(): HostResourceAttributes = HostResourceAttributes(
    osType = OsAttributes.OsTypeValues.WINDOWS.value,
    osName = "Windows",
    osVersion = detectWindowsVersion(),
)

/**
 * For example `10.0.22631`. `GetVersionEx` reports an old version to programs without a compatibility manifest, so
 * this asks `RtlGetVersion`, which has no such rule and is not part of the import libraries.
 */
@OptIn(ExperimentalForeignApi::class)
private fun detectWindowsVersion(): String? = memScoped {
    val rtlGetVersion = GetModuleHandleW("ntdll.dll")
        ?.let { GetProcAddress(it, "RtlGetVersion") }
        ?.reinterpret<CFunction<(CPointer<OSVERSIONINFOW>) -> Int>>()
        ?: return@memScoped null
    val info = alloc<OSVERSIONINFOW>()
    info.dwOSVersionInfoSize = sizeOf<OSVERSIONINFOW>().toUInt()
    if (rtlGetVersion(info.ptr) != 0) {
        null
    } else {
        "${info.dwMajorVersion}.${info.dwMinorVersion}.${info.dwBuildNumber}"
    }
}
