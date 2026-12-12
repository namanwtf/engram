#!/usr/bin/env bash
# Run a command; if it fails only because a dependency download was refused or rate limited
# (HTTP 429 and similar from the package mirrors, including Robolectric's own jar fetcher), wait and run it again, up to three times.
# Any other failure (a failing test, a compile error) is returned at once.
set -uo pipefail
[ "$#" -gt 0 ] || { echo "usage: $0 command [args...]" >&2; exit 2; }
log="$(mktemp)"
trap 'rm -f "$log"' EXIT
for attempt in 1 2 3; do
  "$@" 2>&1 | tee "$log"
  status=${PIPESTATUS[0]}
  [ "$status" -eq 0 ] && exit 0
  if grep -qE "Received status code (429|502|503|504) from server|Too Many Requests|MavenArtifactFetcher" "$log" && [ "$attempt" -lt 3 ]; then
    echo "::warning::dependency download failed (attempt $attempt of 3); retrying in $((attempt * 30)) s"
    sleep $((attempt * 30))
    continue
  fi
  exit "$status"
done
