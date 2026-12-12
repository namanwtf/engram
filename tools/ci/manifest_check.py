#!/usr/bin/env python3
"""Fail if an Engram APK could reach the network or does something it should not do in the background.

Usage: manifest_check.py [--aapt2 PATH] [--debug] [--merged-manifest FILE]... APK...

Checks, per APK (by aapt2) and, when given, on the merged manifest XML that Gradle produced:
  * no INTERNET permission and no permission that reads network state (docs/threat-model.md: Engram has no network at all);
  * the permissions are within ALLOWED_PERMISSIONS (every new permission is a deliberate edit of this file, with a reason);
  * android:allowBackup is false;
  * no foreground-service or wake-lock permission (no background polling, no wake locks);
  * every exported component is on the EXPECTED_EXPORTED list;
  * no analytics, crash-reporting or ad SDK class names in the dex files;
  * no class of the app reaches the network classes of the JDK or Android (checked in the dex strings).
"""
import argparse
import glob
import re
import shutil
import subprocess
import sys
import tempfile
import zipfile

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
    # WorkManager keeps its work across a reboot; it is a boot receiver of the library, not a poller
    "android.permission.RECEIVE_BOOT_COMPLETED",
    # Android adds this for every app that uses the new permission model
    "io.github.namanwtf.engram.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
    "io.github.namanwtf.engram.debug.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
NEVER_ALLOWED = {
    "android.permission.INTERNET",
    "android.permission.ACCESS_NETWORK_STATE",
    "android.permission.ACCESS_WIFI_STATE",
    "android.permission.CHANGE_NETWORK_STATE",
    "android.permission.CHANGE_WIFI_STATE",
    "android.permission.WAKE_LOCK",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.SYSTEM_ALERT_WINDOW",
    "android.permission.REQUEST_INSTALL_PACKAGES",
    "android.permission.READ_CONTACTS",
}
# (component name suffix) exported on purpose; see docs/architecture.md
EXPECTED_EXPORTED = {
    ".MainActivity",                 # launcher
    ".capture.ShareActivity",        # share sheet
    ".capture.QuickCaptureActivity", # quick settings tile target
    ".capture.CaptureTile",          # tile service (protected by BIND_QUICK_SETTINGS_TILE)
    ".capture.EngramNotificationListener",  # protected by BIND_NOTIFICATION_LISTENER_SERVICE
    ".link.CosmosLinkService",       # Cosmos Link provider; callers are checked by UID, package and certificate
    ".link.LinkApprovalActivity",    # approval screen another app can open
    "androidx.profileinstaller.ProfileInstallReceiver",  # library receiver, protected by the DUMP permission
}
# only in debug builds: Compose tooling and the Compose test manifest
DEBUG_EXPORTED = {"androidx.compose.ui.tooling.PreviewActivity", "androidx.activity.ComponentActivity"}
NETWORK_DEX_PATTERNS = [
    b"Ljava/net/HttpURLConnection;",
    b"Ljavax/net/ssl/HttpsURLConnection;",
    b"Ljava/net/Socket;",
    b"Ljava/net/DatagramSocket;",
    b"Landroid/webkit/WebView;",
    b"Landroid/app/DownloadManager;",
    b"Lokhttp3/",
    b"Lcom/android/volley/",
]
TRACKER_PATTERNS = [
    b"Lcom/google/firebase/", b"Lcom/google/android/gms/", b"Lcom/crashlytics/", b"Lio/sentry/", b"Lcom/facebook/",
    b"Lcom/adjust/", b"Lcom/appsflyer/", b"Lcom/mixpanel/", b"Lcom/amplitude/", b"Lcom/flurry/", b"Lcom/google/android/play/core/",
    b"Lcom/bugsnag/", b"Lio/branch/",
]


def run(cmd):
    return subprocess.run(cmd, check=True, capture_output=True, text=True).stdout


def find_aapt2(explicit):
    if explicit:
        return explicit
    found = shutil.which("aapt2")
    if found:
        return found
    candidates = sorted(glob.glob("/opt/android-sdk/build-tools/*/aapt2") + glob.glob(
        (__import__("os").environ.get("ANDROID_HOME", "/nonexistent")) + "/build-tools/*/aapt2"))
    if candidates:
        return candidates[-1]
    sys.exit("aapt2 not found (pass --aapt2)")


def check_permissions(perms, label, errors):
    for p in sorted(perms):
        if p in NEVER_ALLOWED:
            errors.append(f"{label}: forbidden permission {p}")
        elif p not in ALLOWED_PERMISSIONS and not p.endswith(".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"):
            errors.append(f"{label}: permission {p} is not on the allowed list of tools/ci/manifest_check.py")


def check_merged_manifest(path, errors):
    text = open(path, encoding="utf-8").read()
    perms = set(re.findall(r'<uses-permission[^>]*android:name="([^"]+)"', text))
    check_permissions(perms, path, errors)
    if re.search(r'android:allowBackup="true"', text):
        errors.append(f"{path}: allowBackup must be false")
    if 'android:allowBackup="false"' not in text:
        errors.append(f"{path}: android:allowBackup=\"false\" is not set")


def check_apk(apk, aapt2, errors, debug):
    perms = set(re.findall(r"uses-permission(?:-sdk-23)?: name='([^']+)'", run([aapt2, "dump", "permissions", apk])))
    check_permissions(perms, apk, errors)
    tree = run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk])
    if not re.search(r"android:allowBackup\(0x[0-9a-f]+\)=false", tree):
        errors.append(f"{apk}: android:allowBackup is not false")
    # exported components: the attributes of an element are the "A:" lines before its first child "E:" line
    lines = tree.splitlines()
    i = 0
    while i < len(lines):
        m = re.match(r"(\s*)E: (activity|activity-alias|service|receiver|provider) ", lines[i])
        if not m:
            i += 1
            continue
        kind, name, exported = m.group(2), None, False
        j = i + 1
        while j < len(lines) and not re.match(r"\s*E: ", lines[j]):
            n = re.search(r'android:name\(0x[0-9a-f]+\)="([^"]+)"', lines[j])
            if n and name is None:
                name = n.group(1)
            if re.search(r"android:exported\(0x[0-9a-f]+\)=true", lines[j]):
                exported = True
            j += 1
        allowed = EXPECTED_EXPORTED | (DEBUG_EXPORTED if debug else set())
        if exported and name and not any(name.endswith(sfx) for sfx in allowed):
            errors.append(f"{apk}: unexpected exported {kind} {name}")
        i = j
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                data = z.read(name)
                for pat in TRACKER_PATTERNS:
                    if pat in data:
                        errors.append(f"{apk}: {name} references tracker/SDK package {pat.decode()}")
                for pat in ([] if debug else NETWORK_DEX_PATTERNS):  # the debug build carries Compose tooling
                    if pat in data:
                        errors.append(f"{apk}: {name} references network class {pat.decode()}")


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
        for f in glob.glob(m):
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
