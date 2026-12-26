#!/usr/bin/env python3
"""Tests of tools/ci/check_ocr_assets.py: a present-and-pinned asset passes; a missing, wrong-size, wrong-hash or unpinned one is caught."""
import importlib.util
import os
import unittest

spec = importlib.util.spec_from_file_location("check_ocr_assets", os.path.join(os.path.dirname(__file__), "check_ocr_assets.py"))
coa = importlib.util.module_from_spec(spec)
spec.loader.exec_module(coa)

SPECS = {
    "ocr-det-ppocrv4": {"format": "onnx", "sizeBytes": 100, "sha256": "aa" * 32},
    "ocr-rec-latin-ppocrv4": {"format": "onnx", "sizeBytes": 200, "sha256": "bb" * 32},
    "ocr-dict-latin": {"format": "text", "sizeBytes": 10, "sha256": "cc" * 32},
    "speech-whisper-tiny-encoder": {"format": "onnx", "sizeBytes": 300, "sha256": "dd" * 32},
    "ocr-unpinned": {"format": "onnx", "sizeBytes": None, "sha256": None},
}
IDS = ["ocr-det-ppocrv4", "ocr-rec-latin-ppocrv4", "ocr-dict-latin", "speech-whisper-tiny-encoder"]
GOOD = {
    "assets/models/ocr/ocr-det-ppocrv4.onnx": (100, "aa" * 32),
    "assets/models/ocr/ocr-rec-latin-ppocrv4.onnx": (200, "bb" * 32),
    "assets/models/ocr/ocr-dict-latin.text": (10, "cc" * 32),
    "assets/models/speech/speech-whisper-tiny-encoder.onnx": (300, "dd" * 32),
}


def problems(entries, ids=IDS, specs=SPECS):
    out = []
    coa.check(specs, ids, entries, "apk", out)
    return out


class Tests(unittest.TestCase):
    def test_all_present_and_pinned_passes(self):
        self.assertEqual(problems(GOOD), [])

    def test_speech_asset_uses_the_speech_subdir(self):
        self.assertEqual(coa.asset_name("speech-whisper-tiny-encoder", "onnx"), "assets/models/speech/speech-whisper-tiny-encoder.onnx")
        self.assertEqual(coa.asset_name("ocr-det-ppocrv4", "onnx"), "assets/models/ocr/ocr-det-ppocrv4.onnx")

    def test_a_missing_speech_asset_is_caught(self):
        e = dict(GOOD)
        del e["assets/models/speech/speech-whisper-tiny-encoder.onnx"]
        self.assertTrue(any("missing" in p and "speech-whisper-tiny-encoder" in p for p in problems(e)), problems(e))

    def test_a_missing_asset_is_caught(self):
        e = dict(GOOD)
        del e["assets/models/ocr/ocr-dict-latin.text"]
        self.assertTrue(any("missing" in p and "ocr-dict-latin" in p for p in problems(e)), problems(e))

    def test_a_wrong_size_is_caught(self):
        e = dict(GOOD)
        e["assets/models/ocr/ocr-det-ppocrv4.onnx"] = (99, "aa" * 32)
        self.assertTrue(any("99 bytes" in p for p in problems(e)), problems(e))

    def test_a_wrong_hash_is_caught(self):
        e = dict(GOOD)
        e["assets/models/ocr/ocr-rec-latin-ppocrv4.onnx"] = (200, "dd" * 32)
        self.assertTrue(any("does not match the pin" in p for p in problems(e)), problems(e))

    def test_an_unknown_id_is_caught(self):
        self.assertTrue(any("not in the catalog" in p for p in problems(GOOD, ids=["ocr-does-not-exist"])))

    def test_an_unpinned_id_is_caught(self):
        self.assertTrue(any("not pinned" in p for p in problems(GOOD, ids=["ocr-unpinned"])))


if __name__ == "__main__":
    unittest.main()
