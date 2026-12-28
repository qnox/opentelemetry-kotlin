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
        optIn.add("io.opentelemetry.kotlin.ExperimentalApi")
    }
    sourceSets {
        commonMain {
            dependencies {
                api(project(":api"))
                api(libs.kotlin.logging)
            }
        }
        commonTest {
            dependencies {
                implementation(project(":implementation"))
                implementation(project(":exporters-core"))
                implementation(project(":exporters-in-memory"))
                implementation(libs.kotlinx.coroutines.test)
            }
        }
        jvmMain {
            dependencies {
                // Only for programs that log through it, which bring their own version.
                compileOnly(libs.logback.classic)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.logback.classic)
            }
        }
    }
}
