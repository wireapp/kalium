#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by build-kalium-unified.yml step "Build summary".
# Reads: ARTIFACT_NAME, ATTESTATION_URL, GITHUB_STEP_SUMMARY, GRADLE_TASKS, PLATFORM.
set -e

echo "## Build Summary — $PLATFORM" >> $GITHUB_STEP_SUMMARY
echo "**Artifact**: $ARTIFACT_NAME" >> $GITHUB_STEP_SUMMARY
echo "**Gradle tasks**: \`$GRADLE_TASKS\`" >> $GITHUB_STEP_SUMMARY
echo "**Checksums**: \`$ARTIFACT_NAME-SHA256SUMS.txt\`" >> $GITHUB_STEP_SUMMARY
echo "**Attestation**: $ATTESTATION_URL" >> $GITHUB_STEP_SUMMARY
echo "**Generated files**:" >> $GITHUB_STEP_SUMMARY
ls "release/$ARTIFACT_NAME/" | while read file; do
  echo "- \`$file\`" >> $GITHUB_STEP_SUMMARY
done
