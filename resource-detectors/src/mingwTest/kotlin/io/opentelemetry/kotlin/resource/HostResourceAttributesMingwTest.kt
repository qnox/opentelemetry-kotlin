/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.resource

import io.opentelemetry.kotlin.semconv.IncubatingApi
import io.opentelemetry.kotlin.semconv.OsAttributes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(IncubatingApi::class)
internal class HostResourceAttributesMingwTest {

    @Test
    fun detectsOperatingSystem() {
        val attributes = detectHostResourceAttributes()

        assertEquals(OsAttributes.OsTypeValues.WINDOWS.value, attributes.osType)
        assertTrue(assertNotNull(attributes.osVersion).matches(Regex("\\d+\\.\\d+\\.\\d+")), attributes.osVersion)
    }
}
