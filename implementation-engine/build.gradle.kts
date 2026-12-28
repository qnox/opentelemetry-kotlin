/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

import io.opentelemetry.kotlin.configureNativeBenchmark

plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("io.opentelemetry.kotlin.build-logic")
    id("signing")
    id("com.vanniktech.maven.publish")
}

kotlin {
    compilerOptions {
        optIn.addAll(
            "kotlin.concurrent.atomics.ExperimentalAtomicApi",
            "me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi",
        )
    }
    sourceSets {
        commonMain {
            dependencies {
                api(project(":api"))
                api(project(":engine"))
                api(project(":sdk-api"))
                implementation(project(":error-handling"))
                implementation(project(":noop"))
            }
        }
        // the tests block their thread, which JS cannot do
        val nonJsTest = create("nonJsTest") {
            dependsOn(commonTest.get())
            dependencies {
                implementation(project(":context-threadlocal"))
                implementation(project(":instrumentation:instrumentation-ktor-client"))
                implementation(libs.kotlinx.coroutines)
                implementation(libs.ktor.client.mock)
            }
        }
        nativeTest { dependsOn(nonJsTest) }
        jvmTest {
            dependsOn(nonJsTest)
            dependencies {
                // the official message classes, to check the bytes that our encoder writes
                implementation(libs.opentelemetry.proto)
            }
        }
    }
}

configureNativeBenchmark("me.qnox.opentelemetry.kotlin.official.benchmark")
