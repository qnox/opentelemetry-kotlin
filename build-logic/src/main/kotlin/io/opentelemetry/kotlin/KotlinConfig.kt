// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin

import org.gradle.api.Project
import org.gradle.kotlin.dsl.exclude
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.KotlinCommonCompilerOptions
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

private val KOTLIN_VERSION = KotlinVersion.KOTLIN_2_0

/** The fork's own modules need atomics that older standard libraries lack. Upstream's KLIBs need Kotlin 2.4 too. */
private val FORK_KOTLIN_VERSION = KotlinVersion.KOTLIN_2_4
private const val JDK_VERSION = 11

fun Project.configureKotlin(
    kotlin: KotlinMultiplatformExtension
) {
    val kotlinVersion = minKotlinVersion()
    kotlin.apply {
        jvmToolchain(JDK_VERSION)
        compilerOptions.configureCompiler(kotlinVersion)
        jvm {
            compilerOptions.configureCompiler(kotlinVersion)
        }

        if (!project.isJvmAndroidModule()) {
            configureNonJvmTargets()
        }

        sourceSets.apply {
            applyForkHierarchy()

            getByName("commonMain").apply {
                dependencies {
                    implementation("org.jetbrains.kotlin:kotlin-stdlib:${kotlinVersion.version}.0")
                    // add dependencies here
                }
            }
            getByName("commonTest").apply {
                dependencies {
                    implementation("org.jetbrains.kotlin:kotlin-test") {
                        exclude(group = "junit")
                        exclude(group = "org.junit")
                    }
                }
            }

            val jvmAndAndroidMain = create("jvmAndAndroidMain").apply {
                dependsOn(commonMain.get())
            }
            getByName("androidMain").apply {
                dependsOn(jvmAndAndroidMain)
            }
            getByName("jvmMain").apply {
                dependsOn(jvmAndAndroidMain)
            }

            if (!project.isJvmAndroidModule()) {
                // shared by every target except JS
                val nonJsMain = create("nonJsMain").apply {
                    dependsOn(commonMain.get())
                }
                jvmAndAndroidMain.dependsOn(nonJsMain)
                getByName("nativeMain").apply {
                    dependsOn(nonJsMain)
                }
            }
        }
        compilerOptions {
            configureCompiler(kotlinVersion)
        }
    }
}

/**
 * Declares every target other than JVM and Android. This is the single place to add a new target.
 */
private fun KotlinMultiplatformExtension.configureNonJvmTargets() {
    js {
        nodejs()
        browser {
            testTask {
                // disable browser tests, as nodejs is enough
                enabled = false
            }
        }
    }

    // assume that consumers depend on the published klibs and link their own frameworks
    iosArm64()
    iosSimulatorArm64()
    tvosArm64()
    tvosSimulatorArm64()

    linuxX64()
    linuxArm64()

    // added by the fork
    macosArm64()
    @Suppress("DEPRECATION") // still supported, but a future Kotlin release removes Intel macOS
    macosX64()
    mingwX64()
}

/**
 * The default hierarchy plus two groups that the macOS and Windows targets need:
 * `posix` for code that uses pthreads and other POSIX types, which Windows declares differently, and
 * `uikit` for code that is specific to iOS and tvOS apps rather than to every Apple platform.
 */
@OptIn(ExperimentalKotlinGradlePluginApi::class)
private fun KotlinMultiplatformExtension.applyForkHierarchy() {
    applyDefaultHierarchyTemplate {
        common {
            group("native") {
                group("posix") {
                    group("apple") {
                        group("uikit") {
                            withIos()
                            withTvos()
                        }
                    }
                    group("linux")
                }
            }
        }
    }
}

fun Project.minKotlinVersion(): KotlinVersion = if (isForkModule()) {
    FORK_KOTLIN_VERSION
} else {
    KOTLIN_VERSION
}

fun KotlinCommonCompilerOptions.configureCompiler(kotlinVersion: KotlinVersion) {
    allWarningsAsErrors.set(true)
    apiVersion.set(kotlinVersion)
    languageVersion.set(kotlinVersion)
    freeCompilerArgs.addAll("-Xexpect-actual-classes", "-Xsuppress-version-warnings")
}
