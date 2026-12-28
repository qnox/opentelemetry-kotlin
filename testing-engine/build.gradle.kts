/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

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
            "me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi",
        )
    }
    sourceSets {
        commonMain {
            dependencies {
                api(project(":engine"))
            }
        }
        commonTest {
            dependencies {
                implementation(libs.kotlinx.coroutines.test)
            }
        }
    }
}
