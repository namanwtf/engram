# Third-party licences

Only OSI-approved licences. Checked 2026-12-12 against each project's own licence file or package metadata.

| Component | Use | Licence |
| --- | --- | --- |
| SQLCipher for Android (Zetetic) | encrypted database | BSD-style (community edition) |
| SQLite | storage engine | public domain |
| AndroidX, Jetpack Compose, Material 3 | UI | Apache-2.0 |
| kotlinx.coroutines, kotlinx.serialization | async, JSON | Apache-2.0 |
| ONNX Runtime for Android 1.28.0 (`com.microsoft.onnxruntime:onnxruntime-android`) | speech to text and OCR inference; embeddings (not in this version) | MIT (POM on Maven Central; the AAR carries no licence file) |
| androidx.exifinterface 1.4.2 | orientation of photos before OCR (Android 8) | Apache-2.0 (checked in the package's POM) |
| PaddleOCR PP-OCR models: PP-OCRv4 detection, PP-OCRv4 English and PP-OCRv3 Devanagari recognition | OCR, imported by the user | Apache-2.0 (PaddleOCR repository licence) |
| RapidOCR ONNX conversions of those models | OCR, imported by the user | Apache-2.0 (RapidOCR repository licence) |
| PaddleOCR character lists `en_dict.txt`, `devanagari_dict.txt` | OCR, imported by the user | Apache-2.0 |
| Whisper tiny / base, multilingual (OpenAI), as ONNX exports (encoder, merged decoder) with their `tokenizer.json` and `generation_config.json` | speech to text (imported by the user; pin-table entries `speech-whisper-*`) | MIT (OpenAI's release of the code and weights); the label of each onnx-community repository is to be checked before it is pinned, see `docs/models.md` |
| multilingual-e5-small | optional sentence embeddings (not in this version, D75) | MIT |
| sqlite-jdbc | JVM tests only | Apache-2.0 |
| Robolectric 4.17 (`org.robolectric:robolectric`, with its native graphics runtime) | JVM screenshot tests only (`-Pscreenshots`, D105); not in the app | MIT (checked in the package's POM) |
| Roborazzi 1.81.0 (`io.github.takahirom.roborazzi:roborazzi`, `roborazzi-compose`) | JVM screenshot tests only (D105); not in the app | Apache-2.0 (checked in the package's POM) |

AI from Atom (D110) adds no library and no model: the client uses the Android SDK and the kotlinx.serialization already listed, and
the models are Atom's.

Models are not part of the repository; `docs/models.md` lists each file with its source, licence and SHA-256.

ONNX Runtime 1.29.0 and later are not used: their Android package adds the `INTERNET` permission and an HTTP telemetry client
(decisions D50, D71). whisper.cpp, planned earlier for speech, is not used (D8 is superseded by D50).

The licences of the OCR models and of the RapidOCR conversions, and the labels of the onnx-community Whisper exports, could not be
re-read from the build environment (no network to those hosts); they are recorded from the projects' published licences (for
Whisper: MIT, OpenAI's release, as recorded above since D50) and must be checked again when the files are pinned. A
model whose licence is not in `OsiLicences.ALLOWED` is rejected by a unit test on the pin table.
