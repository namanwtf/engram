# Models

Engram has no network, so models are **imported**: the user downloads a file in a browser, then picks it in Engram
(Settings > AI and reading > Reading files, Import; D374) with the system file picker. Engram asks for no storage permission: the picker hands it one
document. The pin table is `core/src/main/resources/io/github/namanwtf/engram/core/models/models.json`, compiled into the app.

**Status.** The import (pin table, hash check, Reading files) holds the OCR files and the speech (Whisper) files: on a phone a
speech model can now be installed by importing its files one by one in Reading files, Voice notes to text (D79). The speech code
opens the import's own checked files; there are no speech directories any more. **Every model file is pinned** (D386): each has a direct link at a fixed
revision of its publisher's repository (`downloadUrl`), and the size and SHA-256 that the Models workflow measured and checked
against the publisher. Importing the right file needs no typed confirmation; any other bytes are refused. The first run of the
workflow read every word of the three fixture screenshots and ran both Whisper models to the end on an x86_64 emulator (see
"Pinning and verifying"); nothing has yet been run on a phone (see "What is not verified").

**Bundled English reader (D449).** One exception to "models are imported": the English OCR set — the PP-OCRv4 detector, the English
PP-OCRv5 recogniser and its dictionary (`ocr-det-ppocrv4`, `ocr-rec-latin-ppocrv4`, `ocr-dict-latin`, ~12.6 MB) — ships inside the
APK so pictures read with nothing to download. The build still never reaches the network from the app: a Gradle task copies the three
pinned files into `assets/models/ocr/` after checking each against this table, CI fetches them with `tools/models/fetch.py` and
`tools/ci/check_ocr_assets.py` re-checks the shipped APKs, and the app seeds them on first run through the same hash-checked import.
Other scripts (Devanagari) stay a hand import.

**Bundled voice model (D450).** The same for voice: the four **whisper-tiny** files (encoder, decoder, tokenizer, generation config;
~43 MB) ship under `assets/models/speech/` and are seeded on first run, so voice notes transcribe with nothing to import. whisper-base
stays a hand import for its better quality on larger phones. The path is identical — the generalised `BundleModels` Gradle task
verifies each file against this table, CI fetches them with the reader, and the app installs them through the same hash-checked import.

| Purpose | Model | Licence | Source | In the import |
| --- | --- | --- | --- | --- |
| OCR | PP-OCRv4 detection (RapidOCR's ONNX conversion) + PP-OCRv5 Latin and Devanagari recognition (PaddlePaddle's ONNX exports), with their character lists | Apache-2.0 | huggingface.co/SWHL/RapidOCR, huggingface.co/PaddlePaddle, github.com/PaddlePaddle/PaddleOCR | yes, pinned (table below) |
| Speech to text | Whisper base, multilingual, ONNX (int8) | MIT (weights, OpenAI); export: see below | huggingface.co/onnx-community/whisper-base | yes, pinned (table below) |
| Speech to text (small phones) | Whisper tiny, multilingual, ONNX (int8) | MIT (weights, OpenAI); export: see below | huggingface.co/onnx-community/whisper-tiny | yes, pinned (table below) |
| Embeddings (optional) | multilingual-e5-small (int8 ONNX) | MIT | huggingface.co/intfloat | not in this version (D75) |

Minimum for the on-device models: Android 8.0; about 1.5 GB of RAM for OCR, 2 GB for whisper-tiny, 3 GB for whisper-base (all
estimates, none measured on a phone). Below that, or with no model imported, Engram degrades: typed notes, share, voice notes
(kept as audio, without text), pictures (kept, without their text), full-text and lexical-vector search, rule-based extraction
and the cards all keep working. A model whose licence is not OSI-approved is never added. A language model through llama.cpp is
not shipped in this version.

Calls and places (D140, D141) use no model: stays come from a fixed rule over location fixes (`StayDetector`), call names from the
dialer's cached name, place names from the person. No location or place-name database is shipped or downloaded.

The day sentence of the brief (D150; the Day page itself is gone, D340) uses no model either: it is fixed rules and string templates.

## OCR

### Pin table

| Id | Purpose | Candidate file | Licence | Where (fixed revision in `models.json`) | Size | SHA-256 | Needs |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `ocr-det-ppocrv4` | finds lines of text (PP-OCRv4 mobile detection, DB) | `PP-OCRv4/ch_PP-OCRv4_det_infer.onnx` | Apache-2.0 | huggingface.co/SWHL/RapidOCR @ `1cfba2e` | 4.7 MB | `d2a7720d…` | Android 8.0, 1.5 GB RAM |
| `ocr-rec-latin-ppocrv4` | reads English and Latin-script lines (PP-OCRv5 mobile, CTC) | `inference.onnx` | Apache-2.0 | huggingface.co/PaddlePaddle/en_PP-OCRv5_mobile_rec_onnx @ `3fafbc3` | 7.8 MB | `b5f833df…` | Android 8.0, 1.5 GB RAM |
| `ocr-rec-devanagari-ppocrv3` | reads Hindi and other Devanagari lines (PP-OCRv5 mobile, CTC) | `inference.onnx` | Apache-2.0 | huggingface.co/PaddlePaddle/devanagari_PP-OCRv5_mobile_rec_onnx @ `251aec1` | 7.9 MB | `cb789212…` | Android 8.0, 1.5 GB RAM |
| `ocr-dict-latin` | character list for the Latin recognizer | `ppocrv5_en_dict.txt` | Apache-2.0 | PaddleOCR `ppocr/utils/dict/` @ tag v3.3.0 (`c2b0390`) | 1,416 B | `e025a66d…` | – |
| `ocr-dict-devanagari` | character list for the Devanagari recognizer | `ppocrv5_devanagari_dict.txt` | Apache-2.0 | PaddleOCR `ppocr/utils/dict/` @ tag v3.3.0 (`c2b0390`) | 1,943 B | `09c7440b…` | – |

The ids are slot names, kept from the first table (D380): the recognizer slots now hold PP-OCRv5 candidates, because RapidOCR has no
English PP-OCRv4 recognizer and its Devanagari one is PP-OCRv3, while PaddlePaddle publishes its own ONNX exports of both PP-OCRv5
recognizers. Both are named `inference.onnx` by their publisher; the Models screen tells them apart by the publisher page it shows.
Each export publishes its character list as `character_dict` in its `inference.yml`; the two dictionary files above hold exactly
the same lists (compared by hand), and the real-model test logs whether the ONNX file also carries it in its metadata. `maxBytes`
(20 MB for the detector, 30 MB per recognizer, 256 KiB per dictionary) is a ceiling, not the size. The sizes and hashes in the
table are the ones the Models workflow computed from the real files and checked against the publisher (run 50440613852, D386);
the full SHA-256 of each is in `models.json`.

A recognizer needs a character list: the imported dictionary, or, when none is imported, the list in the ONNX file's
`character` metadata (which RapidOCR conversions carry). The real files need the imported dictionary: the
PP-OCRv5 exports carry no list in their metadata, and their class counts (438 for Latin, 570 for Devanagari) fit the two
dictionaries exactly (first run of the Models workflow, D386). The list must
fit the model exactly: blank, one class per line, then the space (PaddleOCR's `use_space_char`), so a model with C output
classes needs a list of C - 2 lines. A pair that does not fit is refused (D78): nothing is read with it, the Reading files page says
"the model and dictionary do not match", and no shifted text is ever stored.

After an import, and at start for files not seen yet, Engram opens each OCR model once with ONNX Runtime and records whether it
opens, the list inside it and the class count the model states (in the preferences file `model_probes`, keyed by the stored
file name). The record of a file is dropped when it is removed or imported again, so a re-import is always checked afresh, and a
failure for want of memory (including the runtime's own native allocation errors) is never recorded: the next run tries again. "Text in pictures: ready", the "Read text now" button and the charging job all
require a detector that opens and at least one recognizer with a list that fits. A model that states no class count is checked
at its first run instead; a mismatch found then is recorded the same way.

Which recognizers run: the phone's language picks the script (Hindi, Marathi, Nepali and the other Devanagari languages read
Devanagari first, then Latin; every other language reads Latin), and the "Also read Hindi" switch adds Devanagari. Each line is
read by every chosen recognizer and the more confident reading is kept, so Hinglish screenshots get both.

Pictures are decoded with bounded memory (D77): an ordinary picture with its long side at most 2000 pixels (what the detector
uses at most), turned upright from its EXIF orientation (ImageDecoder from Android 9, androidx.exifinterface on Android 8); a
picture more than 2.5 times taller than wide once upright (a long screenshot) is never decoded whole but read in square bands,
each decoded on its own with `BitmapRegionDecoder` from the stored pixels (rows or columns, by its EXIF orientation) and then
turned upright, overlapping by a tenth so a line on a cut is read once, from the band that holds it.
Model inputs go through one reused direct buffer.

The RAM figure is total memory as `ActivityManager.MemoryInfo.totalMem` reports it; 1.5 GB is an estimate (a 2000-pixel picture,
its detector input and output, and one recognizer: very roughly 100 MB of Java heap and native memory together) and has not been
measured on a phone. A phone below it shows the models as
"too big for this phone", OCR is not offered, and everything else keeps working: typed notes, share, full-text and
lexical-vector search, rule-based extraction and the cards.

## Speech (voice notes)

### Pin table

One entry per file; the id is `<model id>-<role>` and the entry names its model (`"model"` in `models.json`), which is how the speech
code finds it (`SpeechModels.fileId`). A unit test checks that every model the speech code knows has its files in the table, with the
same RAM floor, the MIT licence and a download link into that model's own onnx-community repository.

| Id | File (publisher's name) | Where in the repository | Format | Licence | maxBytes (a ceiling) | SHA-256 | Needs |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `speech-whisper-base-encoder` | `encoder_model_quantized.onnx` | `onnx/` | onnx | MIT | 23.2 MB | `58629933…` | 2,700 MB RAM |
| `speech-whisper-base-decoder` | `decoder_model_merged_quantized.onnx` | `onnx/` | onnx | MIT | 53.7 MB | `fa3ef990…` | 2,700 MB RAM |
| `speech-whisper-base-tokenizer` | `tokenizer.json` | top | text | MIT | 2.5 MB | `27fc476b…` | 2,700 MB RAM |
| `speech-whisper-base-generation-config` | `generation_config.json` (optional) | top | text | MIT | 3,832 B | `61070cf8…` | 2,700 MB RAM |
| `speech-whisper-tiny-encoder` | `encoder_model_quantized.onnx` | `onnx/` | onnx | MIT | 10.1 MB | `2af4a414…` | 1,700 MB RAM |
| `speech-whisper-tiny-decoder` | `decoder_model_merged_quantized.onnx` | `onnx/` | onnx | MIT | 30.7 MB | `25e807a9…` | 1,700 MB RAM |
| `speech-whisper-tiny-tokenizer` | `tokenizer.json` | top | text | MIT | 2.5 MB | `27fc476b…` | 1,700 MB RAM |
| `speech-whisper-tiny-generation-config` | `generation_config.json` (optional) | top | text | MIT | 3,772 B | `f5c67e5a…` | 1,700 MB RAM |

The repositories are huggingface.co/onnx-community/whisper-base (revision `27a07b4`) and huggingface.co/onnx-community/whisper-tiny
(revision `ff41770`); `models.json` names each file at its full revision. The sizes and hashes are the ones the first run of the
Models workflow measured and checked against the publisher (D386); `maxBytes` stays as the download ceiling. A split export (`decoder_model` plus `decoder_with_past_model`) is
supported by the code (role `decoder-with-past`) but has no entry, so it cannot be imported in this version.

### How speech uses the import

- `ModelFiles.file(id)` gives the speech code the import's checked file of an id: its content-addressed copy
  `<id>-<16 hex>.<format>` in `noBackupFilesDir/models` (the only names the inventory hands out, checked against the record, so no
  name from a file can lead outside the folder). There is no second copy and no `<model id>/` directory; removing, re-importing and
  "delete the memory" work on these files as on the OCR ones, and a speech file and an OCR file never share an entry (tested).
- A model is **ready** when its encoder, decoder and tokenizer are installed and sound; the generation settings are used when
  imported and sound, and a problem with them does not stop the model (their row says so). Otherwise it is **not installed** (none
  of the three), **partly installed** (the screen lists the missing files), **damaged** (a file is gone, has changed, or could not
  be opened) or a **mismatch** (a file differs from the pin of this build, or the files do not belong together, see below). Base
  is used when it is ready and the phone has its memory; otherwise tiny; otherwise there is no transcription: "Transcribe now" is
  hidden, the charging job is not armed, recording keeps working.
- **Hash again before use (D82).** Just before the model is opened, the SHA-256 of each file is computed again from its bytes, once
  per file per process (and again if the file's time changes); a file whose bytes no longer match is not opened and shows as damaged
  until it is imported again. The same applies to the OCR models.
- **Do the files belong together (D83).** The first time a model's files are opened together (right after the last one is imported,
  at start for files never opened, and at every run), the shapes the ONNX sessions declare are compared with the model: 80 mel
  bins; an encoder as wide as the model (384 for tiny, 512 for base); exactly this model's layers, heads and head size in the
  decoder's cache; a decoder that writes exactly as many tokens as the tokenizer has (51,865 for the multilingual models); a tokenizer
  with `<|en|>` and `<|hi|>`. English-only (`.en`) models are refused: their tokenizers list every language token too, one id lower,
  so they are told by a decoder writing 51,864 tokens or a `<|startoftranscript|>` that is not 50,258. This catches base's encoder
  imported as tiny's, a decoder of another size, an English-only model or tokenizer, a file of another kind in a slot. Dimensions an
  export leaves open are not held against it. A `tokenizer.json` without the 1,501 timestamp tokens is refused too (its size differs);
  whether the onnx-community files carry them is not verified. The result is kept per set of stored files (preferences file `model_probes`), so a new import
  of any of them is checked again; a failure for want of memory is never recorded.
- `whisper.json` is gone (D80): every file the speech code reads is a file of the pin table, so there is nothing unpinned left to
  read. Another export needs its own entries in the table, which means a new build anyway.
- Input and output names are those of Hugging Face Optimum exports: encoder `input_features` → `last_hidden_state`; merged decoder
  `input_ids`, `encoder_hidden_states`, `past_key_values.{layer}.{decoder|encoder}.{key|value}`, `use_cache_branch` → `logits`,
  `present.{layer}.{decoder|encoder}.{key|value}`. Only the 80-mel models (tiny, base, small, medium) fit; large-v3 uses 128 mel bins
  and is not supported. Float16 exports are not supported (the code feeds float32).
- When `generation_config.json` is imported its `suppress_tokens` and `begin_suppress_tokens` are used; without it the same non-speech
  list is built from the vocabulary (D57).
- Language detection chooses between English and Hindi only, from a throwaway decoder step on `<|startoftranscript|>`. Then a fresh
  decoder run (no cache) gets the four-token prompt `<|startoftranscript|> <|lang|> <|transcribe|> <|notimestamps|>` and one token per
  step after that. Tokens are decoded greedily (temperature 0), without timestamps, up to 440 per 30-second window (a window that
  needs more is decoded again in halves, then quarters); windows do not overlap.
- Each note is tried at most three times (counted before the model runs); see D56.
- Runtime: ONNX Runtime 1.28.0 for Android (MIT), which needs Android 7.0; Engram's floor stays Android 8.0.

### One model at a time (D81)

The transcription job (4203) and the OCR job (4204) both wait for the charger, so Android may start them together. Every run that
loads a model (the two jobs, "Transcribe now", "Read text now", and the check of newly imported files) takes one lock
(`ModelWorkLock`, tested on the JVM), so Whisper and the OCR models are never loaded at the same time in the process; on a 2 GB
phone both together could get Engram killed for memory. Work of the same kind shares the lock (its own runner already does one
thing at a time). A job that finds the other kind running waits, without polling: it is woken when the other run ends, when
Android stops it (it then asks to be run again; nothing was read or counted) or when the memory locks. A button the person taps goes
before a waiting job, and a running job of the other kind stops at its next step (between decoding steps or text boxes), leaves its
work queued with no try counted, and asks JobScheduler to run it again later if work is left. While a run the person started is
going, the button of the other kind waits for it (on the IO pool; leaving the screen or locking ends the wait at once). The check of
newly imported files takes a hold that is never shared, not even with its own kind, so it never loads a model next to one a run has
loaded.

### Language models: none in Engram (Atom's AI)

Engram ships and imports no language model. "Use Atom's AI" (Settings > AI and reading; decisions D110 to D117 and D370 to D373,
spec/cosmos-link-v1-ai.md) asks Atom, a separate app, which runs its own models: their choice, files, licences and pin table are
Atom's, and nothing in this file covers them. Engram only shows the model name Atom reports, on that page and with each answer, and
asks for Atom's on-device model only (`on_device_only`, D370): an answer Atom marks as from the cloud is not shown. Whether a model
really ran on the phone is Atom's word, which Engram cannot check. Atom does not offer the AI role yet, so no answer from a real
model has been seen, in English, Hindi or Hinglish.

Reading text in pictures and voice notes is still Engram's own (the files on this page, imported on the Reading files page) until
it is built in. Atom cannot read pictures or voice for other apps, and the AI provider role has no message for it.

### Goals and the sentence model (D171)

The ranking of "For you" matches the person's goals by their words (keywords and stems, in English, Hinglish and Hindi). It can also
use the on-device sentence model of D9, when one is loaded, to find an item that means a goal without using its words (cosine 0.6 or
more). No sentence model ships or is imported today: the built-in hashing embedder matches spellings, not meanings, so it is not used
for goals, and only the words count. Matching by meaning is therefore not verified on any real model.

## What is not verified for speech

No phone here, and the build environment cannot download the files (Hugging Face's file storage is not reachable from it; its API
is). So: the sizes and SHA-256 of the onnx-community exports are measured by the Models workflow, not here; Hugging Face's API shows
that the two ONNX files of each model are stored with Git LFS (their pages show a SHA-256) and that `tokenizer.json` and
`generation_config.json` are not (their pages show no SHA-256, so the person has to compute the hash elsewhere to compare until they
are pinned); that the exports
have exactly these input and output names and shapes, and which dimensions they declare (the fit check only uses what they declare;
an export that declares nothing is only checked by name); that ONNX Runtime accepts the empty key/value tensors fed at the first step,
and a four-token first step on the uncached branch; that the `suppress_tokens` of the published `generation_config.json` are what the
code expects, and that the fallback list matches Whisper's own; whether 440 tokens with halving is enough for the fastest Hindi;
speed and memory on a phone (whisper-base int8 is expected to need a few hundred MB while it runs, and may take longer than the audio
lasts on a mid-range phone), and so the RAM floors; accuracy on Hindi and Hinglish (tiny is known to be weak on Hindi); how long
hashing a file again takes on a slow phone (a second or two per 100 MB is expected). The licence labels, read from Hugging Face's
API: onnx-community/whisper-base is labelled Apache-2.0, onnx-community/whisper-tiny has no label, and openai/whisper-tiny and
openai/whisper-base are labelled Apache-2.0; OpenAI released the Whisper code and weights under MIT. The table keeps MIT (the
weights' own release); both are OSI licences.

## Pinning and verifying (the Models workflow)

**What is pinned:** every entry of `models.json` (D386), with a `downloadUrl` that names a commit of
its publisher's repository (a branch or tag name is refused by `ModelCatalog.problems()`, so the file behind a link cannot move).
An entry without `sha256` is not pinned: the import treats it as unpinned (the typed-hash confirmation), and a test shows that every
entry, once given a pin, refuses any other bytes and leaves nothing behind
(`ModelInventoryTest.everyBuiltInFileOncePinnedAcceptsOnlyItsOwnBytes`).

`.github/workflows/models.yml` runs on GitHub's runners, by hand only (D381). It:

1. downloads every file from its `downloadUrl` (`tools/models/fetch.py`), stopping at `maxBytes`;
2. records its size, SHA-256 and git blob id, and checks them against what the publisher's API states (Hugging Face's tree API: the
   LFS SHA-256 or the git blob id; GitHub's contents API: the git blob id); a difference, or an API that cannot be read, fails the run;
3. checks each file against the pin already in `models.json`, if any: a pinned file that changed upstream fails the run and is never
   re-pinned by it (D382);
4. builds the debug app and its tests, pushes the files to an x86_64 API 34 emulator with 4 GB of RAM and runs the real-model tests
   (`OcrInstrumentedTest`, and the `RealModels` cases of `VoiceInstrumentedTest`), which import the files through Engram's own
   import and run them on the fixtures (D383, D384);
5. uploads one artifact, `model-pins-<run id>`: `results.json` (per file: size, SHA-256, the publisher's figures, what each check
   found), `models.pinned.json` (this `models.json` with `sizeBytes` and `sha256` filled in for every file that passed),
   `instrument.txt` and `instrument.summary.json` (how each test ended), `real-models.log` (what the tests read and transcribed,
   time and memory) and `logcat.txt`.

It commits, pushes and opens nothing; its token can only read. To pin, the owner reviews the artifact, copies the `sizeBytes` and
`sha256` of the files that passed (and fills in the sizes and memory below) in a normal pull request, and runs the workflow again
on that branch: with the pins in place it must report `"pin": "match"` for every file, and the tests then import them as pinned.

**How to run it.** Actions > Models > Run workflow, choosing the branch; or
`gh api repos/namanwtf/engram/actions/workflows/models.yml/dispatches -f ref=<branch>`. GitHub offers a manual run only for a
workflow file that is on the default branch: until `models.yml` is merged to `main`, neither the button nor the API call can start
it (the API answers that the workflow is not found). Once it is on `main`, a run on another branch uses that branch's copy of the
workflow and of `models.json`.

**Sizes and RAM, from the first run** (run 50440613852, 19 Dec 2026). The sizes in the pin tables above come from the run's
fetch step. The memory figures
come from `real-models.log` (`VmHWM`, the peak resident memory of the test process, and the native heap, logged after loading and
after each reading). They are an x86_64 emulator's, not a phone's: they inform the 1.5 GB, 1,700 MB and 2,700 MB floors but do not
replace a measurement on the owner's phone (arm64).
Download sizes are in millions of bytes; memory figures are the kernel's kB divided by 1,024 (MiB).

| | OCR (detector + both recognizers) | Whisper tiny | Whisper base |
| --- | --- | --- | --- |
| Download size | 20.5 MB (detector 4.7, Latin 7.8, Devanagari 7.9, two lists) | 43.3 MB | 79.4 MB |
| Memory on the emulator | peak 918 MB with both recognizers (VmHWM); about 650 MB resident with one | about 415 MB resident once loaded | about 420 MB resident once loaded |
| Time per fixture on the emulator | 0.7–0.8 s with one recognizer, 0.9–1.7 s with both | 1.8 s and 3.5 s | 7.5 s (first, cold) and 2.6 s |

All three screenshots were read in full: 15 of 15 words (English), 15 of 15 (Hinglish) and 12 of 12 (Devanagari), with both
recognizers and with each alone. The voice fixtures are tones, so both Whisper models returned empty text, as expected; the run
shows they open, fit (D83) and transcribe to the end. The Whisper peaks cannot be told apart in this run, because the process
peak was set earlier by the OCR tests; the resident figures are after loading.

**Fixtures** (D384), in `app/src/androidTest/assets/fixtures/`, made by `tools/fixtures/make_fixtures.py` and dedicated to the
public domain (CC0-1.0): three screenshots drawn from text, `ocr-english.png` (a made-up train booking), `ocr-hinglish.png` (a chat
in Hinglish, Latin script) and `ocr-devanagari.png` (the same chat in Hindi), drawn with Noto Sans and Noto Sans Devanagari (SIL
Open Font License 1.1, fetched at a fixed commit and checked by hash; the fonts are not in the repository); and two WAVs of
synthetic sound, 16 kHz mono, `voice-tone.wav` and `voice-chirp.wav`. `fixtures.json` lists the lines of each picture and the words
a reading must find (80 % of them). There is no recorded speech: the voice tests show that the real files open, fit together
(D83) and transcribe to the end through the app's own path, and log the text, time and memory; they do not measure how well
Whisper hears English, Hindi or Hinglish.

## Import

1. **Pick.** `ACTION_OPEN_DOCUMENT`, any type. The file is read once, as a stream.
2. **Stage.** The stream is copied into a `.staging-*.part` file in `noBackupFilesDir/models` while its SHA-256 is computed
   (64 KiB buffer; memory stays bounded whatever the size). The copy stops at the pinned size, or at the entry's `maxBytes`
   (never above 1 GiB). An ONNX entry must start like a protobuf model; a text entry must be UTF-8.
3. **Check.** A pinned entry is accepted only if the size and the hash match exactly; anything else is rejected and the staged
   copy deleted. An **unpinned** entry shows the computed SHA-256 and the publisher's page; the user compares the hash with the
   one the publisher shows and types its first 8 characters to accept. That decision (trust "confirmed", the hash, the time) is
   recorded in `installed.json` and in the audit log.
4. **Switch on.** The staged file is hashed again, then moved with an atomic rename to `<id>-<first 16 hex of sha>.<format>`
   (content-addressed, so a half-written file can never take the name of a good one); `installed.json` is rewritten through a
   temporary file and a rename. The previous file of that id is deleted after the switch.
5. **At start.** Files in the folder that `installed.json` does not name (left by a crash) and staging files are deleted.
   Only plain files: a directory in the folder (the `<model id>/` speech folders that builds before D79 looked in, which nothing
   ever wrote) is never touched by this clean-up (tested). An installed file whose size no longer matches is shown as damaged and
   not used; one whose hash differs from the pin of a later app version is shown as "pin changed" and not used until imported
   again.
6. **Before use.** The hash is computed again just before a model is opened, once per file per process (D82).

Model files are **not encrypted**: they are public. They live in `noBackupFilesDir/models`, which is excluded from backup, and
"delete the memory" deletes the folder, OCR and speech files alike (tested on the JVM and on the emulator). Reading files shows each model's licence, memory need, installed size, SHA-256 and
how it was trusted, with a Remove button.

## When OCR runs

Never at capture. Capturing an item with a picture (a screenshot, a shared picture or photo) queues an `ocr` job in the
database. The jobs run (a) when the user taps "Read text now" on the item, or (b) in a JobScheduler job (id 4204) that requires
charging. The job is armed when the memory is unlocked (and after each filing of captures) if OCR is ready and jobs are waiting,
and after a model is imported if jobs are waiting (an import arms only the job of a kind that has work queued). Both ways take the
model lock first (see "One model at a time"). Results go through `MemoryStore.setImageText`, which updates the full-text index, the vectors,
the extracted facts, the sensitivity and the cards, and are stored in the encrypted database.

How a run ends (`OcrBatch`, tested on the JVM):

- Each queued item is read at most once per run, and an item read with "Read text now" while the run goes is skipped; the
  models are loaded once per run.
- The memory locks, or charging stops: the run stops between text boxes. On a lock the job ends with
  `jobFinished(params, false)` and is not rescheduled by itself; the next unlock arms it again. When Android stops it
  (`onStopJob`, charging ended), it asks to be run again.
- The models cannot be loaded (a file ONNX Runtime refuses, or not enough memory to open them): the run ends and every job stays
  queued; nothing is marked failed. A refused file (not a memory failure) is recorded, so OCR is not offered with it until it is
  imported again.
- A network fails while it runs (the runtime raises an error, or its output has the wrong shape, as when a recognizer file was
  imported in the detector's place): the run ends, the jobs stay queued with no try counted, that file is recorded as broken and
  the engine is closed. The Reading files page then asks for the file again.
- A recognizer and its list do not fit: the run ends, nothing is stored, the jobs stay queued.
- A picture runs out of memory (Java or native): the job counts a try and stays queued; after 3 tries it is marked failed.
- A picture whose stored file is missing or damaged (it fails decryption) counts a try the same way and is failed after 3, so it
  can neither stop the items behind it nor loop.
- A picture Android cannot decode is read as holding no text: an empty reading is recorded and its job is done.
- "Read text now" counts no tries; whatever goes wrong is said in a message.
- When the set of installed model files changes (an import, a replacement, a removal), failed OCR jobs are put back in the
  queue with their tries reset, once per set of files.

## API for other features

The infrastructure is generic: a feature knows model **ids**, and gets a file back.

- `core`: `ModelSpec` (one line of `models.json`), `ModelCatalog.builtIn()`, `ModelCatalog[id]`, `forFeature(feature)`,
  `problems()` (checked by a unit test: unique ids, OSI licence from `OsiLicences.ALLOWED`, well-formed hash, sizes under
  `maxBytes` and the 1 GiB cap), `ModelInventory` (stage, activate, remove, `fileFor(id)`, `status(id)`), `DeviceFit`.
- `app`: `EngramApp.models` is a `ModelPacks` with
  - `spec(id): ModelSpec?`
  - `fileFor(id): File?` – the installed, checked file, or null; open it read-only and do not move it;
  - `verifiedFile(id): File?` – the same after its hash was computed again (once per process): call it just before opening;
  - `work: ModelWorkLock` – take it around anything that loads a model;
  - `usable(id): Boolean` – the entry exists and this phone has the RAM and the Android version it needs;
  - `device(): DeviceFit`.

To add a single-file model, add an entry to `models.json` with its `feature`, a `role`, the format (`"onnx"`, `"text"`, or a
new one added to `ModelCatalog.FORMATS` and to the content check in `ModelInventory.stage`), the licence, `maxBytes`,
`minRamMb`, a `downloadUrl` at a fixed revision and `sha256` (or `null` until the Models workflow has measured it); it then appears
in Reading files with an Import button, and the feature calls
`fileFor(id)`.

A model made of several files (as speech is) gives each file its own entry with `"model"` set and the id `<model>-<role>`, and
asks for them by those ids.

Model import is never a setup step (D417; the Models step of D120's "Set up Engram" is gone): the first run asks only for photo
access, and the files are imported on the Reading files page, opened from "AI and reading" or from Home's line when screenshots
wait to be read and no reading files are there.

## Plan: a model-pack app (not built)

Importing four or five files by hand is tedious. The plan, not built in this version, is a second APK, "Engram models",
that contains the pinned files as assets and is **signed with the same owner key as Engram**:

- It declares a content provider guarded by a `signature`-level permission that Engram also declares, so only an app with the
  same signer can read it. It has no INTERNET permission and no code other than the provider.
- Engram checks, before reading, that the provider's package is signed with exactly Engram's own certificate
  (`PackageManager.hasSigningCertificate` with its own SHA-256 certificate digest), then copies each file through the same
  stage, check and switch path as a manual import. The pin table still decides: a pack whose files do not match the pins is
  refused, and a pack can only carry pinned files.
- Keeping the models in their own APK keeps Engram small for people who do not need them, and lets the models be updated
  without a new Engram release.

## What is not verified

For speech, see "What is not verified for speech" above. For OCR: no real model has been run yet: the files cannot be downloaded in
the build environment, and the Models workflow, which runs them on an x86_64 emulator, has not run yet (it can only be started once
it is on `main`). Until it has, the pre- and post-processing is tested on synthetic tensors only, and whether each recognizer needs
its imported dictionary or carries its list is not known. Not verified even after it runs, and needing a real phone with the real
files: that ONNX Runtime 1.28.0 loads these files on arm64 and armv7; the input and output shapes the engine expects (one input; detector output `[1,1,H,W]`
probabilities; recognizer output `[1,T,C]`); the character list order; recognition quality for English, Hindi and Hinglish
screenshots; time per picture; peak memory; the 1.5 GB threshold; that the charging job runs on phones with aggressive
battery managers.
