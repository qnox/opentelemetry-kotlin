// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
plugins {
    kotlin("multiplatform")
    id("com.android.kotlin.multiplatform.library")
    id("io.opentelemetry.kotlin.build-logic")
    id("signing")
    id("com.vanniktech.maven.publish")
}

kotlin {
    compilerOptions {
        optIn.add("me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi")
    }
    sourceSets {
        commonMain {
            dependencies {
                api(project(":sdk-api"))
                implementation(project(":sdk-common"))
                implementation(project(":engine"))
                implementation(project(":platform-implementations"))
                implementation(project(":platform-io"))
                implementation(libs.kotlinx.coroutines)
            }
        }
        commonTest {
            dependencies {
                implementation(project(":test-fakes"))
                implementation(libs.kotlin.test)
                implementation(libs.kotlinx.coroutines.test)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }
    }
}
