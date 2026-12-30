/*
 * Copyright 2026 Anton Efimchuk
 * SPDX-License-Identifier: Apache-2.0
 */

import org.gradle.authentication.http.BasicAuthentication

pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository {
                // a directory, or a URL that needs a token
                maven(providers.gradleProperty("forkRepository").get()) {
                    if (url.scheme != "file") {
                        credentials {
                            username = "ci"
                            password = providers.environmentVariable("PACKAGE_PUBLISH_TOKEN").get()
                        }
                        authentication.create("basic", BasicAuthentication::class.java)
                    }
                }
            }
            filter { includeGroup("me.qnox.opentelemetry.kotlin") }
        }
        mavenCentral()
    }
    versionCatalogs { create("libs") { from(files("../../gradle/libs.versions.toml")) } }
}

rootProject.name = "published-test"
