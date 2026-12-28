/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

// A program that uses the official integrations as published, with the fork's build of the API below them.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val officialGroup = "io.opentelemetry.kotlin"
val forkGroup = "me.qnox.opentelemetry.kotlin"
val officialVersion = "0.12.0"
val forkVersion = providers.gradleProperty("forkVersion").get()

// the rule a consumer of the fork needs
val rebuiltModules = listOf("api", "error-handling", "platform-implementations", "propagation-utils")
configurations.configureEach {
    resolutionStrategy.dependencySubstitution {
        rebuiltModules.forEach {
            substitute(module("$officialGroup:$it")).using(module("$forkGroup:$it:$forkVersion"))
        }
    }
}

kotlin {
    jvm { mainRun { mainClass = "MainKt" } }
    linuxX64 { binaries.executable() }
    sourceSets.commonMain.dependencies {
        implementation("$forkGroup:api:$forkVersion")
        implementation("$officialGroup:instrumentation-ktor-client:$officialVersion")
        implementation("$officialGroup:implementation:$officialVersion")
        implementation("$officialGroup:exporters-in-memory:$officialVersion")
        implementation(libs.ktor.client.mock)
    }
}

val nativeLibraries = configurations.named("linuxX64CompileKlibraries").map { it.incoming.artifacts }
val checkNativeLibraries = tasks.register("checkNativeLibraries") {
    val ids = nativeLibraries.flatMap { it.resolvedArtifacts }.map { all -> all.map { it.id.componentIdentifier.displayName } }
    val rebuilt = rebuiltModules.map { "$officialGroup:$it-linuxx64:" }
    val expected = rebuiltModules.map { "$forkGroup:$it-linuxx64:" }
    doLast {
        val names = ids.get()
        check(rebuilt.none { module -> names.any { it.startsWith(module) } }) { "official copies are present: $names" }
        check(expected.all { module -> names.any { it.startsWith(module) } }) { "fork copies are missing: $names" }
    }
}

tasks.register("substitutionTest") {
    group = "verification"
    description = "Runs the program on the JVM and on Linux."
    dependsOn("jvmRun", "runDebugExecutableLinuxX64", checkNativeLibraries)
}
