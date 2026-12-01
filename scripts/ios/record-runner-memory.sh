#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by gradle-ios-tests.yml step "Record runner memory in the background".
# Reads: nothing from the environment.
set -e

mkdir -p build/ci
# The runner stops this process when the job ends.
nohup bash -c 'while true; do
  date -u
  sysctl vm.swapusage
  vm_stat
  ps -axo pid,ppid,%cpu,rss,comm | sort -k4 -nr | head -15
  sleep 60
done' \
  > build/ci/ios-runner-memory.log 2>&1 &
