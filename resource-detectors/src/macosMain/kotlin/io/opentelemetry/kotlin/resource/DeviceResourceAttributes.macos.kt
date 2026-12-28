/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.resource

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.darwin.sysctlbyname
import platform.posix.size_tVar

private const val MODEL_BUFFER_BYTES = 256

internal actual fun detectDeviceResourceAttributes(): DeviceResourceAttributes = DeviceResourceAttributes(
    manufacturer = "Apple",
    modelIdentifier = detectMacModelIdentifier(),
)

/** For example `Mac15,6`. Unlike on iOS, `uname` only reports the processor architecture here. */
@OptIn(ExperimentalForeignApi::class)
private fun detectMacModelIdentifier(): String? = memScoped {
    val buffer = allocArray<ByteVar>(MODEL_BUFFER_BYTES)
    val size = alloc<size_tVar>()
    size.value = MODEL_BUFFER_BYTES.convert()
    if (sysctlbyname("hw.model", buffer, size.ptr, null, 0.convert()) != 0) {
        null
    } else {
        buffer.toKString().takeIf(String::isNotBlank)
    }
}
