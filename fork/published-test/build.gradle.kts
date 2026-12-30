/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

// A program that uses the fork as published.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

val forkGroup = "me.qnox.opentelemetry.kotlin"
val forkVersion = providers.gradleProperty("forkVersion").get()

kotlin {
    jvm { mainRun { mainClass = "MainKt" } }
    linuxX64 { binaries.executable() }
    // Only the compiler reads these: programs for them run elsewhere.
    macosArm64()
    mingwX64()
    js { nodejs() }

    sourceSets.commonMain.dependencies {
        listOf("api", "implementation", "implementation-engine", "exporters-core", "exporters-otlp", "logging-appenders").forEach {
            implementation("$forkGroup:$it:$forkVersion")
        }
    }
}

tasks.register("publishedTest") {
    group = "verification"
    description = "Runs the program on the JVM and on Linux, and compiles it for other platforms."
    dependsOn("jvmRun", "runDebugExecutableLinuxX64", "compileKotlinMacosArm64", "compileKotlinMingwX64", "compileKotlinJs")
}
