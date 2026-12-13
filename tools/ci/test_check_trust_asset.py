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

    def test_the_maker_packages_are_allowed_and_required(self):
        table = {"makers": [{"id": "a", "intents": [{"kind": "launch", "package": "com.maker.safe", "class": "x.A"},
                                                     {"kind": "battery", "package": "com.maker.safe", "class": "x.B"}]}]}
        makers = cta.maker_packages(table)
        self.assertEqual(makers, ["com.maker.safe"])
        tree = self.TREE.replace("    E: application", """      E: package (line=16)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.maker.safe" (Raw: "com.maker.safe")
    E: application""")
        errors = []
        cta.check_queries(CONFIG, tree, errors, "apk", makers=makers)
        self.assertEqual(errors, [])
        errors = []
        cta.check_queries(CONFIG, tree, errors, "apk")
        self.assertTrue(errors, "a package that is in neither list is caught")
        errors = []
        cta.check_queries(CONFIG, self.TREE, errors, "apk", makers=makers)
        self.assertTrue(errors, "a maker package missing from <queries> is caught")
        errors = []
        twice = tree.replace("    E: application", """      E: package (line=17)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="com.maker.safe" (Raw: "com.maker.safe")
    E: application""")
        cta.check_queries(CONFIG, twice, errors, "apk", makers=makers)
        self.assertEqual(len(errors), 1)
        self.assertIn("more than once", errors[0])

    def test_the_real_maker_table_is_in_the_source_manifest(self):
        import json
        import re
        root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
        table = json.load(open(os.path.join(root, "core", "src", "main", "resources", "engram", "maker-settings.json"), encoding="utf-8"))
        makers = cta.maker_packages(table)
        self.assertTrue(makers)
        manifest = open(os.path.join(root, "app", "src", "main", "AndroidManifest.xml"), encoding="utf-8").read()
        config = json.load(open(os.path.join(root, "config", "cosmos-trust.json"), encoding="utf-8"))
        queried = re.findall(r'<package android:name="([^"]+)"', manifest)
        self.assertEqual(sorted(queried), sorted(set(makers) | {a["package"] for a in config["apps"]}))

    def test_only_a_debug_apk_may_query_the_debug_build_of_a_pinned_app(self):
        tree = self.TREE.replace("    E: application", """      E: package (line=16)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="org.x.orbit.debug" (Raw: "org.x.orbit.debug")
    E: application""")
        errors = []
        cta.check_queries(CONFIG, tree, errors, "apk", debug=True)
        self.assertEqual(errors, [])
        errors = []
        cta.check_queries(CONFIG, tree, errors, "apk")
        self.assertTrue(errors, "a release APK must not see a debug build")
        errors = []
        cta.check_queries(CONFIG, tree.replace("org.x.orbit.debug", "com.evil.debug"), errors, "apk", debug=True)
        self.assertTrue(errors, "only the debug build of a pinned app")

    def test_exactly_one_link_service(self):
        svc = """      E: service (line=30)
        A: http://schemas.android.com/apk/res/android:name(0x01010003)="{name}" (Raw: "{name}")
        E: intent-filter (line=31)
          E: action (line=32)
            A: http://schemas.android.com/apk/res/android:name(0x01010003)="{action}" (Raw: "{action}")
"""
        one = self.TREE + svc.format(name="com.x.Link", action=cta.LINK_ACTION)
        errors = []
        cta.check_link_services(one, errors, "apk")
        self.assertEqual(errors, [])
        errors = []
        cta.check_link_services(one + svc.format(name="com.x.Fake", action=cta.LINK_ACTION), errors, "apk")
        self.assertTrue(errors, "two Link services in one package")
        errors = []
        cta.check_link_services(one + svc.format(name="com.x.Fake", action="com.x.debug.FAKE"), errors, "apk")
        self.assertEqual(errors, [], "a test service with its own action is fine")
        errors = []
        cta.check_link_services(self.TREE, errors, "apk")
        self.assertTrue(errors, "no Link service at all")
        two_filters = self.TREE + svc.format(name="com.x.Link", action=cta.LINK_ACTION) + """        E: intent-filter (line=40)
          E: action (line=41)
            A: http://schemas.android.com/apk/res/android:name(0x01010003)="{a}" (Raw: "{a}")
""".format(a=cta.LINK_ACTION)
        self.assertEqual(cta.link_components(two_filters), ["com.x.Link"])
        errors = []
        cta.check_link_services(two_filters, errors, "apk")
        self.assertEqual(errors, [], "one service with two Link filters is still one service")

    def test_both_debug_markers_are_known(self):
        self.assertIn(b"self (debug build)", cta.DEBUG_MARKERS)
        self.assertIn(b"atom (debug build)", cta.DEBUG_MARKERS)
        self.assertIn(b"io.github.namanwtf.atom.debug", cta.DEBUG_MARKERS)


class ReleaseWorkflowTest(unittest.TestCase):
    """The release build reads every app's fingerprint from the environment: a variable missing from the workflow is a release that
    silently trusts nobody in that slot. Every certVar of config/cosmos-trust.json (and Engram's own) must reach the build step."""

    def test_the_release_build_gets_every_fingerprint(self):
        root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
        import json
        names = ["ENGRAM_CERT_SHA256"] + [a["certVar"] for a in json.load(open(os.path.join(root, "config", "cosmos-trust.json")))["apps"]]
        text = open(os.path.join(root, ".github", "workflows", "release.yml"), encoding="utf-8").read()
        step = text.split("- name: Build and sign the release APK", 1)[1].split("run:", 1)[0]
        top = text.split("\njobs:", 1)[0]
        for n in names:
            want = n + ": ${{ vars." + n + " }}"
            self.assertIn(want, step, f"the build step does not pass {n}")
            self.assertIn(want, top, f"the workflow env does not carry {n}")


if __name__ == "__main__":
    unittest.main()
