/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.toKString
import platform.windows.GetModuleFileNameW
import platform.windows.WCHARVar

/** The longest path Windows supports, in UTF-16 units and including the terminating zero. */
private const val MAX_PATH_LENGTH = 32_768

@OptIn(ExperimentalForeignApi::class)
public actual fun getProcessExecutableName(): String? = memScoped {
    val buffer = allocArray<WCHARVar>(MAX_PATH_LENGTH)
    if (GetModuleFileNameW(null, buffer, MAX_PATH_LENGTH.toUInt()) == 0u) {
        null
    } else {
        buffer.toKString().substringAfterLast('\\').takeIf { it.isNotEmpty() }
    }
}
