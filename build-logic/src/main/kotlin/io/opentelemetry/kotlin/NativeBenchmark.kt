/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

package io.opentelemetry.kotlin

import org.gradle.api.Project
import org.gradle.api.tasks.Exec
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.mpp.NativeBuildType

/**
 * Builds two programs from `src/nativeBenchmark` for Linux x64. `timings` runs with the default garbage collector.
 * `allocations` starts no collection by itself, so it can count the allocated objects exactly, and it fails when an
 * operation allocates more than its scenario allows. `checkAllocations` runs it.
 */
fun Project.configureNativeBenchmark(entryPackage: String) {
    val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java)
    val target = kotlin.linuxX64()
    val main = target.compilations.getByName("main")
    val benchmark = target.compilations.create("benchmark")
    benchmark.associateWith(main)
    benchmark.defaultSourceSet.kotlin.srcDirs(
        file("src/nativeBenchmark/kotlin"),
        rootDir.resolve("fork/native-benchmark/kotlin")
    )
    target.binaries.executable("timings", listOf(NativeBuildType.RELEASE)) {
        compilation = benchmark
        entryPoint = "$entryPackage.timings"
    }
    target.binaries.executable("allocations", listOf(NativeBuildType.RELEASE)) {
        compilation = benchmark
        entryPoint = "$entryPackage.allocations"
        binaryOption("gcSchedulerType", "manual")
        val program = outputFile
        val link = linkTaskProvider
        tasks.register<Exec>("checkAllocations") {
            group = "verification"
            description = "Fails when recording telemetry allocates more objects than allowed (Linux x64)."
            dependsOn(link)
            executable(program)
        }
    }
}
