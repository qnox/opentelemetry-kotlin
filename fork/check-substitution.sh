#!/usr/bin/env bash
# Copyright 2026 Anton Efimchuk
# SPDX-License-Identifier: Apache-2.0
#
# Publishes the API modules to a temporary repository and runs programs built from the official integrations on them.
set -euo pipefail
cd "$(dirname "$0")/.."
version=$(sed -n 's/^version=//p' gradle.properties)
repository=$(mktemp -d)
trap 'rm -rf "$repository"' EXIT
tasks=()
for module in api error-handling platform-implementations propagation-utils; do
  for publication in KotlinMultiplatform Jvm LinuxX64; do
    tasks+=(":$module:publish${publication}PublicationToMavenLocal")
  done
done
./gradlew "${tasks[@]}" -PsnapshotPublish=false -Psigning.skip=true "-Dmaven.repo.local=$repository" "$@"
./gradlew -p fork/substitution-test substitutionTest "-PforkRepository=$repository" "-PforkVersion=$version" "$@"
