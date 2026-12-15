#!/usr/bin/env bash
# Give apps on the test emulator a phone-sized heap (D250).
# The API 29 image sets dalvik.vm.heapsize only after zygote has started, so apps run with ART's default 16 MB growth limit.
# Setting the properties and restarting zygote makes the real values take effect. Images from API 31 on are left alone (the
# API 34 image gives 192 MB). The large-picture test logs Runtime.maxMemory(), the limit its process really got.
set -u
prop() { adb shell getprop "$1" | tr -d '\r'; }
sdk=$(prop ro.build.version.sdk)
limit=$(prop dalvik.vm.heapgrowthlimit)
echo "Emulator API $sdk, heap growth limit '${limit:-unset}', heapsize '$(prop dalvik.vm.heapsize)'"
if [ "$sdk" -ge 31 ]; then exit 0; fi

adb root >/dev/null
adb wait-for-device
# adbd restarts as root; wait until it really is root, or fail loudly
for _ in $(seq 1 30); do [ "$(adb shell id -u | tr -d '\r')" = 0 ] && break; sleep 1; done
[ "$(adb shell id -u | tr -d '\r')" = 0 ] || { echo "::error::adb root did not work on this image"; exit 1; }

old=$(adb shell pidof system_server | tr -d '\r')
adb shell "setprop dalvik.vm.heapgrowthlimit 192m; setprop dalvik.vm.heapsize 512m; stop; start"
# sys.boot_completed stays 1 across a zygote restart, so wait for a new system_server whose package manager answers
up=0
for _ in $(seq 1 120); do
  new=$(adb shell pidof system_server 2>/dev/null | tr -d '\r')
  if [ -n "$new" ] && [ "$new" != "$old" ] && adb shell pm path android 2>/dev/null | grep -q '^package:'; then up=1; break; fi
  sleep 2
done
[ "$up" = 1 ] || { echo "::error::the emulator did not come back after the zygote restart"; exit 1; }
sleep 5
[ "$(prop dalvik.vm.heapgrowthlimit)" = 192m ] || { echo "::error::heap properties not set"; exit 1; }

# the emulator's own after-boot step (screen never off) can run during the restart and fail: set it again, wake the screen
for _ in $(seq 1 15); do adb shell settings put system screen_off_timeout 2147483647 2>/dev/null && break; sleep 2; done
adb shell input keyevent 82
echo "Zygote restarted with heap growth limit $(prop dalvik.vm.heapgrowthlimit), heapsize $(prop dalvik.vm.heapsize)," \
  "screen off timeout $(adb shell settings get system screen_off_timeout | tr -d '\r')"
