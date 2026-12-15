#!/usr/bin/env bash
# Give apps on the test emulator a phone-sized heap (D250).
# The API 29 image sets dalvik.vm.heapsize only after zygote has started, so apps run with ART's default 16 MB growth limit.
# Setting the properties and restarting zygote makes the real values take effect. API 31 and newer images, which give
# 192 MB or more already, are left alone. The large-picture test logs Runtime.maxMemory(), the limit its process really got.
set -u
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
limit=$(adb shell getprop dalvik.vm.heapgrowthlimit | tr -d '\r')
echo "Emulator API $sdk, heap growth limit '${limit:-unset}', heapsize '$(adb shell getprop dalvik.vm.heapsize | tr -d '\r')'"
if [ "$sdk" -ge 31 ]; then exit 0; fi
adb root >/dev/null
adb wait-for-device
adb shell "setprop dalvik.vm.heapgrowthlimit 192m; setprop dalvik.vm.heapsize 512m; stop; start"
# sys.boot_completed stays 1 across a zygote restart, so wait for the package manager to answer again.
for _ in $(seq 1 120); do
  if adb shell pm path android 2>/dev/null | grep -q '^package:'; then break; fi
  sleep 2
done
sleep 5
adb shell pm path android | grep -q '^package:' || { echo "::error::the emulator did not come back after the zygote restart"; exit 1; }
echo "Zygote restarted with heap growth limit $(adb shell getprop dalvik.vm.heapgrowthlimit | tr -d '\r'), heapsize $(adb shell getprop dalvik.vm.heapsize | tr -d '\r')"
