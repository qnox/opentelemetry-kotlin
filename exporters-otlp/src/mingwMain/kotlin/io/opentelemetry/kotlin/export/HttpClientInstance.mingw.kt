/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.export

import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.winhttp.WinHttp

// CIO has no TLS support on Kotlin/Native
internal actual val httpEngineFactory: HttpClientEngineFactory<*> = WinHttp

internal actual val supportsHttpCompression: Boolean = false
