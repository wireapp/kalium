#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by build-kalium-unified.yml step "Post-build — generate checksums".
# Reads: ARTIFACT_NAME.
set -e

ARTIFACT_DIR="release/$ARTIFACT_NAME"
CHECKSUM_FILE="$ARTIFACT_NAME-SHA256SUMS.txt"

(
  cd "$ARTIFACT_DIR"
  shopt -s nullglob
  files=(./*)
  filtered=()

  for file in "${files[@]}"; do
    base_name=$(basename "$file")
    if [ -f "$file" ] && [ "$base_name" != "$CHECKSUM_FILE" ]; then
      filtered+=("$file")
    fi
  done

  if [ "${#filtered[@]}" -eq 0 ]; then
    echo "::error::No artifacts found to checksum in $ARTIFACT_DIR"
    exit 1
  fi

  shasum -a 256 "${filtered[@]}" | sed 's#  \./#  #' > "$CHECKSUM_FILE"
)

test -s "$ARTIFACT_DIR/$CHECKSUM_FILE"
