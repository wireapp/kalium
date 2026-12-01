#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by release-logic-rc.yml step "Resolve Maven version"; release-logic-artifacts.yml step "Resolve Maven version".
# Reads: GITHUB_ENV, INPUT_TAG_NAME.
set -e

case "$INPUT_TAG_NAME" in
  v*) version="${INPUT_TAG_NAME#v}" ;;
  *)
    echo "::error::Wire Maven publish tags must start with v: $INPUT_TAG_NAME"
    exit 1
    ;;
esac
echo "KALIUM_PUBLISH_VERSION=$version" >> "$GITHUB_ENV"
