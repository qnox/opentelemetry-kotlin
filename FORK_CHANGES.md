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

`.github/workflows/publish.yml` publishes to `https://maven.infragnite.dev/hosted/maven`, which needs a token to read, when
`version` in `gradle.properties` changes. Only binaries are published, no source jars; each jar, the javadoc jar of every
module included, contains the license. `fork/published-test` is a program that uses the result.

## Upstream files that were changed

Changed source files carry a notice in their first line.

| File | Change |
|---|---|
| `build-logic/.../NativeBenchmark.kt` | added: builds the benchmarks |
| `build-logic/.../KotlinConfig.kt` | targets macosArm64, macosX64 and mingwX64; source set groups `posix` and `uikit` |
| `build-logic/.../AppleTestConfig.kt`, `NativeTestConfig.kt` | run macOS and Windows tests on those hosts |
| `build-logic/.../ModuleBehavior.kt`, `DetektConfig.kt`, `KotlinAndroidTargetConfig.kt`, `KotlinConfig.kt` | the fork's own modules: Kotlin 2.4 and their own style rules |
| `settings.gradle.kts` | the fork's own modules |
| `build-logic/.../PublishConfig.kt`, `BuildPlugin.kt` | the fork's group and links, no source jars, the license in each jar, the official capabilities, and the repository of the property `hosted.repository` |
| `gradle.properties`, `gradle/libs.versions.toml` | version; Ktor's WinHttp engine; OTLP message classes for tests; kotlin-logging and Logback |
| `exporters-otlp/build.gradle.kts` | WinHttp on Windows; the engine |
| `exporters-otlp`: `OtlpClient`, `OtlpHttp...Exporter` | also send requests that the engine encoded |
| `implementation`: `metrics`, `MeterProviderConfigImpl`, `MetricsConfig` | metrics are recorded and exported, by the engine; upstream 0.12.0 records nothing |
| `implementation`: `LoggerImpl`, `LoggerProviderImpl`, `TracerProviderImpl`, `ParentBasedSampler`, `IdGeneratorImpl`, `OpenTelemetryImplEntrypoint` | the engine records spans and logs, see "Spans and logs" |
| `implementation`: `LogRecordModel` | one small object for each record; `ReadWriteLogRecordImpl` deleted |
| `implementation`: `TracerImpl`, `SpanModel`, `CreatedSpan`, `ReadWriteSpanImpl`, `SpanDataSnapshot`, `SpanEventImpl` | deleted: the engine makes all spans. Decisions about ids and sampling are in `SpanDecisions` |
| `implementation` tests | make spans through `TestTracers.kt`; `SpanModelTest` deleted with its class |
| `exporters-core`: `BatchSpanProcessorImpl`, `BatchLogRecordProcessorImpl` | tells the engine its settings when the exporter takes encoded requests |
| `gradle-integration-test` fixtures | the fork's group |
| `*/api/*.klib.api` | the new targets in the target lists, no other change |
| `.github/workflows` | upstream's release, publishing, labelling and update workflows removed; `fork-ci.yml` and `publish.yml` added |
| `.gitattributes` | added: Windows checkouts keep LF, because tests compare output with fixture files |

Moved without a change to their content:

| From | To | Why |
|---|---|---|
| `platform-implementations` `nativeMain`: `ReentrantReadWriteLock`, `ClockImpl` | `posixMain` | Windows declares pthread and timespec types differently |
| `platform-implementations` `appleMain`, `appleTest`: `EnvVar` | `uikitMain`, `uikitTest` | macOS programs can read environment variables |
| `config` `appleTest`: `PlatformEnvVarReaderTest` | `uikitTest` | same |
| `resource-detectors` `appleMain`, `appleTest` | `uikitMain`, `uikitTest` | macOS has no UIKit |

## The fork's own modules

They set `io.opentelemetry.kotlin.forkModule=true` in their `gradle.properties`.

| Module | Contents |
|---|---|
| `engine` | records and exports telemetry with few allocations; its API is for `implementation-engine`, not for programs |
| `implementation-engine` | what `implementation` uses to record into that engine, and additions to the API |
| `logging-appenders` | sends what a program logs with kotlin-logging or Logback to OpenTelemetry |
| `testing-engine` | reads back what a program recorded, including metrics |

## Metrics

Upstream 0.12.0 has no option for a metric exporter and no counters or histograms. The fork adds them as extension functions
in `me.qnox.opentelemetry.kotlin.official`, so that no signature changes:

```kotlin
val otel = createOpenTelemetry {
    meterProvider { export(interval = 30.seconds) { otlpHttpMetricExporter() } }
}
val requests = otel.meterProvider.getMeter("shop").createLongCounter("requests")
```

The OTLP exporter gets the bytes that the engine encodes. Any other `MetricExporter` gets `MetricData`. All values are
cumulative and histograms have explicit buckets: an exporter that asks for something else gets a warning through the error
handler. Upstream 0.12.0 accepts `temporalityPreference` and `defaultHistogramAggregation` in `otlpHttpMetricExporter`, but
no program could use them: its meter provider takes no exporter, and its instruments record nothing.

## Spans and logs

With `batchSpanProcessor(otlpHttpSpanExporter())` or `batchLogRecordProcessor(otlpHttpLogRecordExporter())` the engine
encodes each span when it ends and each record in the call that emits it, and the exporter sends those bytes. Any other
processor or exporter gets the span or record itself through the official interfaces. A span keeps its attributes, events and
links encoded, and decodes them when the processor reads them. Tests compare the two ways field by field: `EncodedSpansTest`
and `EncodedLogsTest`.

Samplers and id generators that a program wrote work with both. The default ones are not asked for each span: the engine
does the same itself.

What differs from upstream with a processor that the program wrote:

- Attributes that were set with `setAnyValueAttribute` read back as plain values and lists.
- An attribute that is set again moves to the end.
- The context of a link is an equal copy of the one that was passed.
- Some texts in error reports name the block that failed instead of the internal function.

What differs from upstream when the engine encodes:

- The engine counts bytes. A span or record counts as 2 KiB of the configured queue and 1 KiB of a batch.
- Requests that are sent at the same time count as one failure when they fail together. After a failure one request tries whether the
  server works again before the others follow.
- `exception.stacktrace` of a log record has the stack frames on every platform. Upstream leaves them out on Native and JS.
- A span cannot be cast to `ReadableSpan`, because its data is already encoded.
- The metrics `otel.sdk.span.dropped`, `otel.sdk.log.dropped` and `otel.sdk.export.failed` count what is lost.

## Speed and allocations

`src/nativeBenchmark` of `engine` and `implementation` builds two programs for Linux x64 with the code in
`fork/native-benchmark`. `./gradlew checkAllocations` counts the objects that each operation allocates and fails when
there are more than `AllowedObjects.kt` lists. With a processor that the program wrote itself, a span needs one
object, one more with attributes, and a log record one. What the processor reads or exports costs extra. `timings` prints nanoseconds: `./gradlew
:implementation:linkTimingsReleaseExecutableLinuxX64`, then run `timings.kexe [filter] [threads]`.

## New files

Files under `fork/`, and the `macosMain`, `macosTest`, `mingwMain` and `mingwTest` source sets.
