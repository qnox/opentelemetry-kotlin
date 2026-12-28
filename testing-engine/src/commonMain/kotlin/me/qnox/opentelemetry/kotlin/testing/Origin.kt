/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.testing

/** What a request says about all its records: the resource, and the name of the scope. */
internal class Origin(
    val resource: Map<String, Any?>,
    val scope: String,
)
