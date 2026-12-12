#!/usr/bin/env bash
# The build must fail loudly when a *_CERT_SHA256 variable is set but is not a SHA-256 fingerprint, and must accept two fingerprints
# (a key rotation overlap, separated by a comma or a space). Runs the one task that reads them.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
out="$(mktemp)"
trap 'rm -f "$out"' EXIT
a="$(printf 'ab%.0s' {1..32})"
b="$(printf 'CD:%.0s' {1..31})CD"

for bad in "not-a-fingerprint" "${a:0:63}" "${a}0" "$a $a,$b ${a:0:62}ff"; do
  if VALENCE_CERT_SHA256="$bad" ./gradlew --no-daemon -q :app:resolveTrustRelease > "$out" 2>&1; then
    echo "::error::the build accepted VALENCE_CERT_SHA256='$bad'"; exit 1
  fi
  grep -q "VALENCE_CERT_SHA256" "$out" || { echo "::error::the failure for '$bad' does not name the variable"; cat "$out"; exit 1; }
done

for good in "$a,$b" "$a $b" "$a"; do
  VALENCE_CERT_SHA256="$good" ./gradlew --no-daemon -q :app:resolveTrustRelease > "$out" 2>&1 || { echo "::error::the build refused VALENCE_CERT_SHA256='$good'"; cat "$out"; exit 1; }
  python3 -I - <<PY
import json
d = json.load(open("app/build/generated/trust/release/cosmos-trust.json"))
v = next(x for x in d["apps"] if x["name"] == "valence")
want = 1 if " " not in "$good" and "," not in "$good" else 2
assert len(v["certs"]) == want and all(len(c) == 64 and c == c.lower() and ":" not in c for c in v["certs"]), v
PY
done
echo "trust variable check passed"
