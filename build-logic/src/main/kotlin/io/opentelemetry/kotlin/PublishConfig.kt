// Modified for the me.qnox.opentelemetry.kotlin fork, see FORK_CHANGES.md.
package io.opentelemetry.kotlin

import com.vanniktech.maven.publish.MavenPublishBaseExtension
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.Project
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.tasks.GenerateModuleMetadata
import org.gradle.authentication.http.BasicAuthentication
import java.io.File

/** Maven group of the official library, whose modules this fork rebuilds. */
private const val OFFICIAL_GROUP = "io.opentelemetry.kotlin"

/** Maven group this fork publishes under. */
private const val FORK_GROUP = "me.qnox.opentelemetry.kotlin"

fun Project.configurePublishing() {
    project.pluginManager.withPlugin("com.vanniktech.maven.publish") {
        configureHostedRepository()
        val mavenPublishing = project.extensions.getByType(MavenPublishBaseExtension::class.java)

        mavenPublishing.apply {
            publishToMavenCentral(automaticRelease = true)
            if (!project.hasProperty("signing.skip")) {
                signAllPublications()
            }
            coordinates(FORK_GROUP, project.name, project.version.toString())

            pom {
                name.set("Opentelemetry Kotlin")
                description.set("An implementation of the OpenTelemetry specification as a Kotlin Multiplatform Library.")
                inceptionYear.set("2025")
                url.set("https://github.com/open-telemetry/opentelemetry-kotlin")

                licenses {
                    license {
                        name.set("Apache 2.0 License")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0")
                    }
                }
                developers {
                    developer {
                        id.set("opentelemetry")
                        name.set("OpenTelemetry")
                        url.set("https://github.com/open-telemetry/community")
                    }
                }
                scm {
                    connection.set("scm:git:github.com/open-telemetry/opentelemetry-kotlin.git")
                    developerConnection.set("scm:git:ssh://github.com/open-telemetry/opentelemetry-kotlin.git")
                    url.set("https://github.com/open-telemetry/opentelemetry-kotlin/tree/main")
                }
            }
        }
    }
}

/**
 * Adds the repository `hosted` for the Gradle property `hosted.repository`: a directory, or a URL whose password is in
 * the environment variable `PACKAGE_PUBLISH_TOKEN`.
 */
private fun Project.configureHostedRepository() {
    val address = providers.gradleProperty("hosted.repository").orNull ?: return
    extensions.getByType(PublishingExtension::class.java).repositories.maven {
        name = "hosted"
        url = uri(address)
        if (url.scheme != "file") {
            credentials {
                username = "ci"
                password = providers.environmentVariable("PACKAGE_PUBLISH_TOKEN").orNull
            }
            authentication.create("basic", BasicAuthentication::class.java)
        }
    }
}

/**
 * Declares that each published target module provides the official module it rebuilds, so that Gradle reports a
 * conflict instead of putting both copies in one program.
 */
fun Project.configureOfficialCapability() {
    if (isForkModule()) {
        return
    }
    pluginManager.withPlugin("com.vanniktech.maven.publish") {
        val libraryVariant = Regex("(.*)(Api|Runtime)Elements")
        configurations.named { libraryVariant.matches(it) }.configureEach {
            // each target is published as its own module, for example api-linuxx64
            val target = libraryVariant.matchEntire(name)!!.groupValues[1].lowercase()
            // an explicit capability replaces the implicit ones, which are therefore repeated here
            outgoing.capability("${project.group}:${project.name}:${project.version}")
            listOf(FORK_GROUP, OFFICIAL_GROUP).forEach { group ->
                outgoing.capability("$group:${project.name}-$target:${project.version}")
            }
        }
        tasks.withType(GenerateModuleMetadata::class.java).configureEach {
            doLast { removeCapabilitiesOfRedirects(outputFile.get().asFile) }
        }
    }
}

/**
 * The root module of a multiplatform library only points to the target modules, but Gradle repeats their capabilities
 * on it. The root module and the target module it points to would then conflict with each other.
 */
@Suppress("UNCHECKED_CAST")
private fun removeCapabilitiesOfRedirects(moduleMetadata: File) {
    val content = JsonSlurper().parse(moduleMetadata) as Map<String, Any>
    val variants = content["variants"] as List<MutableMap<String, Any>>
    variants.filter { "available-at" in it }.forEach { it.remove("capabilities") }
    moduleMetadata.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(content)) + "\n")
}
