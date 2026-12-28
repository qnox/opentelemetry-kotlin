/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

actual fun checkApiOrigin() {
    val location = Class.forName("io.opentelemetry.kotlin.OpenTelemetry").protectionDomain.codeSource.location.path
    check("me/qnox" in location || "me.qnox" in location) { "the API comes from $location" }
}
