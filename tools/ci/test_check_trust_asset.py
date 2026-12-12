#!/usr/bin/env python3
"""Tests of tools/ci/check_trust_asset.py: a debug entry in a release allowlist, a changed list and a wrong <queries> must be caught."""
import copy
import importlib.util
import os
import unittest

spec = importlib.util.spec_from_file_location("check_trust_asset", os.path.join(os.path.dirname(__file__), "check_trust_asset.py"))
cta = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cta)

H = "ab" * 32
CONFIG = {"v": 1, "apps": [
    {"name": "valence", "package": "com.x.valence", "certVar": "V", "classes": ["memory.read.general", "memory.read.personal", "memory.write"]},
    {"name": "orbit", "package": "org.x.orbit", "certVar": "O", "classes": ["memory.read.general"]},
]}


def asset(certs=(H,)):
    return {"v": 1, "apps": [{"name": a["name"], "package": a["package"], "certs": list(certs), "classes": a["classes"]} for a in CONFIG["apps"]]}


def problems(a, config=CONFIG):
    errors = []
    cta.check_asset(config, a, errors, "apk")
    return errors


class Tests(unittest.TestCase):
    def test_clean(self):
        self.assertEqual(problems(asset()), [])
        self.assertEqual(problems(asset(())), [], "an app whose variable is empty never matches, and that is fine")
        self.assertEqual(problems(asset((H, "cd" * 32))), [], "two fingerprints are a key rotation")

    def test_a_debug_entry_is_caught(self):
        a = asset()
        a["apps"].append({"name": "self (debug build)", "package": "io.github.namanwtf.engram.debug", "certs": [H], "classes": ["cards"]})
        errs = problems(a)
        self.assertTrue(any("debug entry" in e for e in errs), errs)
        self.assertTrue(any("differ" in e for e in errs), errs)

    def test_a_renamed_entry_is_caught_even_if_the_list_matches(self):
        c = copy.deepcopy(CONFIG)
        c["apps"][1]["name"] = "debug-orbit"
        a = asset()
        a["apps"][1]["name"] = "debug-orbit"
        self.assertTrue(any("debug entry" in e for e in problems(a, c)))

    def test_a_changed_class_list_is_caught(self):
        a = asset()
        a["apps"][1]["classes"] = ["memory.read.general", "memory.read.sensitive"]
        self.assertTrue(any("differ" in e for e in problems(a)))

    def test_bad_fingerprints_are_caught(self):
        for bad in (("AB" * 32,), ("ab" * 31,), (H, H, H), ("zz" * 32,)):
            self.assertTrue(any("certs" in e for e in problems(asset(bad))), bad)

    def test_the_class_ladder_in_the_config(self):
        errors = []
        cta.check_config({"apps": [{"name": "x", "classes": ["memory.read.sensitive", "memory.read.general"]}]}, errors)
        self.assertTrue(errors)
        errors = []
        cta.check_config(CONFIG, errors)
        self.assertEqual(errors, [])

    TREE = """N: android=http://schemas.android.com/apk/res/android
  E: manifest (line=2)
    E: queries (line=13)
      E: package (line=14)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.x.valence" (Raw: "com.x.valence")
      E: package (line=15)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="org.x.orbit" (Raw: "org.x.orbit")
    E: application (line=20)
      E: activity (line=21)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.x.Main" (Raw: "com.x.Main")
"""

    def test_queries_must_be_the_pinned_packages(self):
        self.assertEqual(sorted(cta.queries_of(self.TREE)), ["com.x.valence", "org.x.orbit"])
        errors = []
        cta.check_queries(CONFIG, self.TREE, errors, "apk")
        self.assertEqual(errors, [])
        errors = []
        cta.check_queries(CONFIG, self.TREE.replace("org.x.orbit", "com.evil"), errors, "apk")
        self.assertTrue(errors)
        errors = []
        cta.check_queries(CONFIG, self.TREE.split("    E: queries")[0] + "    E: application (line=20)\n", errors, "apk")
        self.assertTrue(errors, "no <queries> at all is also wrong")


if __name__ == "__main__":
    unittest.main()
