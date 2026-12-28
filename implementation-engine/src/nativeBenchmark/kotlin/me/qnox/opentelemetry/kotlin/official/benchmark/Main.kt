/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package me.qnox.opentelemetry.kotlin.official.benchmark

import me.qnox.opentelemetry.kotlin.benchmark.printAllocations
import me.qnox.opentelemetry.kotlin.benchmark.printTimings

fun timings(args: Array<String>) = printTimings(args, createScenarios())

fun allocations(args: Array<String>) = printAllocations(args, createScenarios(), allowedObjects)
