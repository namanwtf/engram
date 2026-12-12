#!/usr/bin/env bash
# Fails when a file, a path, a branch name or a commit message of the change carries a trace of the tools used to write it, or
# when a commit has a co-author or "generated with" trailer. The patterns are written with a bracket so this file does not match itself.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."

names='[c]laude|[a]nthropic'
bad=0

if git grep -n -I -i -E "$names" -- . ':!tools/ci/repo_guard.sh'; then
  echo "::error::a tool or assistant name appears in the repository (see lines above)"; bad=1
fi
if git ls-files | grep -i -E "$names"; then
  echo "::error::a tool or assistant name appears in a file name"; bad=1
fi
if [ -n "${HEAD_REF:-}" ] && grep -i -E "(^|/)($names)" <<< "$HEAD_REF" > /dev/null; then
  echo "::error::branch name '$HEAD_REF' names a tool"; bad=1
fi
trailers='co-authored-by:|generated with|claude-session:|🤖'
if [ -n "${PR:-}" ] && [ -n "${GH_TOKEN:-}" ]; then
  gh api --paginate "repos/$GITHUB_REPOSITORY/pulls/$PR/commits" \
    --jq '.[] | "\(.sha[0:10]) \(.author.login // "-") \(.commit.author.email) \(.commit.message | gsub("\n"; " "))"' > "${RUNNER_TEMP:-/tmp}/pr-commits.txt"
  echo "$(wc -l < "${RUNNER_TEMP:-/tmp}/pr-commits.txt") commit(s) in this pull request"
  if grep -i -E "$names|$trailers" "${RUNNER_TEMP:-/tmp}/pr-commits.txt"; then
    echo "::error::a commit message carries a tool name or attribution trailer"; bad=1
  fi
  if grep -v -E ' [0-9]+\+namanwtf@users\.noreply\.github\.com ' "${RUNNER_TEMP:-/tmp}/pr-commits.txt"; then
    echo "::error::a commit is not authored with the repository owner's noreply address"; bad=1
  fi
fi
exit $bad
