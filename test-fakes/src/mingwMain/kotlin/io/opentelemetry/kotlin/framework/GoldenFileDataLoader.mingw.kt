/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.framework

import okio.FileSystem
import okio.Path.Companion.toPath

actual fun loadTestFixture(fixtureName: String): String =
    FileSystem.SYSTEM.read("resources/$fixtureName".toPath()) { readUtf8() }
