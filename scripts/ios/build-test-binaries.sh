#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by gradle-ios-tests.yml step "Build iOS test binaries".
# Reads: GITHUB_OUTPUT, IOS_TEST_SHARD, RUN_ALL_TESTS.
set -e

gradle_args=(--console=plain -Dorg.gradle.logging.level=lifecycle --profile)
selection_args=("--ios-shard=$IOS_TEST_SHARD")
if [[ "$RUN_ALL_TESTS" == "true" ]]; then
  selection_args+=(--all-modules)
fi
# Finish selection before building, so one Gradle daemon can be reused.
./gradlew "${gradle_args[@]}" iOSOnlyAffectedTest --list-only "${selection_args[@]}"
cp build/affected-tests/iOSOnlyAffectedTest.txt build/ci/ios-test-tasks.txt

link_tasks=()
while IFS= read -r task; do
  [[ -z "$task" ]] || link_tasks+=("${task%iosSimulatorArm64Test}linkDebugTestIosSimulatorArm64")
done < build/ci/ios-test-tasks.txt
if (( ${#link_tasks[@]} > 0 )); then
  ./gradlew "${gradle_args[@]}" "${link_tasks[@]}"
  echo "has-tests=true" >> "$GITHUB_OUTPUT"
fi
# Release the daemon heap for the simulator. The test run only executes the linked binaries.
./gradlew --stop
