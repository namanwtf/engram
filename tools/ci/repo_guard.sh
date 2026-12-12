#!/usr/bin/env bash
# Fails when a file, a path, a branch name, a commit message or any line of the change's history carries a trace of the tools
# used to write it, or when a commit has a co-author / "generated with" trailer or is not authored and committed as the repository
# owner. Patterns are written with a bracket so this file does not match itself.
#
# Env: BASE_REF (default origin/main) is the base of the commit range to check; HEAD_REF is the branch name (pull requests).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."

names='[c]laude|[a]nthropic'
trailers='co-authored-by:|generated with|[c]laude-session:|🤖'
owner_re='^[0-9]+\+namanwtf@users\.noreply\.github\.com$'
bad=0

# 1. the final tree: contents and names (binary files included, as text)
if git grep -n -a -i -E "$names" -- . ':!tools/ci/repo_guard.sh'; then
  echo "::error::a tool or assistant name appears in the repository (see lines above)"; bad=1
fi
# the guard itself may contain the patterns only inside the two bracketed definitions above
if grep -n -i -E "$names" tools/ci/repo_guard.sh; then
  echo "::error::a tool or assistant name appears in the guard script"; bad=1
fi
if git ls-files | grep -i -E "$names"; then
  echo "::error::a tool or assistant name appears in a file name"; bad=1
fi

# 2. the branch name
if [ -n "${HEAD_REF:-}" ] && grep -i -E "$names" <<< "$HEAD_REF" > /dev/null; then
  echo "::error::branch name '$HEAD_REF' names a tool"; bad=1
fi

# 3. the commits of the change: messages, trailers, author and committer, and every added line
base="${BASE_REF:-origin/main}"
if git rev-parse --verify -q "$base" > /dev/null && [ "$(git rev-parse "$base")" != "$(git rev-parse HEAD)" ]; then
  range="$base..HEAD"
  if ! git merge-base --is-ancestor "$base" HEAD 2> /dev/null; then range="$(git merge-base "$base" HEAD)..HEAD"; fi
  echo "checking $(git rev-list --count "$range") commit(s) in $range"
  while read -r sha; do
    an="$(git show -s --format=%an "$sha")"; ae="$(git show -s --format=%ae "$sha")"
    cn="$(git show -s --format=%cn "$sha")"; ce="$(git show -s --format=%ce "$sha")"
    if [ "$an" != "namanwtf" ] || [ "$cn" != "namanwtf" ] || ! [[ "$ae" =~ $owner_re ]] || ! [[ "$ce" =~ $owner_re ]]; then
      echo "::error::commit ${sha:0:10} is not authored and committed as the repository owner ($an <$ae> / $cn <$ce>)"; bad=1
    fi
    msg="$(git show -s --format=%B "$sha")"
    if grep -i -E "$names|$trailers" <<< "$msg" > /dev/null; then
      echo "::error::commit ${sha:0:10} has a tool name or an attribution trailer in its message"; bad=1
    fi
    if [ -n "$(git interpret-trailers --parse <<< "$msg" | grep -i -E '^(co-authored-by|signed-off-by):' || true)" ]; then
      echo "::error::commit ${sha:0:10} has a co-author or sign-off trailer"; bad=1
    fi
  done < <(git rev-list "$range")
  # a name added and removed again inside the change still counts
  if git log -p --format= -i -E -G"$names" "$range" -- . ':!tools/ci/repo_guard.sh' | grep -a -i -E "$names"; then
    echo "::error::a tool or assistant name appears in the history of this change"; bad=1
  fi
else
  echo "no commit range to check (HEAD equals $base or $base is missing)"
fi
exit $bad
