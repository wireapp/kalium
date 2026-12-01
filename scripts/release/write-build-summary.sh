#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by build-kalium-unified.yml step "Build summary".
# Reads: ARTIFACT_NAME, ATTESTATION_URL, GITHUB_STEP_SUMMARY, GRADLE_TASKS, PLATFORM.
set -e

{
  echo "## Build Summary — $PLATFORM"
  echo "**Artifact**: $ARTIFACT_NAME"
  echo "**Gradle tasks**: \`$GRADLE_TASKS\`"
  echo "**Checksums**: \`$ARTIFACT_NAME-SHA256SUMS.txt\`"
  echo "**Attestation**: $ATTESTATION_URL"
  echo "**Generated files**:"
  # The release folder holds only files this workflow names, so ls output is safe to read.
  # shellcheck disable=SC2012
  ls "release/$ARTIFACT_NAME/" | while read -r file; do
    echo "- \`$file\`"
  done
} >> "$GITHUB_STEP_SUMMARY"
