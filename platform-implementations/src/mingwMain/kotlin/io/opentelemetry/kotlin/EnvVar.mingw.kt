/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import kotlinx.cinterop.wcstr
import platform.posix._wgetenv

@OptIn(ExperimentalForeignApi::class)
public actual fun getEnvVarValue(name: String): String? = _wgetenv(name.wcstr)?.toKString()

public actual val supportsEnvVars: Boolean = true
