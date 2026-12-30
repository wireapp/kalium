#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by gradle-android-instrumented-tests.yml step "Prebuild Android test APKs".
# Reads: GITHUB_EVENT_NAME, RUN_ALL_DEVICE_TESTS.
set -e

# Build/dex/package test APKs before starting the emulator, so QEMU does not compete with the heaviest Android build work.
if [[ "$GITHUB_EVENT_NAME" == "push" || "${RUN_ALL_DEVICE_TESTS:-}" == "true" ]]; then
  # Develop (or a run forced to the complete suite) needs every APK.
  ./gradlew packageAndroidDeviceTest
else
  # Same selection as the emulator step below, so only the APKs that will run are built.
  # In "run all" mode the selection file lists every module, so no special case is needed.
  ./gradlew connectedAndroidOnlyAffectedTest --list-only
  package_tasks=()
  while IFS= read -r task; do
    [[ -z "$task" ]] || package_tasks+=("${task%connectedAndroidDeviceTest}packageAndroidDeviceTest")
  done < build/affected-tests/connectedAndroidOnlyAffectedTest.txt
  if (( ${#package_tasks[@]} > 0 )); then
    ./gradlew "${package_tasks[@]}"
  else
    echo "No affected modules, no test APK to build."
  fi
fi
# Stop prebuild daemons before booting the emulator to free memory/CPU for the connected test phase.
./gradlew --stop
