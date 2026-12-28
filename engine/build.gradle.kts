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
                api(libs.kotlinx.coroutines)
                implementation(project(":platform-implementations"))
            }
        }
        commonTest {
            dependencies {
                implementation(libs.kotlinx.coroutines.test)
            }
        }
        jvmTest {
            dependencies {
                // the official message classes, to check the bytes that our encoder writes
                implementation(libs.opentelemetry.proto)
            }
        }
    }
}

configureNativeBenchmark("me.qnox.opentelemetry.kotlin.sdk.benchmark")
