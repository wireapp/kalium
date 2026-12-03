#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by build-kalium-unified.yml step "Post-build — collect file artifacts".
# Reads: ARTIFACT_GLOB, ARTIFACT_NAME.
set -e

ARTIFACT_DIR="release/$ARTIFACT_NAME"
mkdir -p "$ARTIFACT_DIR"
IFS=' ' read -ra GLOBS <<< "$ARTIFACT_GLOB"
for glob in "${GLOBS[@]}"; do
  dir=$(dirname "$glob")
  pattern=$(basename "$glob")
  find "$dir" -maxdepth 1 -name "$pattern" -exec cp {} "$ARTIFACT_DIR/" \;
done
test -n "$(ls -A "$ARTIFACT_DIR")"
