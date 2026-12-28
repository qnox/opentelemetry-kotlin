/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import io.opentelemetry.kotlin.ExperimentalApi
import io.opentelemetry.kotlin.getEnvVarValue
import okio.FileSystem

/**
 * Obtains the default directory for writing cache files, which is the user's local application data directory.
 * Falls back to the system temporary directory if LOCALAPPDATA is not set.
 */
@ExperimentalApi
public fun platformDefaultCacheDirectory(): String =
    getEnvVarValue("LOCALAPPDATA")?.takeIf(String::isNotBlank)
        ?: FileSystem.SYSTEM_TEMPORARY_DIRECTORY.toString()
