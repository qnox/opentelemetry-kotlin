/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin

import platform.posix.setenv
import platform.posix.unsetenv
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class MacosPlatformTest {

    @Test
    fun environmentVariablesAreReadable() {
        val name = "OTEL_KOTLIN_MACOS_PLATFORM_TEST"
        assertEquals(0, setenv(name, "value", 1))
        try {
            assertEquals("value", getEnvVarValue(name))
        } finally {
            unsetenv(name)
        }
        assertNull(getEnvVarValue(name))
        assertTrue(supportsEnvVars)
    }
}
