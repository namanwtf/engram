# Models

Engram has no network, so models are **imported**: the user picks a file with the system file picker and Engram accepts it only
if its SHA-256 equals the pin below. Pins will live in `models/models.json` (compiled into the app) and the files will be published as release assets of this repository so they can be downloaded in a browser. **Status: planned; no model import exists yet** (it is
being built on its own branch; speech finds its files through `ModelFiles.path(modelId)`, see decisions D54).

Minimum for the on-device models: Android 8.0, 3 GB of RAM for speech (whisper-base) and the sentence embedder, 2 GB for whisper-tiny
(OCR runs in 1.5 GB). Below that, or with no model imported, Engram degrades: typed notes, share, voice notes (kept as audio, without
text), full-text and lexical-vector search, rule-based extraction and the cards all keep working.

| Purpose | Model | Licence | Source | SHA-256 |
| --- | --- | --- | --- | --- |
| Speech to text | Whisper base, multilingual, ONNX (int8) | MIT (weights, OpenAI); export: see below | huggingface.co/onnx-community/whisper-base | planned |
| Speech to text (small phones) | Whisper tiny, multilingual, ONNX (int8) | MIT (weights, OpenAI); export: see below | huggingface.co/onnx-community/whisper-tiny | planned |
| OCR | PP-OCR detection + recognition (ONNX) | Apache-2.0 | PaddleOCR / RapidOCR conversions | planned |
| Embeddings (optional) | multilingual-e5-small (int8 ONNX) | MIT | huggingface.co/intfloat | planned |

A model whose licence is not OSI-approved is never added. A language model through llama.cpp is not shipped in this version.

## Speech (voice notes)

Imported files go to `noBackupFilesDir/models/<model id>/` under these names (the import may rename what it receives; these are the
names the speech code opens):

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
  It should be pinned like the other files when the import exists.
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
