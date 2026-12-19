#!/usr/bin/env python3
"""Downloads every model file of models.json from its downloadUrl, measures it and proposes the pins (docs/models.md).

Run by .github/workflows/models.yml on GitHub's runners, never by the app (Engram has no network). It changes nothing in the
repository: it writes into --out

    files/<id>            the downloaded file, under its id (two entries can share a publisher's file name)
    results.json          per file: size, SHA-256, the publisher's own hash when it can be read, and what the check found
    models.pinned.json    models.json with sizeBytes and sha256 filled in from this run, for the owner to review and copy

and exits with 1 when any file failed: a download error, a file over its maxBytes, a size or hash that differs from what the
publisher's API states, or a file that differs from a pin already in models.json (a pinned file that changed upstream is never
re-pinned silently). The publisher's hash comes from a second request to the same host (Hugging Face's tree API, GitHub's contents
API); it catches a truncated or altered download, not a publisher who replaced the file at the same revision, which the revision in
every link rules out on both hosts.

Usage: python3 -I tools/models/fetch.py --catalog core/src/main/resources/io/github/namanwtf/engram/core/models/models.json --out DIR
"""
import argparse
import hashlib
import json
import os
import re
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HF = re.compile(r"^https://huggingface\.co/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/resolve/([0-9a-f]{40})/(.+)$")
GH = re.compile(r"^https://raw\.githubusercontent\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/([0-9a-f]{40})/(.+)$")
CHUNK = 1 << 16
USER_AGENT = "engram-models-workflow"


def get(url, attempts=4, timeout=120):
    """Opens [url] with retries on network errors and 5xx/429 answers; returns the open response."""
    for i in range(attempts):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            token = os.environ.get("GITHUB_TOKEN")
            if token and url.startswith("https://api.github.com/"):
                # unredirected: urllib copies ordinary headers onto a redirect to any host; the token stays with api.github.com
                req.add_unredirected_header("Authorization", "Bearer " + token)
            return urllib.request.urlopen(req, timeout=timeout)
        except urllib.error.HTTPError as e:
            if e.code < 500 and e.code != 429 or i == attempts - 1:
                raise
        except (urllib.error.URLError, TimeoutError, ConnectionError):
            if i == attempts - 1:
                raise
        time.sleep(2 ** i * 3)


def download(url, target, max_bytes):
    """Streams [url] into [target], stopping past [max_bytes]. Returns (size, sha256, git blob sha1) or raises."""
    sha = hashlib.sha256()
    size = 0
    part = target + ".part"
    try:
        with get(url) as r, open(part, "wb") as out:
            while True:
                chunk = r.read(CHUNK)
                if not chunk:
                    break
                size += len(chunk)
                if size > max_bytes:
                    raise ValueError(f"larger than maxBytes ({max_bytes})")
                sha.update(chunk)
                out.write(chunk)
    except BaseException:
        if os.path.exists(part):
            os.unlink(part)
        raise
    os.replace(part, target)
    # git's blob id needs the size first, so it is computed in a second pass over the file
    blob = hashlib.sha1(b"blob %d\0" % size)
    with open(target, "rb") as f:
        for chunk in iter(lambda: f.read(CHUNK), b""):
            blob.update(chunk)
    return size, sha.hexdigest(), blob.hexdigest()


def publisher_says(url):
    """What the publisher's API states about the file at [url]: {"size", "sha256" or "gitBlob"}, or {"unavailable": why}."""
    try:
        m = HF.match(url)
        if m:
            repo, rev, path = m.groups()
            folder = path.rsplit("/", 1)[0] if "/" in path else ""
            api = f"https://huggingface.co/api/models/{repo}/tree/{rev}" + (f"/{urllib.parse.quote(folder)}" if folder else "")
            with get(api) as r:
                entries = json.load(r)
            e = next((e for e in entries if e.get("path") == path), None)
            if e is None:
                return {"unavailable": f"{path} is not listed at {rev}"}
            if e.get("lfs"):
                return {"size": e["lfs"]["size"], "sha256": e["lfs"]["oid"], "source": api}
            return {"size": e["size"], "gitBlob": e["oid"], "source": api}
        m = GH.match(url)
        if m:
            repo, rev, path = m.groups()
            api = f"https://api.github.com/repos/{repo}/contents/{urllib.parse.quote(path)}?ref={rev}"
            with get(api) as r:
                e = json.load(r)
            return {"size": e["size"], "gitBlob": e["sha"], "source": api}
        return {"unavailable": "no API for this host"}
    except Exception as e:  # noqa: BLE001 - recorded, and the run fails on it below
        return {"unavailable": f"{type(e).__name__}: {e}"}


def check(spec, out_dir):
    r = {"id": spec["id"], "fileName": spec["fileName"], "downloadUrl": spec.get("downloadUrl"), "licence": spec["licence"],
         "maxBytes": spec["maxBytes"], "pinnedBefore": spec.get("sha256"), "problems": []}
    url = spec.get("downloadUrl") or ""
    if not (HF.match(url) or GH.match(url)):
        r["problems"].append("downloadUrl is not a fixed-revision link on huggingface.co or raw.githubusercontent.com")
        return r
    target = os.path.join(out_dir, "files", spec["id"])
    try:
        size, sha, blob = download(url, target, spec["maxBytes"])
    except Exception as e:  # noqa: BLE001
        r["problems"].append(f"download failed: {type(e).__name__}: {e}")
        return r
    r.update(sizeBytes=size, sha256=sha, gitBlob=blob)
    said = publisher_says(url)
    r["publisher"] = said
    if "unavailable" in said:
        r["publisherCheck"] = "unavailable"
        r["problems"].append("the publisher's size and hash could not be read: " + said["unavailable"])
    else:
        ok = said["size"] == size and (said.get("sha256") == sha if "sha256" in said else said.get("gitBlob") == blob)
        r["publisherCheck"] = "match" if ok else "MISMATCH"
        if not ok:
            r["problems"].append("the download differs from what the publisher states")
    if spec.get("sha256") is not None:
        same = spec["sha256"] == sha and spec.get("sizeBytes") == size
        r["pin"] = "match" if same else "MISMATCH"
        if not same:
            r["problems"].append("the file differs from the pin in models.json")
    else:
        r["pin"] = "none"
    return r


def main():
    p = argparse.ArgumentParser(description="Download, measure and propose pins for models.json")
    p.add_argument("--catalog", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--only", action="append", default=[], help="only this id (repeatable); default: every entry")
    a = p.parse_args()
    with open(a.catalog, encoding="utf-8") as f:
        catalog = json.load(f)
    os.makedirs(os.path.join(a.out, "files"), exist_ok=True)
    results = []
    for spec in catalog["models"]:
        if a.only and spec["id"] not in a.only:
            continue
        r = check(spec, a.out)
        results.append(r)
        state = "ok" if not r["problems"] else "FAILED: " + "; ".join(r["problems"])
        print(f"{spec['id']}: {r.get('sizeBytes', '-')} bytes, sha256 {r.get('sha256', '-')}, {state}", flush=True)

    by_id = {r["id"]: r for r in results}
    pinned = json.loads(json.dumps(catalog))
    for spec in pinned["models"]:
        r = by_id.get(spec["id"])
        if r and not r["problems"]:
            spec["sizeBytes"] = r["sizeBytes"]
            spec["sha256"] = r["sha256"]
    with open(os.path.join(a.out, "models.pinned.json"), "w", encoding="utf-8") as f:
        json.dump(pinned, f, ensure_ascii=False, indent=2)
        f.write("\n")
    with open(a.catalog, "rb") as f:
        catalog_sha = hashlib.sha256(f.read()).hexdigest()
    summary = {"catalogSha256": catalog_sha, "files": results, "failed": [r["id"] for r in results if r["problems"]]}
    with open(os.path.join(a.out, "results.json"), "w", encoding="utf-8") as f:
        json.dump(summary, f, ensure_ascii=False, indent=2)
        f.write("\n")
    if summary["failed"]:
        print("failed: " + ", ".join(summary["failed"]), file=sys.stderr)
        sys.exit(1)


if __name__ == "__main__":
    main()
