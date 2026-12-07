#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by backup-publish-web-npm.yml step "Resolve npm version".
# Reads: GITHUB_OUTPUT, GITHUB_REF_NAME.
# backup/1.2.3 publishes 1.2.3 as latest. backup/1.2.3-threads publishes 1.2.3-threads under the next dist-tag,
# because npm refuses to publish a prerelease without an explicit dist-tag.
set -euo pipefail

version="${GITHUB_REF_NAME#backup/}"
version="${version#v}"

if [[ ! "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]]; then
  echo "::error::Backup tag $GITHUB_REF_NAME must be backup/X.Y.Z or backup/X.Y.Z-suffix."
  exit 1
fi

if [[ "$version" == *-* ]]; then
  dist_tag="next"
else
  dist_tag="latest"
fi

echo "version=$version" >> "$GITHUB_OUTPUT"
echo "dist-tag=$dist_tag" >> "$GITHUB_OUTPUT"
echo "Publishing @wireapp/kalium-backup $version with dist-tag $dist_tag"
