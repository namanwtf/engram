#!/usr/bin/env python3
"""Reads the raw output of `am instrument -r` (the real-model tests, .github/workflows/models.yml) and says how each test ended.

`am instrument` exits 0 even when tests fail, so this is what fails the workflow: it writes a JSON summary next to the output and
exits with 1 when a test failed, the run crashed, or no test passed at all. A test skipped by an assumption (a model this emulator
has too little memory for) is listed with its reason and does not fail the run.

Usage: python3 -I tools/models/instrument_summary.py OUTPUT.txt [SUMMARY.json]
"""
import json
import sys

# AndroidJUnitRunner's status codes (androidx.test.internal.runner.listener.InstrumentationResultPrinter)
STATUS = {"1": "started", "0": "passed", "-1": "error", "-2": "failed", "-3": "ignored", "-4": "skipped"}


def parse(text):
    tests, current, crashed, finished = [], {}, False, False
    key = None
    for line in text.splitlines():
        if line.startswith("INSTRUMENTATION_STATUS: "):
            k, _, v = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
            current[k] = v
            key = k
        elif line.startswith("INSTRUMENTATION_STATUS_CODE: "):
            code = line.split(": ", 1)[1].strip()
            if code != "1" and "test" in current:
                tests.append({"test": f"{current.get('class', '?')}#{current['test']}", "result": STATUS.get(code, code),
                              "detail": current.get("stack", "").strip().splitlines()[0:3]})
            current, key = {}, None
        elif line.startswith("INSTRUMENTATION_RESULT: shortMsg=") or line.startswith("INSTRUMENTATION_FAILED"):
            crashed = True
        elif line.startswith("INSTRUMENTATION_CODE: "):
            finished = True
            key = None
        elif key is not None:
            current[key] += "\n" + line  # a stack trace goes on over several lines
    return tests, crashed or not finished


def main():
    path = sys.argv[1]
    with open(path, encoding="utf-8", errors="replace") as f:
        tests, crashed = parse(f.read())
    summary = {"tests": tests, "crashed": crashed,
               "counts": {r: sum(1 for t in tests if t["result"] == r) for r in sorted({t["result"] for t in tests})}}
    out = sys.argv[2] if len(sys.argv) > 2 else path.rsplit(".", 1)[0] + ".summary.json"
    with open(out, "w", encoding="utf-8") as f:
        json.dump(summary, f, indent=2)
        f.write("\n")
    for t in tests:
        print(f"{t['result']:8} {t['test']}" + (f"  ({t['detail'][0]})" if t["detail"] and t["result"] != "passed" else ""))
    bad = [t for t in tests if t["result"] in ("failed", "error")]
    if crashed or bad or not any(t["result"] == "passed" for t in tests):
        print(f"::error::real-model tests: {len(bad)} failed, crashed={crashed}, passed={summary['counts'].get('passed', 0)}")
        sys.exit(1)


if __name__ == "__main__":
    main()
