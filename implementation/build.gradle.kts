// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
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
        optIn.add("me.qnox.opentelemetry.kotlin.spi.TelemetryEngineApi")
    }
    sourceSets {
        commonMain {
            dependencies {
                api(project(":sdk-api"))
                api(project(":api-ext"))
                api(project(":noop"))
                api(project(":exporters-core"))
                api(project(":implementation-engine"))
                implementation(project(":sdk-common"))
                implementation(project(":config"))
                implementation(project(":context-single-slot"))
                implementation(project(":propagation-utils"))
                implementation(project(":config-dsl"))
                implementation(project(":model"))
                implementation(project(":platform-implementations"))
                implementation(project(":platform-io"))
                implementation(project(":semconv"))
                implementation(libs.kotlinx.coroutines)
            }
        }
        commonTest {
            dependencies {
                implementation(project(":test-fakes"))
                implementation(project(":context-threadlocal"))
                implementation(project(":integration-test"))
                implementation(project(":serializable-models"))
                implementation(project(":exporters-protobuf"))
                implementation(libs.kotlinx.coroutines.test)
            }
        }
        getByName("linuxTest") {
            dependencies {
                implementation(project(":exporters-in-memory"))
                implementation(project(":resource-detectors"))
            }
        }
        jvmTest {
            dependencies {
                implementation(project(":compat"))
                implementation(project(":java-typealiases"))
                implementation(project(":integration-test"))
                implementation(project.dependencies.platform(libs.opentelemetry.bom))
                implementation(libs.opentelemetry.api)
                implementation(libs.opentelemetry.sdk)
                // the official message classes, to check the bytes that the engine writes
                implementation(libs.opentelemetry.proto)
            }
        }
    }
}

configureNativeBenchmark("me.qnox.opentelemetry.kotlin.official.benchmark")
