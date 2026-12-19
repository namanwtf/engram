#!/usr/bin/env python3
"""Tests of tools/models/instrument_summary.py on made-up `am instrument -r` output."""
import importlib.util
import json
import os
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("instrument_summary", os.path.join(os.path.dirname(__file__), "instrument_summary.py"))
summary = importlib.util.module_from_spec(spec)
spec.loader.exec_module(summary)


def block(test, code, stack=None):
    lines = ["INSTRUMENTATION_STATUS: class=io.github.namanwtf.engram.OcrInstrumentedTest", "INSTRUMENTATION_STATUS: current=1",
             "INSTRUMENTATION_STATUS: numtests=3", f"INSTRUMENTATION_STATUS: test={test}"]
    if stack:
        lines.append("INSTRUMENTATION_STATUS: stack=" + stack)
        lines.append("\tat org.junit.Assert.fail(Assert.java:89)")
    lines.append("INSTRUMENTATION_STATUS: stream=")
    lines.append(f"INSTRUMENTATION_STATUS_CODE: {code}")
    return lines


END = ["INSTRUMENTATION_RESULT: stream=", "", "Time: 12.5", "", "OK (2 tests)", "", "INSTRUMENTATION_CODE: -1"]


def run(lines):
    d = tempfile.mkdtemp()
    out = os.path.join(d, "instrument.txt")
    with open(out, "w") as f:
        f.write("\n".join(lines) + "\n")
    try:
        summary.sys.argv = ["x", out]
        summary.main()
        code = 0
    except SystemExit as e:
        code = e.code
    with open(os.path.join(d, "instrument.summary.json")) as f:
        return code, json.load(f)


class Tests(unittest.TestCase):
    def test_passed_and_skipped(self):
        code, s = run(block("a", 1) + block("a", 0) + block("b", 1) + block("b", -4, "AssumptionViolatedException: needs 2700 MB") + END)
        self.assertEqual(code, 0)
        self.assertEqual([t["result"] for t in s["tests"]], ["passed", "skipped"])
        self.assertIn("2700 MB", s["tests"][1]["detail"][0])

    def test_a_failure_fails(self):
        code, s = run(block("a", 1) + block("a", -2, "java.lang.AssertionError: found 3 of 15 words") + END)
        self.assertEqual(code, 1)
        self.assertEqual(s["counts"], {"failed": 1})

    def test_a_crash_fails(self):
        code, s = run(block("a", 1) + ["INSTRUMENTATION_RESULT: shortMsg=Process crashed.", "INSTRUMENTATION_CODE: 0"])
        self.assertEqual(code, 1)
        self.assertTrue(s["crashed"])

    def test_nothing_passed_fails(self):
        code, _ = run(block("a", 1) + block("a", -4, "AssumptionViolatedException: no files") + END)
        self.assertEqual(code, 1)

    def test_cut_off_output_fails(self):
        code, s = run(block("a", 1) + block("a", 0))
        self.assertEqual(code, 1)
        self.assertTrue(s["crashed"])


if __name__ == "__main__":
    unittest.main()
