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

    def test_unlisted_permission_is_caught(self):
        self.assertTrue(any("CAMERA" in e for e in check(UNKNOWN)))


if __name__ == "__main__":
    unittest.main()
