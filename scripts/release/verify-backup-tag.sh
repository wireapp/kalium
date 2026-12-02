#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by backup-publish-web-npm.yml step "Ensure the backup tag is signed"; backup-publish-swift.yml step "Ensure the backup tag is signed".
# Reads: GITHUB_REF_NAME, GITHUB_REPOSITORY, GITHUB_TOKEN.
set -e

api_url="https://api.github.com/repos/$GITHUB_REPOSITORY"
tag_name="$GITHUB_REF_NAME"

ref_response=$(curl -fsSL \
  -H "Authorization: Bearer $GITHUB_TOKEN" \
  -H "Accept: application/vnd.github+json" \
  "$api_url/git/ref/tags/$tag_name")

ref_object_type=$(echo "$ref_response" | jq -r '.object.type')
ref_object_sha=$(echo "$ref_response" | jq -r '.object.sha')

if [[ "$ref_object_type" != "tag" ]]; then
  echo "::error::Tag $tag_name must be an annotated signed tag."
  exit 1
fi

tag_response=$(curl -fsSL \
  -H "Authorization: Bearer $GITHUB_TOKEN" \
  -H "Accept: application/vnd.github+json" \
  "$api_url/git/tags/$ref_object_sha")

verified=$(echo "$tag_response" | jq -r '.verification.verified')
reason=$(echo "$tag_response" | jq -r '.verification.reason // "unknown"')
target_type=$(echo "$tag_response" | jq -r '.object.type')
target_sha=$(echo "$tag_response" | jq -r '.object.sha')
head_sha=$(git rev-parse HEAD)

if [[ "$target_type" != "commit" || "$target_sha" != "$head_sha" ]]; then
  echo "::error::Tag $tag_name does not point to the checked-out commit."
  exit 1
fi

if [[ "$verified" != "true" ]]; then
  echo "::error::Tag $tag_name signature is not verified by GitHub (reason: $reason)."
  exit 1
fi
