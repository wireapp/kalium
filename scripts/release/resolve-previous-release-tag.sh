#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by generate-changelog.yml step "Set previous Git tag".
# Reads: CURRENT_TAG, GITHUB_ENV.
# The repository also carries android-v* and backup/* tags, often on the same commit,
# so only stable vX.Y.Z tags reachable from CURRENT_TAG are candidates.
set -euo pipefail

previous_tag=""
while IFS= read -r tag; do
  if [[ "$tag" == "$CURRENT_TAG" ]]; then
    break
  fi
  previous_tag="$tag"
done < <(git tag --merged "$CURRENT_TAG" --sort=v:refname --list 'v*' | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$')

if [[ -z "$previous_tag" ]]; then
  echo "::error::No stable release tag precedes $CURRENT_TAG."
  exit 1
fi

echo "PREVIOUS_TAG=$previous_tag" >> "$GITHUB_ENV"
