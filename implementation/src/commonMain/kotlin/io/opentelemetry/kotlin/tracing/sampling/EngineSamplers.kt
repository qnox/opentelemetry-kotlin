/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin.tracing.sampling

import me.qnox.opentelemetry.kotlin.sdk.Sampler as EngineSampler

/** The engine's sampler that decides the same, or null for one that needs to be asked. */
internal fun Sampler.toEngineSampler(): EngineSampler? = when (this) {
    AlwaysOnSampler -> EngineSampler.AlwaysOn
    AlwaysOffSampler -> EngineSampler.AlwaysOff
    is ParentBasedSampler -> rootOfDefaultRules?.toEngineSampler()?.let { EngineSampler.ParentBased(it) }
    else -> null
}
