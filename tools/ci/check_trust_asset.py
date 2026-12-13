#!/usr/bin/env python3
"""Check the Cosmos Link allowlist that is built into an Engram APK (assets/cosmos-trust.json) against config/cosmos-trust.json.

Usage: check_trust_asset.py [--config FILE] [--makers FILE] [--aapt2 PATH] [--debug] APK...

Fails when:
  * the asset is missing, not valid JSON, or does not list exactly the apps of the config (same names, packages and classes, same order);
  * an app has more than two fingerprints, or a fingerprint that is not 64 lower-case hex digits;
  * a debug entry is in it: the debug build trusts itself from code (BuildConfig.DEBUG_TRUST), never from the asset, so no app of a
    release build may be named like a debug build, and the release dex must not carry the debug entry's name ("self (debug build)");
  * the config lists a read class without the classes below it (personal needs general, sensitive needs personal);
  * the release dex carries the debug AI provider entry's name ("atom (debug build)") or its package: a debug build may also trust the debug build of
    Atom (same debug key), a release build never;
  * with --aapt2: the manifest's <queries> packages are not the config's packages plus the packages of the maker table
    (core/src/main/resources/engram/maker-settings.json, --makers): package visibility for the pinned callers and for the phone
    makers' background settings pages the setup guide resolves before opening (D123); nothing more.
    A debug APK may also query the ".debug" package of a pinned app (the debug build of Atom); a release APK may not;
  * with --aapt2: the manifest has not exactly one component for the Cosmos Link action (a client expects one per package, debug
    builds included: a test-only service must use an action of its own).
"""
import argparse
import glob
import json
import os
import re
import subprocess
import sys
import zipfile

DEBUG_MARKER = b"self (debug build)"
DEBUG_MARKERS = [DEBUG_MARKER, b"atom (debug build)", b"io.github.namanwtf.atom.debug"]
LADDER = ["memory.read.general", "memory.read.personal", "memory.read.sensitive"]
HEX64 = re.compile(r"[0-9a-f]{64}")


def check_config(config, errors):
    for a in config.get("apps", []):
        classes = a.get("classes", [])
        for i, c in enumerate(LADDER):
            if c in classes and any(lower not in classes for lower in LADDER[:i]):
                errors.append(f"config: {a.get('name')} lists {c} without the read classes below it")


def check_asset(config, asset, errors, label):
    if asset.get("v") != 1:
        errors.append(f"{label}: asset version is not 1")
    apps, want = asset.get("apps"), config.get("apps", [])
    if not isinstance(apps, list):
        errors.append(f"{label}: asset has no apps list")
        return
    view = lambda xs: [(a.get("name"), a.get("package"), a.get("classes")) for a in xs]
    if view(apps) != view(want):
        errors.append(f"{label}: the apps of the asset differ from config/cosmos-trust.json (an entry was added, removed or changed): {view(apps)}")
    for a in apps:
        name, pkg = str(a.get("name", "")), str(a.get("package", ""))
        if re.search(r"debug|self", name, re.I) or pkg.endswith(".debug"):
            errors.append(f"{label}: debug entry in the release allowlist: {name} ({pkg})")
        certs = a.get("certs")
        if not isinstance(certs, list) or len(certs) > 2 or not all(isinstance(c, str) and HEX64.fullmatch(c) for c in certs):
            errors.append(f"{label}: {name}: certs must be at most two lower-case SHA-256 hex digests")


def queries_of(tree):
    """The package names of every <queries><package> in an aapt2 xmltree dump."""
    out, lines, i = [], tree.splitlines(), 0
    while i < len(lines):
        m = re.match(r"(\s*)E: queries ", lines[i])
        i += 1
        if not m:
            continue
        indent = len(m.group(1))
        while i < len(lines) and (len(lines[i]) - len(lines[i].lstrip())) > indent:
            if re.match(r"\s*E: package ", lines[i]):
                j = i + 1
                while j < len(lines) and not re.match(r"\s*E: ", lines[j]):
                    n = re.search(r'android:name\(0x[0-9a-f]+\)="([^"]+)"', lines[j])
                    if n:
                        out.append(n.group(1))
                    j += 1
            i += 1
    return out


def maker_packages(table):
    """The packages of every page in the maker table (core/src/main/resources/engram/maker-settings.json), each once."""
    out = []
    for m in table.get("makers", []):
        for i in m.get("intents", []):
            if i["package"] not in out:
                out.append(i["package"])
    return out


def check_queries(config, tree, errors, label, debug=False, makers=()):
    pinned = [a["package"] for a in config.get("apps", [])]
    want = set(pinned) | set(makers)
    listed = queries_of(tree)
    twice = sorted({p for p in listed if listed.count(p) > 1})
    if twice:
        errors.append(f"{label}: <queries> names {twice} more than once")
    got = set(listed)
    if debug:
        got = {p for p in got if not (p.endswith(".debug") and p[: -len(".debug")] in pinned)}
    if got != want:
        extra, missing = sorted(got - want), sorted(want - got)
        errors.append(f"{label}: <queries> packages differ from the pinned and maker packages: not allowed {extra}, missing {missing}")
    if "QUERY_ALL_PACKAGES" in tree:
        errors.append(f"{label}: QUERY_ALL_PACKAGES is not allowed")


LINK_ACTION = "io.github.namanwtf.cosmos.action.LINK"


def link_components(tree):
    """The components (activity, service, receiver, provider) with at least one intent filter for the Cosmos Link action."""
    out, current, indent = [], None, -1
    for line in tree.splitlines():
        depth = len(line) - len(line.lstrip())
        m = re.match(r"\s*E: (activity|activity-alias|service|receiver|provider) ", line)
        if m:
            current, indent = [m.group(1), None, False], depth
            out.append(current)
            continue
        if current is None or depth <= indent:
            if re.match(r"\s*E: ", line):
                current = None
            continue
        n = re.search(r':name\(0x[0-9a-f]+\)="([^"]+)"', line)
        if n and current[1] is None and depth == indent + 2:
            current[1] = n.group(1)
        if n and n.group(1) == LINK_ACTION:
            current[2] = True
    return [c[1] for c in out if c[2]]


def check_link_services(tree, errors, label):
    found = link_components(tree)
    if len(found) != 1:
        errors.append(f"{label}: {len(found)} components answer {LINK_ACTION} ({found}); a package must have exactly one Cosmos Link service")


def check_apk(apk, config, aapt2, debug, errors, makers=()):
    with zipfile.ZipFile(apk) as z:
        try:
            asset = json.loads(z.read("assets/cosmos-trust.json"))
        except KeyError:
            errors.append(f"{apk}: assets/cosmos-trust.json is missing")
            return
        except ValueError as e:
            errors.append(f"{apk}: assets/cosmos-trust.json is not valid JSON ({e})")
            return
        check_asset(config, asset, errors, apk)
        if not debug:
            for n in z.namelist():
                if not re.fullmatch(r"classes\d*\.dex", n):
                    continue
                dex = z.read(n)
                for marker in DEBUG_MARKERS:
                    if marker in dex:
                        errors.append(f"{apk}: {n} carries a debug trust entry ({marker.decode()}): DEBUG_TRUST is not compiled out")
    if aapt2:
        tree = subprocess.run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk], check=True, capture_output=True, text=True).stdout
        check_queries(config, tree, errors, apk, debug, makers)
        check_link_services(tree, errors, apk)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--config", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "config", "cosmos-trust.json"))
    ap.add_argument("--makers", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "core", "src", "main", "resources", "engram", "maker-settings.json"))
    ap.add_argument("--aapt2")
    ap.add_argument("--debug", action="store_true", help="a debug APK: the debug dex marker is expected there")
    ap.add_argument("apks", nargs="+")
    a = ap.parse_args()
    config = json.load(open(a.config, encoding="utf-8"))
    makers = maker_packages(json.load(open(a.makers, encoding="utf-8")))
    errors = []
    check_config(config, errors)
    for pattern in a.apks:
        files = glob.glob(pattern)
        if not files:
            errors.append(f"no APK matches {pattern}")
        for apk in files:
            check_apk(apk, config, a.aapt2, a.debug, errors, makers)
    if errors:
        print("\n".join("FAIL: " + e for e in errors))
        sys.exit(1)
    print("trust asset check passed")


if __name__ == "__main__":
    main()
