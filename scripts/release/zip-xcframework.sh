#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by build-kalium-unified.yml step "Post-build — zip XCFramework".
# Reads: ARTIFACT_NAME, XCFRAMEWORK_DIR.
set -e

if [ ! -d "$XCFRAMEWORK_DIR" ]; then
  echo "::error::XCFramework not found at $XCFRAMEWORK_DIR"
  exit 1
fi
ARTIFACT_DIR="release/$ARTIFACT_NAME"
mkdir -p "$ARTIFACT_DIR"
PARENT_DIR=$(dirname "$XCFRAMEWORK_DIR")
FRAMEWORK_NAME=$(basename "$XCFRAMEWORK_DIR")
(cd "$PARENT_DIR" && zip -rXq "${FRAMEWORK_NAME}.zip" "$FRAMEWORK_NAME")
mv "${PARENT_DIR}/${FRAMEWORK_NAME}.zip" "$ARTIFACT_DIR/"
