# Third-party licences

Only OSI-approved licences. Checked 2026-12-12 against each project's own licence file or package metadata (miuix and what it brings,
2026-12-15).

"Ships" says where each part ends up: `app` is inside the app and listed on Settings, About, with the licence named at the start
of its Licence cell; `imported` is brought in by the person; `test` is only in tests or the test APK; `later` is not in this version.
`AboutNoticesTest` reads this table, so About and this list cannot drift apart (D423).

| Component | Use | Licence | Ships |
| --- | --- | --- | --- |
| SQLCipher for Android (Zetetic) | encrypted database | BSD-style (community edition) | app |
| SQLite | storage engine | public domain | app |
| AndroidX, Jetpack Compose, Material 3 | UI | Apache-2.0 | app |
| kotlinx.coroutines, kotlinx.serialization | async, JSON | Apache-2.0 | app |
| ONNX Runtime for Android 1.28.0 (`com.microsoft.onnxruntime:onnxruntime-android`) | speech to text and OCR inference; embeddings (not in this version) | MIT (POM on Maven Central; the AAR carries no licence file) | app |
| androidx.exifinterface 1.4.2 | orientation of photos before OCR (Android 8) | Apache-2.0 (checked in the package's POM) | app |
| PaddleOCR PP-OCR models: PP-OCRv4 detection (RapidOCR's ONNX conversion), PP-OCRv5 English and Devanagari recognition (PaddlePaddle's own ONNX exports) | OCR, imported by the user | Apache-2.0 (labels of huggingface.co/SWHL/RapidOCR and of the two PaddlePaddle repositories, read from Hugging Face's API, 2026-12-19) | imported |
| PaddleOCR character lists `ppocrv5_en_dict.txt`, `ppocrv5_devanagari_dict.txt` (tag v3.3.0) | OCR, imported by the user | Apache-2.0 (PaddleOCR repository licence) | imported |
| Whisper tiny / base, multilingual (OpenAI), as ONNX exports (encoder, merged decoder) with their `tokenizer.json` and `generation_config.json` | speech to text (imported by the user; pin-table entries `speech-whisper-*`) | MIT (OpenAI's release of the code and weights); onnx-community/whisper-base is labelled Apache-2.0, onnx-community/whisper-tiny has no label (openai/whisper-tiny: Apache-2.0); see `docs/models.md` | imported |
| Noto Sans, Noto Sans Devanagari | drawing the test screenshots (`tools/fixtures/make_fixtures.py`); fetched when the fixtures are made, not in the repository or the app | OFL-1.1 (the Noto project's licence file) | test |
| Test fixtures (`app/src/androidTest/assets/fixtures/`) | real-model tests only (D384); in the test APK, not the app | CC0-1.0, made by this project | test |
| multilingual-e5-small | optional sentence embeddings (not in this version, D75) | MIT | later |
| miuix 0.9.4 (`top.yukonga.miuix.kmp:miuix-ui`, with its own `miuix-core`, `miuix-squircle` and `miuix-shader`) | the HyperOS look: theme, cards, buttons, text, squircle corners (D200) | Apache-2.0 (checked in each package's POM, 2026-12-15) | app |
| miuix-preference 0.9.4 (`top.yukonga.miuix.kmp:miuix-preference`, same project and release as miuix-ui) | the HyperOS settings rows: the dropdown row of Settings (D220) | Apache-2.0 (checked in the package's POM, 2026-12-15) | app |
| material-color-utilities 5.0.1 (`com.materialkolor:material-color-utilities`, pulled in by miuix for its optional wallpaper colours, which Engram does not use) | not used by Engram's code; in the APK unless the shrinker drops it | MIT (checked in the package's POM); a Kotlin port of Google's material-color-utilities, which is Apache-2.0 | app |
| Poko annotations 0.23.1 (`dev.drewhamilton.poko:poko-annotations`, pulled in by miuix) | compile-time annotations | Apache-2.0 (checked in the package's POM) | app |
| JetBrains Compose Multiplatform 1.12.0 Android artifacts (`org.jetbrains.compose.*`, `org.jetbrains.androidx.lifecycle`, `org.jetbrains.androidx.savedstate`, pulled in by miuix) | thin Android aliases of the AndroidX Compose and lifecycle libraries above; Gradle resolves the real code to the AndroidX versions the app already pins | Apache-2.0 (checked in the packages' POMs) | app |
| sqlite-jdbc | JVM tests only | Apache-2.0 | test |
| Robolectric 4.17 (`org.robolectric:robolectric`, with its native graphics runtime) | JVM screenshot tests only (`-Pscreenshots`, D105); not in the app | MIT (checked in the package's POM) | test |
| Roborazzi 1.81.0 (`io.github.takahirom.roborazzi:roborazzi`, `roborazzi-compose`) | JVM screenshot tests only (D105); not in the app | Apache-2.0 (checked in the package's POM) | test |

miuix moves two resolved versions: `androidx.navigationevent` from 1.1.0 to 1.1.2 (Apache-2.0, as before), and it brings
`org.jetbrains.compose.material3:material3-window-size-class` at `1.12.0-alpha03`, a prerelease alias whose code resolves to the
AndroidX window-size-class already pinned (D200).

miuix adds no permission, provider, service or receiver: its manifests declare none, and the manifest check of CI
(`tools/ci/manifest_check.py`) passes on the debug and release APKs with it (D200). `miuix-preference` declares nothing either (its
manifest has only its package name and minSdk 24) and moves no resolved version (D220).

AI from Atom (D110) adds no library and no model: the client uses the Android SDK and the kotlinx.serialization already listed, and
the models are Atom's.

Models are not part of the repository; `docs/models.md` lists each file with its source, licence and SHA-256.

ONNX Runtime 1.29.0 and later are not used: their Android package adds the `INTERNET` permission and an HTTP telemetry client
(decisions D50, D71). whisper.cpp, planned earlier for speech, is not used (D8 is superseded by D50).

The labels of the model repositories were read from Hugging Face's API on 2026-12-19 (D380); the files themselves are downloaded
and measured only by the Models workflow (`.github/workflows/models.yml`). A model whose licence is not in `OsiLicences.ALLOWED`
is rejected by a unit test on the pin table.
