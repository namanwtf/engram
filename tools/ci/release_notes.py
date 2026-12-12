#!/usr/bin/env python3
"""Print the CHANGELOG.md section for a version: release_notes.py CHANGELOG.md 0.1.0 (exit 1 when there is none)."""
import re
import sys

path, version = sys.argv[1], sys.argv[2]
text = open(path, encoding="utf-8").read()
m = re.search(rf"^## \[?{re.escape(version)}\]?(?=[\s]|$).*?$\n(.*?)(?=^## |\Z)", text, re.S | re.M)
if not m or not m.group(1).strip():
    sys.stderr.write(f"CHANGELOG.md has no notes for {version}\n")
    sys.exit(1)
print(m.group(1).strip() + "\n")
