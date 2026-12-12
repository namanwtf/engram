#!/usr/bin/env python3
"""Print every failing test of the JUnit XML reports under the given directories, with the start of its stack trace.
Used after a failed test step, so the reason is in the job log without downloading an artifact."""
import glob
import sys
import xml.etree.ElementTree as ET

shown = 0
for root_dir in sys.argv[1:]:
    for path in sorted(glob.glob(root_dir + "/**/*.xml", recursive=True)):
        try:
            tree = ET.parse(path)
        except ET.ParseError:
            continue
        for case in tree.iter("testcase"):
            for kind in ("failure", "error"):
                for f in case.findall(kind):
                    shown += 1
                    print(f"::error::{case.get('classname')}.{case.get('name')}: {(f.get('message') or '')[:300]}")
                    print("\n".join((f.text or "").splitlines()[:25]))
print(f"{shown} failing test(s) found")
