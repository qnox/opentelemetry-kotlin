# Changes in this fork

This is a fork of [opentelemetry-kotlin](https://github.com/open-telemetry/opentelemetry-kotlin), maintained by
Anton Efimchuk. It is not an OpenTelemetry project release.

- **The public API is upstream's.** Packages and signatures of upstream modules do not change, so integrations compiled
  against the official artifacts work with the fork's. `fork/check-api-dumps.sh` compares the API dumps with upstream's,
  `fork/check-published-abi.sh` compares the built artifacts with the published ones,
  and `fork/check-substitution.sh` runs a published integration on the fork's build.
- **Base:** upstream 0.12.0, commit `1ee8769f` (see `fork/upstream.properties`). `main` mirrors upstream.
- **Coordinates:** group `me.qnox.opentelemetry.kotlin`, artifact names as upstream, version `<upstream>-qnox.<n>`.
  Each target module declares the Gradle capability of the official module it rebuilds.
- **KLIB unique names** must stay `opentelemetry-kotlin:<module>`, because integrations refer to them. They come from the
  root project's name and the module path: do not rename either and do not set `group`.

A program that uses the fork together with integrations built for the official library needs a dependency substitution
rule. `fork/substitution-test/build.gradle.kts` contains it.

## Upstream files that were changed

Changed source files carry a notice in their first line.

| File | Change |
|---|---|
| `build-logic/.../KotlinConfig.kt` | targets macosArm64, macosX64 and mingwX64; source set groups `posix` and `uikit` |
| `build-logic/.../AppleTestConfig.kt`, `NativeTestConfig.kt` | run macOS and Windows tests on those hosts |
| `build-logic/.../PublishConfig.kt`, `BuildPlugin.kt` | the fork's group and the official capabilities |
| `gradle.properties`, `gradle/libs.versions.toml` | version; Ktor's WinHttp engine |
| `exporters-otlp/build.gradle.kts` | WinHttp on Windows |
| `gradle-integration-test` fixtures | the fork's group |
| `*/api/*.klib.api` | the new targets in the target lists, no other change |
| `.github/workflows` | upstream's release, publishing, labelling and update workflows removed; `fork-ci.yml` added |
| `.gitattributes` | added: Windows checkouts keep LF, because tests compare output with fixture files |

Moved without a change to their content:

| From | To | Why |
|---|---|---|
| `platform-implementations` `nativeMain`: `ReentrantReadWriteLock`, `ClockImpl` | `posixMain` | Windows declares pthread and timespec types differently |
| `platform-implementations` `appleMain`, `appleTest`: `EnvVar` | `uikitMain`, `uikitTest` | macOS programs can read environment variables |
| `config` `appleTest`: `PlatformEnvVarReaderTest` | `uikitTest` | same |
| `resource-detectors` `appleMain`, `appleTest` | `uikitMain`, `uikitTest` | macOS has no UIKit |

## New files

Files under `fork/`, and the `macosMain`, `macosTest`, `mingwMain` and `mingwTest` source sets.
