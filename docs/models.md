# Models

Engram has no network, so models are **imported**: the user downloads a file in a browser, then picks it in Engram
(Privacy, Models, Import) with the system file picker. Engram asks for no storage permission: the picker hands it one
document. The pin table is `core/src/main/resources/io/github/namanwtf/engram/core/models/models.json`, compiled into the app.

**Status.** The import (pin table, hash check, Privacy, Models) exists and holds the OCR files. The speech models are **not in
it yet**: speech looks for its files in `noBackupFilesDir/models/<model id>/` through `ModelFiles.path` (D54), and nothing in
Engram writes those directories, so on a phone voice notes are kept as audio without text until speech joins the import (see
"Joining speech to the import" below). No model file of either kind is pinned yet.

| Purpose | Model | Licence | Source | In the import |
| --- | --- | --- | --- | --- |
| OCR | PP-OCR detection + Latin and Devanagari recognition (ONNX), with their character lists | Apache-2.0 | PaddleOCR / RapidOCR conversions | yes, unpinned (table below) |
| Speech to text | Whisper base, multilingual, ONNX (int8) | MIT (weights, OpenAI); export: see below | huggingface.co/onnx-community/whisper-base | no |
| Speech to text (small phones) | Whisper tiny, multilingual, ONNX (int8) | MIT (weights, OpenAI); export: see below | huggingface.co/onnx-community/whisper-tiny | no |
| Embeddings (optional) | multilingual-e5-small (int8 ONNX) | MIT | huggingface.co/intfloat | not in this version (D75) |

Minimum for the on-device models: Android 8.0; about 1.5 GB of RAM for OCR, 2 GB for whisper-tiny, 3 GB for whisper-base (all
estimates, none measured on a phone). Below that, or with no model imported, Engram degrades: typed notes, share, voice notes
(kept as audio, without text), pictures (kept, without their text), full-text and lexical-vector search, rule-based extraction
and the cards all keep working. A model whose licence is not OSI-approved is never added. A language model through llama.cpp is
not shipped in this version.

## OCR

### Pin table

| Id | Purpose | File | Licence | Source | Size | SHA-256 | Needs |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `ocr-det-ppocrv4` | finds lines of text (PP-OCRv4 mobile detection, DB) | `ch_PP-OCRv4_det_infer.onnx` | Apache-2.0 | huggingface.co/SWHL/RapidOCR | a few MB, not measured | **not pinned** | Android 8.0, 1.5 GB RAM |
| `ocr-rec-latin-ppocrv4` | reads English and Latin-script lines (CTC) | `en_PP-OCRv4_rec_infer.onnx` | Apache-2.0 | huggingface.co/SWHL/RapidOCR | under 30 MB, not measured | **not pinned** | Android 8.0, 1.5 GB RAM |
| `ocr-rec-devanagari-ppocrv3` | reads Hindi and other Devanagari lines (CTC) | `devanagari_PP-OCRv3_rec_infer.onnx` | Apache-2.0 | huggingface.co/SWHL/RapidOCR | under 30 MB, not measured | **not pinned** | Android 8.0, 1.5 GB RAM |
| `ocr-dict-latin` | character list for the Latin recognizer | `en_dict.txt` | Apache-2.0 | PaddleOCR `ppocr/utils/en_dict.txt` | a few KB | **not pinned** | – |
| `ocr-dict-devanagari` | character list for the Devanagari recognizer | `devanagari_dict.txt` | Apache-2.0 | PaddleOCR `ppocr/utils/dict/devanagari_dict.txt` | a few KB | **not pinned** | – |

Nothing is pinned yet, on purpose: no hash was written that was not computed from the real file, and the files could not be
fetched from the build environment. `maxBytes` in the table (20 MB for the detector, 30 MB per recognizer, 256 KiB per
dictionary) is a ceiling, not the size. The exact folder of each file inside the RapidOCR repository is not verified. To pin a
file the owner downloads it, checks that OCR works with it on a phone, publishes it as a release asset of this repository and
fills `sizeBytes` and `sha256` in `models.json`.

A recognizer needs a character list: the imported dictionary, or, when none is imported, the list in the ONNX file's
`character` metadata (which RapidOCR conversions carry). Which of the two the real files need is not verified. The list must
fit the model exactly: blank, one class per line, then the space (PaddleOCR's `use_space_char`), so a model with C output
classes needs a list of C - 2 lines. A pair that does not fit is refused (D78): nothing is read with it, the Models screen says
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

Not in the import yet (see Status above). The speech code opens its files from `noBackupFilesDir/models/<model id>/` under
these names (when speech joins the import it may store them under other names; these are the names the speech code opens):

| Model id | Files (all required) | RAM floor (Android's total, about) | Layers / heads |
| --- | --- | --- | --- |
| `speech-whisper-base` | `encoder_model_quantized.onnx`, `decoder_model_merged_quantized.onnx`, `tokenizer.json` | 2,700 MB (a "3 GB" phone) | 6 / 8 |
| `speech-whisper-tiny` | `encoder_model_quantized.onnx`, `decoder_model_merged_quantized.onnx`, `tokenizer.json` | 1,700 MB (a "2 GB" phone) | 4 / 6 |

- Base is used when it is imported and the phone has enough memory; otherwise tiny; otherwise there is no transcription ("Transcribe
  now" is hidden, recording keeps working).
- In the onnx-community repositories the ONNX files are under `onnx/` and `tokenizer.json` is at the top. Only the 80-mel models
  (tiny, base, small, medium) fit; large-v3 uses 128 mel bins and is not supported. Float16 exports are not supported (the code feeds
  float32).
- Input and output names are those of Hugging Face Optimum exports: encoder `input_features` → `last_hidden_state`; merged decoder
  `input_ids`, `encoder_hidden_states`, `past_key_values.{layer}.{decoder|encoder}.{key|value}`, `use_cache_branch` → `logits`,
  `present.{layer}.{decoder|encoder}.{key|value}`. A file `whisper.json` next to the model can override any field of `WhisperConfig`
  (file names, these names, a separate `decoder_with_past_model.onnx`, layer and head counts), so another export can be used without
  a new build. **`whisper.json` is not pinned** (it is not one of the model files the import checks): it is read as untrusted, its file
  names must be plain names in the model directory (`[A-Za-z0-9._-]`, no `..`) and its numbers are clamped; a file that breaks a rule
  is ignored (decisions D58).
- Optional: `generation_config.json` from the same repository (it is at the top, next to `tokenizer.json`). When present its
  `suppress_tokens` and `begin_suppress_tokens` are used; without it the same non-speech list is built from the vocabulary (D57).
  It should be pinned like the other files when speech joins the import.
- Language detection chooses between English and Hindi only, from a throwaway decoder step on `<|startoftranscript|>`. Then a fresh
  decoder run (no cache) gets the four-token prompt `<|startoftranscript|> <|lang|> <|transcribe|> <|notimestamps|>` and one token per
  step after that. Tokens are decoded greedily (temperature 0), without timestamps, up to 440 per 30-second window (a window that
  needs more is decoded again in halves, then quarters); windows do not overlap.
- Each note is tried at most three times (counted before the model runs, so a crash counts); see D56.
- Runtime: ONNX Runtime 1.28.0 for Android (MIT), which needs Android 7.0; Engram's floor stays Android 8.0.

**Not verified here** (no network to Hugging Face, no phone): that the exports have exactly these input and output names and shapes
(they are written from Optimum's export conventions, not read from the files); that ONNX Runtime accepts the empty key/value tensors
fed at the first step, and a four-token first step on the uncached branch (the shape Optimum traces, but not checked against the
files); that the `suppress_tokens` of the published `generation_config.json` are what the code expects, and that the fallback list
built from the vocabulary matches Whisper's own (it is built from exact vocabulary lookups, not from the BPE merges); whether 440
tokens with halving is enough for the fastest Hindi; speed and memory on a phone (whisper-base int8 is expected to need a few hundred MB while it runs, and may take
longer than the audio lasts on a mid-range phone); accuracy on Hindi and Hinglish (tiny is known to be weak on Hindi); the SHA-256 of
each file; the licence label of each onnx-community repository (OpenAI released the Whisper code and weights under MIT; Hugging Face
model cards of Whisper label them Apache-2.0; both are OSI licences, but the label of the exact export must be checked before it is
pinned).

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
   Only plain files: the speech directories (`<model id>/`) in the same folder are never touched by this clean-up (tested).
   An installed file whose size no longer matches is shown as damaged and not used; one whose hash differs from the pin of a
   later app version is shown as "pin changed" and not used until imported again.

Model files are **not encrypted**: they are public. They live in `noBackupFilesDir/models`, which is excluded from backup, and
"delete the memory" deletes the folder, speech directories included. Privacy, Models shows each model's licence, memory need, installed size, SHA-256 and
how it was trusted, with a Remove button.

## When OCR runs

Never at capture. Capturing an item with a picture (a screenshot, a shared picture or photo) queues an `ocr` job in the
database. The jobs run (a) when the user taps "Read text now" on the item, or (b) in a JobScheduler job (id 4204) that requires
charging. The job is armed when the memory is unlocked (and after each filing of captures) if OCR is ready and jobs are waiting,
and after a model is imported. Results go through `MemoryStore.setImageText`, which updates the full-text index, the vectors,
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
  the engine is closed. The Models screen then asks for the file again.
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
  - `usable(id): Boolean` – the entry exists and this phone has the RAM and the Android version it needs;
  - `device(): DeviceFit`.

To add a single-file model, add an entry to `models.json` with its `feature`, a `role`, the format (`"onnx"`, `"text"`, or a
new one added to `ModelCatalog.FORMATS` and to the content check in `ModelInventory.stage`), the licence, `maxBytes`,
`minRamMb` and `sha256` (or `null`); it then appears in Privacy, Models with an Import button, and the feature calls
`fileFor(id)`.

### Joining speech to the import (not done)

Speech needs three or four files per model in one directory, opened by fixed names, and finds them with
`ModelFiles.path(modelId)`. Joining it means: one `models.json` entry per file (`feature` `"speech"`, a `role` per file, the
JSON files as `"text"`), and a `ModelFiles` in `:app` that returns a directory only when every file of that model is installed
and checked, for example by linking or copying the checked files into `<model id>/` under the names above, or by letting the
speech code open `fileFor(id)` per role. Neither is built; until then there is no way on a phone to install a speech model.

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

For speech, see the end of the Speech section. For OCR: no real model has been run: the files could not be downloaded in the
build environment. The pre- and post-processing is tested
on synthetic tensors only. Not verified, and needing a real phone with the real files: that ONNX Runtime 1.28.0 loads these
files on arm64 and armv7; the input and output shapes the engine expects (one input; detector output `[1,1,H,W]`
probabilities; recognizer output `[1,T,C]`); the character list order; recognition quality for English, Hindi and Hinglish
screenshots; time per picture; peak memory; the 1.5 GB threshold; that the charging job runs on phones with aggressive
battery managers.
