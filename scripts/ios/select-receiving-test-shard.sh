#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by gradle-ios-tests.yml step "Select receiving test shard".
# Reads: KALIUM_IOS_SIMULATOR_UDID, RECEIVING_TEST_SHARDS, TEST_SHARD.
set -e

entries=$(grep -cE '^ *- \{ name: receiving-[0-9]+, shard: receiving, test-shard:' .github/workflows/gradle-ios-tests.yml)
if [[ "$entries" != "$RECEIVING_TEST_SHARDS" ]]; then
  echo "::error::RECEIVING_TEST_SHARDS is $RECEIVING_TEST_SHARDS but the matrix has $entries receiving entries."
  exit 1
fi
python3 scripts/ios-test-shard.py --udid "$KALIUM_IOS_SIMULATOR_UDID" \
  --binary domain/messaging/receiving/build/bin/iosSimulatorArm64/debugTest/test.kexe \
  --shards "$RECEIVING_TEST_SHARDS" --shard "$TEST_SHARD" --output build/ci/ios-test-shard.txt
