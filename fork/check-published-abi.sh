#!/usr/bin/env bash
# Copyright 2026 Anton Efimchuk
# SPDX-License-Identifier: Apache-2.0
#
# Compares the built JVM jars and linuxX64 KLIBs of the public modules with the artifacts upstream published for the
# release this branch is based on. Run it after `./gradlew jvmJar compileKotlinLinuxX64`.
set -euo pipefail
cd "$(dirname "$0")/.."
root=$PWD
upstream=$(sed -n 's/^upstream.version=//p' fork/upstream.properties)
version=$(sed -n 's/^version=//p' gradle.properties)
kotlin=$(sed -n 's/^kotlin = "\(.*\)"/\1/p' gradle/libs.versions.toml)
maven=${MAVEN_CENTRAL:-https://repo.maven.apache.org/maven2}/io/opentelemetry/kotlin
klib_tool=$(ls -d "$HOME"/.konan/kotlin-native-prebuilt-*-"$kotlin"/bin/run_konan)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

jvm_abi() {
  # Only the classes of the API dump: Kotlin's internal ones are public in a jar too, and those may change.
  sed -nE 's/^[a-z].* (class|interface) ([^ ]+) .*/\2/p' "$work/dump" | sort > "$work/classes"
  xargs -d '\n' -a "$work/classes" javap -protected -s -constants -cp "$1" | grep -v '^Compiled from'
}
klib_abi() { "$klib_tool" klib dump-abi "$1"; }

status=0
compare() { # name, abi function, published file, built file
  if [[ ! -e $4 ]]; then echo "$1: not built ($4)"; status=1; return; fi
  "$2" "$3" > "$work/published" 2> "$work/log" || { cat "$work/log"; exit 1; }
  "$2" "$4" > "$work/built" 2> "$work/log" || { cat "$work/log"; exit 1; }
  [[ -s $work/published ]] || { echo "$1: empty dump"; exit 1; }
  if diff "$work/published" "$work/built" > "$work/diff"; then
    echo "$1: same"
  else
    echo "$1: DIFFERENT"; head -40 "$work/diff"; status=1
  fi
}

for dumps in */api/jvm instrumentation/*/api/jvm; do
  path=${dumps%/api/jvm}
  module=${path##*/}
  curl -sfL --retry 5 --retry-all-errors "$maven/$module-jvm/$upstream/$module-jvm-$upstream.jar" -o "$work/published.jar"
  cat "$dumps"/*.api > "$work/dump"
  [[ -s $work/dump ]] || continue
  compare "$module (JVM)" jvm_abi "$work/published.jar" "$root/$path/build/libs/$module-jvm-$version.jar"
  if [[ -f $path/api/$module.klib.api ]]; then
    curl -sfL --retry 5 --retry-all-errors "$maven/$module-linuxx64/$upstream/$module-linuxx64-$upstream.klib" -o "$work/published.klib"
    compare "$module (linuxX64)" klib_abi "$work/published.klib" "$root/$path/build/classes/kotlin/linuxX64/main/klib/$module"
  fi
done
exit $status
