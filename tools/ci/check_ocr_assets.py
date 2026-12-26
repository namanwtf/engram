#!/usr/bin/env python3
"""Checks that the APKs carry the bundled English text reader (D449).

For each model id (the Latin reader by default: detector, Latin recogniser, dictionary) every APK must hold
assets/models/ocr/<id>.<format> whose bytes have exactly the size and SHA-256 that models.json pins, so a published APK can never
ship a reader that is missing, truncated or not the pinned file. Exits non-zero, naming every problem, when any APK fails.

Usage: python3 -I tools/ci/check_ocr_assets.py --catalog <models.json> [--only <id> ...] apk [apk ...]
"""
import argparse
import hashlib
import json
import sys
import zipfile

LATIN = ["ocr-det-ppocrv4", "ocr-rec-latin-ppocrv4", "ocr-dict-latin"]


def check(specs, ids, entries, apk, problems):
    """Appends to [problems] every id of [ids] whose asset is absent from [entries] (name -> (size, sha256)) or off its pin in [specs]."""
    for i in ids:
        spec = specs.get(i)
        if spec is None:
            problems.append(f"{apk}: {i} is not in the catalog")
            continue
        if spec.get("sha256") is None or spec.get("sizeBytes") is None:
            problems.append(f"{apk}: {i} is not pinned (no sha256/sizeBytes)")
            continue
        name = f"assets/models/ocr/{i}.{spec['format']}"
        got = entries.get(name)
        if got is None:
            problems.append(f"{apk}: missing {name}")
            continue
        size, sha = got
        if size != spec["sizeBytes"]:
            problems.append(f"{apk}: {name} is {size} bytes, the pin says {spec['sizeBytes']}")
        elif sha != spec["sha256"]:
            problems.append(f"{apk}: {name} sha256 {sha} does not match the pin {spec['sha256']}")


def entries_of(apk):
    """name -> (uncompressed size, SHA-256) for every assets/models/ocr/ file in the APK."""
    out = {}
    with zipfile.ZipFile(apk) as z:
        for name in z.namelist():
            if name.startswith("assets/models/ocr/"):
                data = z.read(name)
                out[name] = (len(data), hashlib.sha256(data).hexdigest())
    return out


def main():
    p = argparse.ArgumentParser(description="Check that the APKs carry the bundled OCR model files")
    p.add_argument("--catalog", required=True)
    p.add_argument("--only", action="append", default=[], help="only this id (repeatable); default: the Latin reader")
    p.add_argument("apks", nargs="+")
    a = p.parse_args()
    with open(a.catalog, encoding="utf-8") as f:
        specs = {m["id"]: m for m in json.load(f)["models"]}
    ids = a.only or LATIN
    problems = []
    for apk in a.apks:
        check(specs, ids, entries_of(apk), apk, problems)
        print(f"{apk}: checked {len(ids)} model asset(s)", flush=True)
    if problems:
        for pr in problems:
            print("FAILED: " + pr, file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()
