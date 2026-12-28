#!/usr/bin/env bash
# Copyright 2026 Anton Efimchuk
# SPDX-License-Identifier: Apache-2.0
#
# Fails if the public API of an upstream module differs from the upstream release this branch is based on.
# The ABI check of the build compares the code with the dumps; this compares the dumps with upstream's.
set -euo pipefail
cd "$(dirname "$0")/.."
base=$(sed -n 's/^upstream.commit=//p' fork/upstream.properties)
status=0
while read -r dump; do
  if [[ ! -f $dump ]]; then
    echo "$dump: deleted"; status=1; continue
  fi
  case $dump in
    # the targets the fork adds appear in the target lists of these dumps, so only the declarations are compared
    *.klib.api) filter=(sed -E '/^\/\/ (Targets|Alias):/d') ;;
    *) filter=(cat) ;;
  esac
  if ! difference=$(diff <(git show "$base:$dump" | "${filter[@]}") <("${filter[@]}" "$dump")); then
    echo "$dump: differs from upstream"; echo "$difference"; status=1
  fi
done < <(git ls-tree -r --name-only "$base" | grep -E '/api/.*\.api$')
exit $status
