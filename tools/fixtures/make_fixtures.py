#!/usr/bin/env python3
"""Makes the test fixtures of the real-model tests (app/src/androidTest/assets/fixtures, docs/models.md).

Everything here is made up by this script: three phone screenshots rendered from text (English, Hinglish in Latin script, Hindi in
Devanagari) and two short WAV files of synthetic sound (no voice). No personal data: the names, codes and dates are invented. The
outputs are dedicated to the public domain (CC0-1.0); the fonts used to draw the text (Noto Sans and Noto Sans Devanagari, SIL Open
Font License 1.1) are not copied into the repository, only the pictures drawn with them.

Usage:
    python3 -I tools/fixtures/make_fixtures.py --fonts DIR [--fetch-fonts] [--out app/src/androidTest/assets/fixtures]

DIR holds NotoSans-Regular.ttf and NotoSansDevanagari-Regular.ttf. With --fetch-fonts, a missing font is downloaded into DIR from the
Noto project at a fixed commit. Either way each font must have the SHA-256 below, so the pictures are drawn with the same glyphs every
time. Needs Pillow built with libraqm (for Devanagari shaping: conjuncts and vowel signs).
"""
import argparse
import hashlib
import json
import math
import os
import struct
import sys
import urllib.request
import wave

NOTO = "https://raw.githubusercontent.com/notofonts/notofonts.github.io/1b7533d520de10deaac4179bd5c4735410868e2f/fonts"
FONTS = {
    "NotoSans-Regular.ttf": (
        NOTO + "/NotoSans/hinted/ttf/NotoSans-Regular.ttf",
        "478c558ea716033cd60c03438f628dfa75694dcf6b5f6d505a2f05fd2b4f3823",
    ),
    "NotoSansDevanagari-Regular.ttf": (
        NOTO + "/NotoSansDevanagari/hinted/ttf/NotoSansDevanagari-Regular.ttf",
        "4e3c66638958c3e2ab5d37f47a8deb89fffeb7be9985c665a519bbc7ba762313",
    ),
}

# Each screenshot: a title for the app bar, the lines of the page, and the words a reader must find (lowercase; compared after the
# reader's text is lowercased and split on anything that is not a letter, a digit or a Devanagari sign).
SCREENS = [
    {
        "name": "ocr-english.png",
        "script": "latin",
        "font": "NotoSans-Regular.ttf",
        "title": "Tickets",
        "lines": [
            "Booking confirmed",
            "Train 12951 to Mumbai",
            "Departs 21 March at 17:40",
            "Coach B4, seat 32",
            "Booking code QX7RTA",
            "Meet Asha at the station gate",
        ],
        "words": ["booking", "confirmed", "train", "12951", "mumbai", "departs", "march", "coach", "seat", "code", "qx7rta",
                  "meet", "asha", "station", "gate"],
    },
    {
        "name": "ocr-hinglish.png",
        "script": "latin",
        "font": "NotoSans-Regular.ttf",
        "title": "Chat",
        "lines": [
            "Kal subah 9 baje milte hain",
            "Doctor ka appointment Friday ko hai",
            "Dawai lena mat bhoolna",
            "Haan, main reminder laga dunga",
        ],
        "words": ["kal", "subah", "baje", "milte", "hain", "doctor", "appointment", "friday", "dawai", "lena", "bhoolna", "haan",
                  "reminder", "laga", "dunga"],
    },
    {
        "name": "ocr-devanagari.png",
        "script": "devanagari",
        "font": "NotoSansDevanagari-Regular.ttf",
        "title": "संदेश",
        "lines": [
            "कल सुबह नौ बजे मिलते हैं",
            "डॉक्टर का अपॉइंटमेंट शुक्रवार को है",
            "दवाई लेना मत भूलना",
            "बिजली का बिल भरना है",
        ],
        "words": ["कल", "सुबह", "बजे", "मिलते", "हैं", "डॉक्टर", "शुक्रवार", "दवाई", "लेना", "भूलना", "बिजली", "बिल"],
    },
]

SAMPLE_RATE = 16_000  # what Engram records and Whisper reads (VoiceFormat.SAMPLE_RATE)

SOUNDS = [
    {"name": "voice-tone.wav", "what": "2 s of a 440 Hz tone, faded in and out, then 0.5 s of silence"},
    {"name": "voice-chirp.wav", "what": "0.5 s of silence, a 3 s sweep from 300 Hz to 3000 Hz with a slow tremolo, 0.5 s of silence"},
]

WIDTH, HEIGHT = 1080, 1600  # a phone screenshot, under 2.5:1 so Engram reads it whole (docs/models.md)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 16), b""):
            h.update(chunk)
    return h.hexdigest()


def font_path(fonts, name, fetch):
    path = os.path.join(fonts, name)
    url, want = FONTS[name]
    if not os.path.isfile(path):
        if not fetch:
            sys.exit(f"missing {path}: download {url} or pass --fetch-fonts")
        os.makedirs(fonts, exist_ok=True)
        with urllib.request.urlopen(url, timeout=60) as r, open(path + ".part", "wb") as out:
            out.write(r.read(4 << 20))
        os.replace(path + ".part", path)
    got = sha256(path)
    if got != want:
        sys.exit(f"{path}: SHA-256 {got}, expected {want}")
    return path


def draw_screen(spec, fonts, fetch, out):
    from PIL import Image, ImageDraw, ImageFont, features

    if not features.check("raqm"):
        sys.exit("Pillow has no libraqm: Devanagari would be drawn without shaping")
    path = font_path(fonts, spec["font"], fetch)
    title = ImageFont.truetype(path, 52, layout_engine=ImageFont.Layout.RAQM)
    body = ImageFont.truetype(path, 46, layout_engine=ImageFont.Layout.RAQM)
    img = Image.new("RGB", (WIDTH, HEIGHT), (250, 250, 250))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, WIDTH, 84], fill=(240, 240, 240))  # status bar
    d.rectangle([0, 84, WIDTH, 230], fill=(255, 255, 255))  # app bar
    d.text((56, 120), spec["title"], font=title, fill=(20, 20, 20))
    y = 300
    for i, line in enumerate(spec["lines"]):
        # alternate the lines between plain rows and chat-like bubbles, as screenshots mix them
        box = d.textbbox((0, 0), line, font=body)
        w, h = box[2] - box[0], box[3] - box[1]
        x = 56 if i % 2 == 0 else WIDTH - 56 - w - 48
        if i % 2:
            d.rounded_rectangle([x - 28, y + box[1] - 26, x + w + 28, y + box[3] + 26], radius=28, fill=(225, 238, 255))
        d.text((x, y), line, font=body, fill=(30, 30, 30))
        y += h + 110
    target = os.path.join(out, spec["name"])
    img.save(target, format="PNG", optimize=True)
    return target


def samples_for(name):
    n = lambda s: int(s * SAMPLE_RATE)
    out = []
    if name == "voice-tone.wav":
        total, fade = n(2.0), n(0.05)
        for i in range(total):
            env = min(1.0, i / fade, (total - i) / fade)
            out.append(0.3 * env * math.sin(2 * math.pi * 440 * i / SAMPLE_RATE))
        out += [0.0] * n(0.5)
    elif name == "voice-chirp.wav":
        out += [0.0] * n(0.5)
        total, f0, f1 = n(3.0), 300.0, 3000.0
        phase = 0.0
        for i in range(total):
            t = i / SAMPLE_RATE
            f = f0 * (f1 / f0) ** (t / 3.0)
            phase += 2 * math.pi * f / SAMPLE_RATE
            env = min(1.0, i / n(0.05), (total - i) / n(0.05)) * (0.6 + 0.4 * math.sin(2 * math.pi * 4 * t))
            out.append(0.25 * env * math.sin(phase))
        out += [0.0] * n(0.5)
    else:
        raise ValueError(name)
    return out


def write_wav(name, out):
    target = os.path.join(out, name)
    with wave.open(target, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SAMPLE_RATE)
        w.writeframes(b"".join(struct.pack("<h", int(round(max(-1.0, min(1.0, s)) * 32767))) for s in samples_for(name)))
    return target


def main():
    p = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    p.add_argument("--fonts", required=True, help="folder with the two Noto fonts")
    p.add_argument("--fetch-fonts", action="store_true", help="download a missing font (fixed commit, checked hash)")
    p.add_argument("--out", default=os.path.join(os.path.dirname(__file__), "..", "..", "app", "src", "androidTest", "assets", "fixtures"))
    a = p.parse_args()
    out = os.path.normpath(a.out)
    os.makedirs(out, exist_ok=True)
    index = {"licence": "CC0-1.0", "madeBy": "tools/fixtures/make_fixtures.py", "screens": [], "sounds": []}
    for s in SCREENS:
        draw_screen(s, a.fonts, a.fetch_fonts, out)
        index["screens"].append({k: s[k] for k in ("name", "script", "lines", "words")})
    for s in SOUNDS:
        write_wav(s["name"], out)
        index["sounds"].append({"name": s["name"], "sampleRate": SAMPLE_RATE, "speech": False, "what": s["what"]})
    with open(os.path.join(out, "fixtures.json"), "w", encoding="utf-8") as f:
        json.dump(index, f, ensure_ascii=False, indent=2)
        f.write("\n")
    for name in sorted(os.listdir(out)):
        print(f"{sha256(os.path.join(out, name))}  {name}")


if __name__ == "__main__":
    main()
