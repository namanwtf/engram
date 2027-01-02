#!/usr/bin/env python3
"""Fail if an Engram APK could reach the network or does something it should not do in the background.

Usage: manifest_check.py [--aapt2 PATH] [--debug] [--merged-manifest FILE]... APK...

Checks, per APK (by aapt2) and, when given, on the merged manifest XML that Gradle produced:
  * no INTERNET permission and no permission that reads network state (docs/threat-model.md: Engram has no network at all);
  * the permissions are within ALLOWED_PERMISSIONS (every new permission is a deliberate edit of this file, with a reason);
  * android:allowBackup is false;
  * the only foreground-service permissions are the microphone pair for the meeting recorder (D451); no wake-lock permission, and no
    other foreground-service type (no background polling, no wake locks);
  * every exported component is on the EXPECTED_EXPORTED list, and none is on the NEVER_EXPORTED list;
  * no analytics, crash-reporting or ad SDK class names in the dex files;
  * no class of the app reaches the network classes of the JDK or Android (checked in the dex strings).
"""
import argparse
import glob
import re
import os
import shutil
import subprocess
import sys
import zipfile

# The permission and component lists below are the design (docs/architecture.md): they pre-approve what later pull requests add, each
# with its reason. A permission or component nothing declares yet does no harm; one that is not listed fails the build.
ALLOWED_PERMISSIONS = {
    # app-lock (biometric prompt); the device credential fallback needs no permission
    "android.permission.USE_BIOMETRIC",
    "android.permission.USE_FINGERPRINT",
    # voice notes: asked for on the first tap of the microphone button, used only while recording
    "android.permission.RECORD_AUDIO",
    # screenshot watcher (media read) and calendar: asked for when the user turns the source on
    "android.permission.READ_MEDIA_IMAGES",
    "android.permission.READ_EXTERNAL_STORAGE",
    "android.permission.READ_CALENDAR",
    # JobScheduler jobs set to persist across a reboot (screenshot watcher, deferred indexing): a system callback, not a poller
    "android.permission.RECEIVE_BOOT_COMPLETED",
    # the approval screen asks the system to hide other apps' overlay windows over it (tapjacking); a normal permission, no prompt
    "android.permission.HIDE_OVERLAY_WINDOWS",
    # calls (D140): number, name the dialer cached, type, time and duration, read while Engram is open; asked for when switched on
    "android.permission.READ_CALL_LOG",
    # contacts (D479): a person's number and messaging-app handle, and their birthday and anniversary, read on the device only to offer a
    # reminder and — only after the person reads Atom's draft and taps Send — to let Atom message the one chosen recipient. This reverses
    # the earlier "never contacts" stance (owner decision, D479); contacts are never uploaded (Engram has no INTERNET) and nothing of a
    # contact is sent anywhere but that one confirmed recipient's detail to Atom for that one send. Asked for when the feature is switched on
    "android.permission.READ_CONTACTS",
    # "Let Engram run in the background" (D121): shows Android's own dialog, only from that setup step; a normal permission that
    # grants nothing until the person says yes, and nothing here polls or holds a wake lock
    "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
    # nudges (D461): Engram shows its own reminders; asked for only when the first nudge is ready, and a reminder on the lock screen
    # shows only "A reminder from Engram" (spec 6.1). No network: the reminders are worked out and shown entirely on the device
    "android.permission.POST_NOTIFICATIONS",
    # the meeting recorder (D451): a microphone foreground service so a meeting keeps recording with the screen off, started when the
    # person starts a meeting and stopped when it ends. MICROPHONE is the only foreground-service type Engram uses; it adds no network,
    # no wake lock and no polling, and the service captures no audio of its own (the app-scoped recorder does) and reads no memory
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    # Android adds this for every app that uses the new permission model
    "io.github.namanwtf.engram.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    "io.github.namanwtf.engram.debug.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
NEVER_ALLOWED = {
    # location: the Places feature was removed for battery (D444); Engram reads no location, so the build must declare none
    "android.permission.ACCESS_COARSE_LOCATION",
    "android.permission.ACCESS_FINE_LOCATION",
    "android.permission.ACCESS_BACKGROUND_LOCATION",
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.WAKE_LOCK",
    # FOREGROUND_SERVICE and FOREGROUND_SERVICE_MICROPHONE are allowed above for the meeting recorder (D451); every other
    # foreground-service type stays off (no location, camera, data-sync or media-playback service)
    "android.permission.FOREGROUND_SERVICE_LOCATION",
    "android.permission.FOREGROUND_SERVICE_CAMERA",
    "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK",
    "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
    # never an exact alarm: the reminders and briefs that used inexact ones are gone too (D104, D160, D420)
    "android.permission.SCHEDULE_EXACT_ALARM",
    "android.permission.USE_EXACT_ALARM",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    # package visibility is asked for per package (<queries> of the pinned Cosmos apps), never for every installed app
    "android.permission.QUERY_ALL_PACKAGES",
}
APP_ID = "io.github.namanwtf.engram"
# Components exported on purpose, by full class name; see docs/architecture.md
EXPECTED_EXPORTED = {
    APP_ID + ".MainActivity",                 # launcher
    APP_ID + ".capture.ShareActivity",        # share sheet
    APP_ID + ".capture.CaptureTile",          # tile service (protected by BIND_QUICK_SETTINGS_TILE)
    APP_ID + ".capture.RecordTile",           # the Record tile (D293), protected the same way
    # the app shortcuts' door (D292): a launcher must start it, so any app can; it reads only the string extra "mode" and opens the
    # unexported capture pill with a new intent that carries nothing else (no data, no result goes back)
    APP_ID + ".capture.ShortcutActivity",
    APP_ID + ".capture.EngramNotificationListener",  # protected by BIND_NOTIFICATION_LISTENER_SERVICE
    APP_ID + ".link.CosmosLinkService",       # Cosmos Link provider; callers are checked by UID, package and certificate
    APP_ID + ".link.LinkApprovalActivity",    # approval screen another app can open
    "androidx.profileinstaller.ProfileInstallReceiver",  # library receiver, protected by the DUMP permission
}
# Components that must never be exported, with the reason: an edit that exports one fails with that reason, not only as "unexpected"
NEVER_EXPORTED = {
    # the capture pill: only Engram's own intents (tiles, the shortcut door, the screenshot notification) may open it (D292)
    APP_ID + ".capture.QuickCaptureActivity": "the capture pill is opened only through the shortcut door, which passes only the mode",
    # the home-screen widget (D401): the system's widget service reaches an unexported receiver; exporting it would let any app send it
    APP_ID + ".capture.CaptureWidget": "the widget's receiver needs no caller but the system's widget service",
}
# components that must carry a system permission when exported
NEEDS_PERMISSION = {
    APP_ID + ".capture.CaptureTile": "android.permission.BIND_QUICK_SETTINGS_TILE",
    APP_ID + ".capture.RecordTile": "android.permission.BIND_QUICK_SETTINGS_TILE",
    APP_ID + ".capture.EngramNotificationListener": "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
}
# only in debug builds: Compose tooling and the Compose test manifest
DEBUG_EXPORTED = {
    "androidx.compose.ui.tooling.PreviewActivity",
    "androidx.activity.ComponentActivity",
    # debug-only nudge trigger (D461): lets a joint round-trip test run one nudge pass via `adb am broadcast`. Reads only
    # already-stored events and posts local notifications; never in a release build (it lives in the debug source set)
    APP_ID + ".nudge.NudgeDebugReceiver",
}
NETWORK_DEX_PATTERNS = [
    b"Ljava/net/HttpURLConnection;",
    b"Ljava/net/URLConnection;",
    b"Ljavax/net/ssl/HttpsURLConnection;",
    b"Ljavax/net/ssl/SSLSocket",
    b"Ljava/net/Socket;",
    b"Ljava/net/ServerSocket;",
    b"Ljava/net/DatagramSocket;",
    b"Ljava/nio/channels/SocketChannel;",
    b"Landroid/net/ConnectivityManager;",
    b"Landroid/net/http/",
    b"Landroid/webkit/WebView;",
    b"Landroid/app/DownloadManager;",
    b"Lokhttp3/",
    b"Lcom/android/volley/",
]
TRACKER_PATTERNS = [
    b"Lcom/google/firebase/", b"Lcom/google/android/gms/", b"Lcom/crashlytics/", b"Lio/sentry/", b"Lcom/facebook/",
    b"Lcom/adjust/", b"Lcom/appsflyer/", b"Lcom/mixpanel/", b"Lcom/amplitude/", b"Lcom/flurry/", b"Lcom/google/android/play/core/",
    b"Lcom/bugsnag/", b"Lio/branch/",
    # ONNX Runtime 1.29 and later ship an HTTP telemetry client started by a content provider; Engram pins a release without it
    b"Lai/onnxruntime/telemetry/", b"Lai/onnxruntime/TelemetryInitializer;",
]
# any class of the ONNX Runtime package whose name says telemetry (the uploader, its startup initializer, a later rename)
TRACKER_REGEXES = [re.compile(rb"Lai/onnxruntime/[A-Za-z0-9_/$]*elemetry")]


def dex_findings(name, data, debug):
    """What one dex file of an APK must not contain."""
    found = []
    for pat in TRACKER_PATTERNS:
        if pat in data:
            found.append(f"{name} references tracker/SDK package {pat.decode()}")
    for rx in TRACKER_REGEXES:
        m = rx.search(data)
        if m:
            found.append(f"{name} references tracker class {m.group(0).decode()}")
    for pat in ([] if debug else NETWORK_DEX_PATTERNS):  # the debug build carries Compose tooling
        if pat in data:
            found.append(f"{name} references network class {pat.decode()}")
    return found


def run(cmd):
    return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout


def find_aapt2(explicit):
    if explicit:
        return explicit
    found = shutil.which("aapt2")
    if found:
        return found
    candidates = sorted(glob.glob(os.environ.get("ANDROID_HOME", "/nonexistent") + "/build-tools/*/aapt2"))
    if candidates:
        return candidates[-1]
    sys.exit("aapt2 not found (pass --aapt2)")


def check_permissions(perms, label, errors):
    for p in sorted(perms):
        if p in NEVER_ALLOWED:
            errors.append(f"{label}: forbidden permission {p}")
        elif p not in ALLOWED_PERMISSIONS and p not in (APP_ID + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", APP_ID + ".debug.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"):
            errors.append(f"{label}: permission {p} is not on the allowed list of tools/ci/manifest_check.py")


def check_merged_manifest(path, errors):
    text = open(path, encoding="utf-8").read()
    perms = set(re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', text))
    check_permissions(perms, path, errors)
    if re.search(r'android:allowBackup="true"', text):
        errors.append(f"{path}: allowBackup must be false")
    if 'android:allowBackup="false"' not in text:
        errors.append(f"{path}: android:allowBackup=\"false\" is not set")


def check_components(tree, label, errors, debug):
    """Every exported component must be on the expected list (full class name); a parser that sees no component at all is an error,
    so a changed aapt2 output format cannot turn the check into a silent pass."""
    lines = tree.splitlines()
    i = 0
    seen = 0
    allowed = EXPECTED_EXPORTED | (DEBUG_EXPORTED if debug else set())
    while i < len(lines):
        m = re.match(r"(\s*)E: (activity|activity-alias|service|receiver|provider) ", lines[i])
        if not m:
            i += 1
            continue
        kind, name, exported, perm = m.group(2), None, False, None
        j = i + 1
        while j < len(lines) and not re.match(r"\s*E: ", lines[j]):
            n = re.search(r'android:name\(0x[0-9a-f]+\)="([^"]+)"', lines[j])
            if n and name is None:
                name = n.group(1)
            p = re.search(r'android:permission\(0x[0-9a-f]+\)="([^"]+)"', lines[j])
            if p:
                perm = p.group(1)
            if re.search(r"android:exported\(0x[0-9a-f]+\)=true", lines[j]):
                exported = True
            j += 1
        seen += 1
        if exported and name:
            if name in NEVER_EXPORTED:
                errors.append(f"{label}: {kind} {name} must not be exported: {NEVER_EXPORTED[name]}")
            elif name not in allowed:
                errors.append(f"{label}: unexpected exported {kind} {name}")
            elif name in NEEDS_PERMISSION and perm != NEEDS_PERMISSION[name]:
                errors.append(f"{label}: exported {name} must require {NEEDS_PERMISSION[name]} (has {perm})")
        i = j
    if seen == 0:
        errors.append(f"{label}: no component found in the manifest dump (did aapt2's output format change?)")


def check_apk(apk, aapt2, errors, debug):
    perms = set(re.findall(r"uses-permission(?:-sdk-23)?: name='([^']+)'", run([aapt2, "dump", "permissions", apk])))
    check_permissions(perms, apk, errors)
    tree = run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk])
    if not re.search(r"android:allowBackup\(0x[0-9a-f]+\)=false", tree):
        errors.append(f"{apk}: android:allowBackup is not false")
    check_components(tree, apk, errors, debug)
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                errors.extend(f"{apk}: {e}" for e in dex_findings(name, z.read(name), debug))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--aapt2")
    ap.add_argument("--debug", action="store_true", help="a debug build: allows the debug-only components, skips the network class scan")
    ap.add_argument("--merged-manifest", action="append", default=[])
    ap.add_argument("apks", nargs="+")
    a = ap.parse_args()
    aapt2 = find_aapt2(a.aapt2)
    errors = []
    for m in a.merged_manifest:
        files = glob.glob(m, recursive=True)
        if not files:
            errors.append(f"no merged manifest matches {m}")
        for f in files:
            check_merged_manifest(f, errors)
    for pattern in a.apks:
        files = glob.glob(pattern)
        if not files:
            errors.append(f"no APK matches {pattern}")
        for apk in files:
            check_apk(apk, aapt2, errors, a.debug)
    if errors:
        print("\n".join("FAIL: " + e for e in errors))
        sys.exit(1)
    print("manifest check passed")


if __name__ == "__main__":
    main()
