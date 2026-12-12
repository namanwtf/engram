# Third-party licences

Only OSI-approved licences. Checked 2026-12-12 against each project's own licence file or package metadata.

| Component | Use | Licence |
| --- | --- | --- |
| SQLCipher for Android (Zetetic) | encrypted database | BSD-style (community edition) |
| SQLite | storage engine | public domain |
| AndroidX, Jetpack Compose, Material 3 | UI | Apache-2.0 |
| kotlinx.coroutines, kotlinx.serialization | async, JSON | Apache-2.0 |
| ONNX Runtime for Android 1.28.0 (`com.microsoft.onnxruntime:onnxruntime-android`) | speech to text; OCR and embeddings (planned) | MIT (POM on Maven Central) |
| PaddleOCR PP-OCR models (ONNX conversions) | OCR (planned) | Apache-2.0 |
| Whisper tiny / base, multilingual (OpenAI), as ONNX exports | speech to text (imported by the user) | MIT (OpenAI's release); the label of each ONNX export is to be checked before it is pinned, see `docs/models.md` |
| multilingual-e5-small | optional sentence embeddings (planned) | MIT |
| sqlite-jdbc | JVM tests only | Apache-2.0 |

Models are not part of the repository; `docs/models.md` lists each file with its source, licence and SHA-256.

ONNX Runtime 1.30.0 and later are not used: their Android package adds the `INTERNET` permission and an HTTP telemetry client
(decisions D25). whisper.cpp, planned earlier for speech, is not used (D8 is superseded by D25).
