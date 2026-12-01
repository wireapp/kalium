#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by check-kotlin-abi.yml step "Check Kotlin ABI (JVM and Android dumps)".
# Reads: nothing from the environment.
set -e

echo "::notice::Apple klib ABI dump is not validated on pull requests (needs macOS). The merge queue runs the full check."
# On Linux the Apple targets are unsupported, and checkKotlinAbi would fail on the inferred klib dump.
# Regenerate the dumps and compare only the JVM and Android ones with the checked-in files.
./gradlew :logic:updateKotlinAbi -Pkotlin.native.enableKlibsCrossCompilation=false
if ! git diff --exit-code -- logic/api/jvm logic/api/android; then
  echo "::error::The public JVM or Android API of logic changed. Run ./gradlew :logic:updateKotlinAbi on macOS and commit the dumps."
  exit 1
fi
