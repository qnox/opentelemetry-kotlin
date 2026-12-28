/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official.benchmark

import me.qnox.opentelemetry.kotlin.benchmark.printAllocations
import me.qnox.opentelemetry.kotlin.benchmark.printTimings

public fun timings(args: Array<String>): Unit = printTimings(args, createScenarios())

public fun allocations(args: Array<String>): Unit = printAllocations(args, createScenarios(), allowedObjects, EXPORT_SHARE)
