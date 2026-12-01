#!/usr/bin/env bash
# Wire, Copyright (C) 2026 Wire Swiss GmbH, SPDX-License-Identifier: GPL-3.0-or-later
# Called by claude-code-review.yml step "Get PR number".
# Reads: GITHUB_OUTPUT, ISSUE_NUMBER, REVIEW_COMMENT_PR_NUMBER.
set -e

# For issue_comment events, use github.event.issue.number
# For pull_request_review_comment events, use github.event.pull_request.number
if [ "$ISSUE_NUMBER" != "" ]; then
  echo "pr_number=$ISSUE_NUMBER" >> $GITHUB_OUTPUT
else
  echo "pr_number=$REVIEW_COMMENT_PR_NUMBER" >> $GITHUB_OUTPUT
fi
