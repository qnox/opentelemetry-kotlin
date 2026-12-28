/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin

import kotlinx.cinterop.ExperimentalForeignApi
import platform.posix._wputenv_s
import kotlinx.cinterop.wcstr
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalForeignApi::class)
internal class MingwPlatformTest {

    @Test
    fun environmentVariablesAreReadable() {
        val name = "OTEL_KOTLIN_MINGW_PLATFORM_TEST"
        assertEquals(0, _wputenv_s(name.wcstr, "välue".wcstr))
        try {
            assertEquals("välue", getEnvVarValue(name))
        } finally {
            _wputenv_s(name.wcstr, "".wcstr)
        }
        assertNull(getEnvVarValue(name))
        assertTrue(supportsEnvVars)
    }

    @Test
    fun executableNameHasNoDirectory() {
        val name = assertNotNull(getProcessExecutableName())
        assertTrue(name.endsWith(".exe") && '\\' !in name, name)
    }
}
