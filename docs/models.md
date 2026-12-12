# Models

Engram has no network, so models are **imported**: the user picks a file with the system file picker and Engram accepts it only
if its SHA-256 equals the pin below. Pins live in `models/models.json` (machine-readable, compiled into the app). Files are
published as assets of the repository's `models-1` release so they can be downloaded in a browser.

Minimum for the on-device models: Android 8.0, 3 GB of RAM for speech and the sentence embedder (OCR runs in 1.5 GB).
Below that, or with no model imported, Engram degrades: typed notes, share, full-text and lexical-vector search, rule-based
extraction and the cards all keep working.

| Purpose | Model | Licence | Source | SHA-256 |
| --- | --- | --- | --- | --- |
| Speech to text | whisper `ggml-base-q5_1.bin` | MIT | huggingface.co/ggerganov/whisper.cpp | filled in with the speech milestone |
| OCR | PP-OCR detection + recognition (ONNX) | Apache-2.0 | PaddleOCR / RapidOCR conversions | filled in with the OCR milestone |
| Embeddings (optional) | multilingual-e5-small (int8 ONNX) | MIT | huggingface.co/intfloat | filled in with the search milestone |

A model whose licence is not OSI-approved is never added. A language model through llama.cpp is not shipped in this version.
