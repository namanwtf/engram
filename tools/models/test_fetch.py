#!/usr/bin/env python3
"""Tests of tools/models/fetch.py without a network: the publisher's API and the downloads are served from memory."""
import hashlib
import importlib.util
import io
import json
import os
import tempfile
import unittest

spec = importlib.util.spec_from_file_location("fetch", os.path.join(os.path.dirname(__file__), "fetch.py"))
fetch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fetch)

REAL_GET = fetch.get
REV = "0123456789abcdef0123456789abcdef01234567"
ONNX_URL = f"https://huggingface.co/o/r/resolve/{REV}/onnx/m.onnx"
TEXT_URL = f"https://raw.githubusercontent.com/o/r/{REV}/d/dict.txt"
ONNX = b"\x08" + bytes(range(200))
TEXT = "a\nb\nह\n".encode()


def blob(b):
    return hashlib.sha1(b"blob %d\0" % len(b) + b).hexdigest()


class Server:
    """Answers fetch.get() from a dict of url -> bytes (or an exception)."""

    def __init__(self, routes):
        self.routes = routes

    def __call__(self, url, attempts=4, timeout=120):
        r = self.routes[url]
        if isinstance(r, Exception):
            raise r
        return io.BytesIO(r)


def entry(id_, url, name, fmt, sha=None, size=None, max_bytes=1000):
    return {"id": id_, "feature": "ocr", "role": "x", "purpose": "p", "format": fmt, "fileName": name, "licence": "Apache-2.0",
            "sourceUrl": "https://example.org", "downloadUrl": url, "publisherPage": "https://example.org", "sizeBytes": size,
            "maxBytes": max_bytes, "sha256": sha, "minRamMb": 1, "minSdk": 26, "note": ""}


class Tests(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.routes = {
            ONNX_URL: ONNX,
            f"https://huggingface.co/api/models/o/r/tree/{REV}/onnx": json.dumps([
                {"type": "file", "path": "onnx/m.onnx", "size": len(ONNX), "oid": "x",
                 "lfs": {"oid": hashlib.sha256(ONNX).hexdigest(), "size": len(ONNX)}}]).encode(),
            TEXT_URL: TEXT,
            f"https://api.github.com/repos/o/r/contents/d/dict.txt?ref={REV}": json.dumps({"size": len(TEXT), "sha": blob(TEXT)}).encode(),
        }
        fetch.get = Server(self.routes)

    def run_on(self, models):
        path = os.path.join(self.dir, "models.json")
        with open(path, "w", encoding="utf-8") as f:
            json.dump({"version": 1, "models": models}, f)
        out = os.path.join(self.dir, "out")
        import sys
        argv = sys.argv
        sys.argv = ["fetch.py", "--catalog", path, "--out", out]
        try:
            fetch.main()
            code = 0
        except SystemExit as e:
            code = e.code
        finally:
            sys.argv = argv
        with open(os.path.join(out, "results.json"), encoding="utf-8") as f:
            results = json.load(f)
        with open(os.path.join(out, "models.pinned.json"), encoding="utf-8") as f:
            pinned = json.load(f)
        return code, results, pinned

    def test_a_good_run_proposes_the_pins(self):
        code, results, pinned = self.run_on([entry("m", ONNX_URL, "m.onnx", "onnx"), entry("d", TEXT_URL, "dict.txt", "text")])
        self.assertEqual(code, 0)
        self.assertEqual(results["failed"], [])
        self.assertEqual([f["publisherCheck"] for f in results["files"]], ["match", "match"])
        self.assertEqual(pinned["models"][0]["sha256"], hashlib.sha256(ONNX).hexdigest())
        self.assertEqual(pinned["models"][0]["sizeBytes"], len(ONNX))
        self.assertEqual(pinned["models"][1]["sha256"], hashlib.sha256(TEXT).hexdigest())
        with open(os.path.join(self.dir, "out", "files", "m"), "rb") as f:
            self.assertEqual(f.read(), ONNX)

    def test_a_download_that_differs_from_the_publisher_fails_and_is_not_pinned(self):
        self.routes[ONNX_URL] = ONNX[:-1]
        code, results, pinned = self.run_on([entry("m", ONNX_URL, "m.onnx", "onnx")])
        self.assertEqual(code, 1)
        self.assertEqual(results["files"][0]["publisherCheck"], "MISMATCH")
        self.assertIsNone(pinned["models"][0]["sha256"])

    def test_a_file_that_differs_from_an_existing_pin_fails(self):
        code, results, pinned = self.run_on([entry("d", TEXT_URL, "dict.txt", "text", sha="0" * 64, size=len(TEXT))])
        self.assertEqual(code, 1)
        self.assertEqual(results["files"][0]["pin"], "MISMATCH")
        self.assertEqual(pinned["models"][0]["sha256"], "0" * 64, "an existing pin is never rewritten by a failed check")

    def test_an_existing_pin_that_matches_is_kept(self):
        code, results, _ = self.run_on([entry("d", TEXT_URL, "dict.txt", "text", sha=hashlib.sha256(TEXT).hexdigest(), size=len(TEXT))])
        self.assertEqual(code, 0)
        self.assertEqual(results["files"][0]["pin"], "match")

    def test_a_file_over_its_ceiling_is_refused(self):
        code, results, _ = self.run_on([entry("m", ONNX_URL, "m.onnx", "onnx", max_bytes=100)])
        self.assertEqual(code, 1)
        self.assertIn("maxBytes", results["files"][0]["problems"][0])
        self.assertFalse(os.path.exists(os.path.join(self.dir, "out", "files", "m")))

    def test_a_link_without_a_fixed_revision_is_refused(self):
        code, results, _ = self.run_on([entry("m", "https://huggingface.co/o/r/resolve/main/m.onnx", "m.onnx", "onnx")])
        self.assertEqual(code, 1)
        self.assertIn("fixed-revision", results["files"][0]["problems"][0])

    def test_an_unreadable_publisher_api_fails_the_run(self):
        del self.routes[f"https://api.github.com/repos/o/r/contents/d/dict.txt?ref={REV}"]
        fetch.get = Server(self.routes)
        code, results, pinned = self.run_on([entry("d", TEXT_URL, "dict.txt", "text")])
        self.assertEqual(code, 1)
        self.assertEqual(results["files"][0]["publisherCheck"], "unavailable")
        self.assertIsNone(pinned["models"][0]["sha256"])



class TokenTests(unittest.TestCase):
    def test_the_token_goes_only_to_api_github_com_and_never_follows_a_redirect(self):
        seen = []
        real_open = fetch.urllib.request.urlopen
        fetch.urllib.request.urlopen = lambda req, timeout=None: seen.append(req) or io.BytesIO(b"")
        old = os.environ.get("GITHUB_TOKEN")
        os.environ["GITHUB_TOKEN"] = "t0ken"
        try:
            REAL_GET("https://api.github.com/repos/o/r/contents/x?ref=" + REV)
            REAL_GET("https://huggingface.co/o/r/resolve/" + REV + "/x")
        finally:
            fetch.urllib.request.urlopen = real_open
            if old is None:
                os.environ.pop("GITHUB_TOKEN", None)
            else:
                os.environ["GITHUB_TOKEN"] = old
        api, hf = seen
        self.assertEqual("Bearer t0ken", api.unredirected_hdrs.get("Authorization"))
        self.assertNotIn("Authorization", api.headers, "an ordinary header would be copied onto a redirect")
        self.assertNotIn("Authorization", hf.unredirected_hdrs)
        self.assertNotIn("Authorization", hf.headers)

if __name__ == "__main__":
    unittest.main()
