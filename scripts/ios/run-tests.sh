#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by gradle-ios-tests.yml step "iOS Tests".
# Reads: KALIUM_IOS_SIMULATOR_UDID, RUNNER_TEMP, TEST_SHARD.
set -e

test_tasks=()
while IFS= read -r task; do
  [[ -z "$task" ]] || test_tasks+=("$task")
done < build/ci/ios-test-tasks.txt
shard_args=()
[[ -z "$TEST_SHARD" ]] || shard_args=("-PreceivingIosTestShardFile=build/ci/ios-test-shard.txt")
# Receiving's X.509 tests call a local test CA that the booted simulator must trust.
"$RUNNER_TEMP/ios-tests-venv/bin/python" nse/scripts/with-x509-fixture.py "$KALIUM_IOS_SIMULATOR_UDID" \
  ./gradlew --console=plain -Dorg.gradle.logging.level=lifecycle \
  -Dorg.gradle.jvmargs="-Xmx1g -XX:+UseParallelGC" --profile --continue "${shard_args[@]}" "${test_tasks[@]}"
