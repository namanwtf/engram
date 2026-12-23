#!/usr/bin/env bash
# Runs the real-model tests (annotation RealModels) on the booted emulator with the files tools/models/fetch.py downloaded, and
# collects what they logged. Used by .github/workflows/models.yml only; the ordinary emulator run (e2e.yml) leaves these tests out.
#
# Usage: tools/models/run_on_emulator.sh <fetch output folder>   (the debug app and its test APK must be built)
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."
out="$1"
dev=/data/local/tmp/engram-models
app=io.github.namanwtf.engram.debug

tools/ci/emulator_heap.sh || exit 1
adb shell rm -rf "$dev" && adb shell mkdir -p "$dev" || exit 1
for f in "$out"/files/*; do
  adb push "$f" "$dev/$(basename "$f")" > /dev/null || { echo "::error::could not push $f"; exit 1; }
done
adb shell ls -l "$dev"
# the universal debug APK: the only one with x86_64, the emulator's ABI (D440)
adb install -r -t app/build/outputs/apk/debug/app-universal-debug.apk || exit 1
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || exit 1
adb shell cat /proc/meminfo | head -3

adb logcat -c
# straight `am instrument`, not Gradle: the app's default arguments (notAnnotation RealModels) are Gradle's, so they do not apply here
adb shell am instrument -w -r \
  -e annotation io.github.namanwtf.engram.RealModels \
  -e engramModels "$dev" \
  -e timeout_msec 1200000 \
  "$app.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' > "$out/instrument.txt"
adb logcat -d -s EngramRealModels:I | tr -d '\r' > "$out/real-models.log"
adb logcat -d > "$out/logcat.txt"
adb shell rm -rf "$dev"
cat "$out/real-models.log"
python3 -I tools/models/instrument_summary.py "$out/instrument.txt" "$out/instrument.summary.json"
