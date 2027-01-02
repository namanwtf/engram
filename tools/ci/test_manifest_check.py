#!/usr/bin/env python3
"""Tests of tools/ci/manifest_check.py on small manifests: the INTERNET permission must be caught."""
import importlib.util
import os
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("manifest_check", os.path.join(os.path.dirname(__file__), "manifest_check.py"))
mc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mc)

GOOD = '<manifest><application android:allowBackup="false"/></manifest>'
NET = '<manifest><uses-permission android:name="android.permission.INTERNET"/><application android:allowBackup="false"/></manifest>'
BACKUP = '<manifest><application android:allowBackup="true"/></manifest>'
QUERY_ALL = '<manifest><uses-permission android:name="android.permission.QUERY_ALL_PACKAGES"/><application android:allowBackup="false"/></manifest>'
UNKNOWN = '<manifest><uses-permission android:name="android.permission.CAMERA"/><application android:allowBackup="false"/></manifest>'


def check(xml):
    with tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False) as f:
        f.write(xml)
    try:
        errors = []
        mc.check_merged_manifest(f.name, errors)
        return errors
    finally:
        os.unlink(f.name)


class Tests(unittest.TestCase):
    def test_clean(self):
        self.assertEqual(check(GOOD), [])

    def test_internet_is_caught(self):
        self.assertTrue(any("INTERNET" in e for e in check(NET)))

    def test_backup_is_caught(self):
        self.assertTrue(any("allowBackup" in e for e in check(BACKUP)))

    def test_query_all_packages_is_caught(self):
        self.assertTrue(any("QUERY_ALL_PACKAGES" in e for e in check(QUERY_ALL)))

    def test_unlisted_permission_is_caught(self):
        self.assertTrue(any("CAMERA" in e for e in check(UNKNOWN)))




TREE_OK = """N: android=http://schemas.android.com/apk/res/android
  E: manifest (line=2)
    E: application (line=23)
      A: http://schemas.android.com/apk/res/android:allowBackup(0x01010280)=false
      E: activity (line=34)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="io.github.namanwtf.engram.MainActivity" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
        E: intent-filter (line=36)
      E: service (line=63)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.evil.Thing" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
      E: service (line=70)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="io.github.namanwtf.engram.capture.CaptureTile" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
      E: activity (line=80)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.other.MainActivity" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=false
"""


class ComponentTests(unittest.TestCase):
    def run_tree(self, tree, debug=False):
        errors = []
        mc.check_components(tree, "apk", errors, debug)
        return errors

    def test_unlisted_and_suffix_lookalikes_fail(self):
        errors = self.run_tree(TREE_OK)
        self.assertTrue(any("com.evil.Thing" in e for e in errors))
        self.assertFalse(any("MainActivity" in e and "com.other" in e for e in errors), "not exported, so fine")

    def test_protected_component_needs_its_permission(self):
        errors = self.run_tree(TREE_OK)
        self.assertTrue(any("CaptureTile" in e and "BIND_QUICK_SETTINGS_TILE" in e for e in errors))

    def test_the_record_tile_needs_its_permission_and_the_shortcut_door_is_allowed(self):
        tree = """
  E: manifest (line=2)
    E: application (line=23)
      E: activity (line=34)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="io.github.namanwtf.engram.capture.ShortcutActivity" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
      E: service (line=70)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="io.github.namanwtf.engram.capture.RecordTile" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=true
"""
        errors = self.run_tree(tree)
        self.assertTrue(any("RecordTile" in e and "BIND_QUICK_SETTINGS_TILE" in e for e in errors))
        self.assertFalse(any("ShortcutActivity" in e for e in errors), "listed, with its reason")

    def test_the_widget_and_the_pill_must_stay_unexported(self):
        tree = """
  E: manifest (line=2)
    E: application (line=23)
      E: receiver (line=40)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="io.github.namanwtf.engram.capture.CaptureWidget" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=false
      E: activity (line=50)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="io.github.namanwtf.engram.capture.QuickCaptureActivity" (Raw: "x")
        A: http://schemas.android.com/apk/res/android:exported(0x01010010)=false
"""
        self.assertEqual([], self.run_tree(tree), "the widget's receiver and the pill, not exported, are fine")
        errors = self.run_tree(tree.replace("exported(0x01010010)=false", "exported(0x01010010)=true"))
        self.assertTrue(any("CaptureWidget must not be exported" in e for e in errors), errors)
        self.assertTrue(any("QuickCaptureActivity must not be exported" in e for e in errors), errors)
        self.assertNotIn(mc.APP_ID + ".capture.CaptureWidget", mc.EXPECTED_EXPORTED)

    def test_empty_dump_fails_closed(self):
        self.assertTrue(any("no component" in e for e in self.run_tree("nothing here")))

    def test_internet_and_network_state_are_never_allowed(self):
        errors = []
        mc.check_permissions({"android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE", "android.permission.WAKE_LOCK"}, "x", errors)
        self.assertEqual(3, len(errors))

    def test_voice_permission_is_allowed(self):
        errors = []
        mc.check_permissions({"android.permission.RECORD_AUDIO"}, "x", errors)
        self.assertEqual([], errors)

    def test_call_log_permission_is_allowed(self):
        errors = []
        mc.check_permissions({"android.permission.READ_CALL_LOG"}, "x", errors)
        self.assertEqual([], errors)

    def test_location_permissions_are_never_allowed(self):
        # Places was removed for battery (D444): Engram reads no location, so the build must declare no location permission
        errors = []
        mc.check_permissions({
            "android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.ACCESS_BACKGROUND_LOCATION",
        }, "x", errors)
        self.assertEqual(3, len(errors))
        self.assertTrue(all("forbidden permission" in e for e in errors))

    def test_microphone_foreground_service_is_allowed(self):
        # the meeting recorder (D451) keeps recording with the screen off in a microphone foreground service
        errors = []
        mc.check_permissions({"android.permission.FOREGROUND_SERVICE", "android.permission.FOREGROUND_SERVICE_MICROPHONE"}, "x", errors)
        self.assertEqual([], errors)

    def test_other_foreground_service_types_and_wake_lock_stay_forbidden(self):
        errors = []
        mc.check_permissions({
            "android.permission.WAKE_LOCK",
            "android.permission.FOREGROUND_SERVICE_LOCATION",
            "android.permission.FOREGROUND_SERVICE_CAMERA",
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
        }, "x", errors)
        self.assertEqual(4, len(errors))
        self.assertTrue(all("forbidden permission" in e for e in errors))

    def test_wifi_and_writing_the_call_log_are_forbidden(self):
        # stays never use Wi-Fi scans; the call log is never written
        errors = []
        mc.check_permissions({"android.permission.ACCESS_WIFI_STATE", "android.permission.WRITE_CALL_LOG"}, "x", errors)
        self.assertEqual(2, len(errors))

    def test_read_contacts_is_allowed(self):
        # contacts (D479): allowed for the contact-based reminders and the single-recipient send path; reverses the earlier never-list
        errors = []
        mc.check_permissions({"android.permission.READ_CONTACTS"}, "x", errors)
        self.assertEqual([], errors)


class DexTests(unittest.TestCase):
    def test_onnxruntime_telemetry_is_a_tracker(self):
        # ONNX Runtime 1.29+ carries an uploader; a bump that brings it back must fail the build
        self.assertIn(b"Lai/onnxruntime/telemetry/", mc.TRACKER_PATTERNS)
        dex = b"dex\n035\x00...Lai/onnxruntime/telemetry/HttpClient;..."
        self.assertTrue(any(p in dex for p in mc.TRACKER_PATTERNS))
        self.assertFalse(any(p in b"Lai/onnxruntime/OrtSession;" for p in mc.TRACKER_PATTERNS))

    def test_onnxruntime_telemetry_classes_are_caught(self):
        for cls in (b"Lai/onnxruntime/telemetry/HttpClient;", b"Lai/onnxruntime/TelemetryInitializer;", b"Lai/onnxruntime/x/OrtTelemetry;"):
            self.assertTrue(mc.dex_findings("classes.dex", b"\x00" + cls + b"\x00", True), cls)
        self.assertEqual([], mc.dex_findings("classes.dex", b"Lai/onnxruntime/OrtSession;Lai/onnxruntime/OnnxTensor;", False))


if __name__ == "__main__":
    unittest.main()
