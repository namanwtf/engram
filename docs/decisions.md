# Decisions

Each decision has a date, the choice, and the reason. The owner is not waited for; anything that needs the owner is listed
in the final report.

## 2026-12-12

**D1. Module split: `:core` (pure Kotlin/JVM) and `:app` (Android).** The memory model, SQL schema and store logic,
extraction rules, search fusion, card generation, the Link protocol and the crypto formats are all JVM code, so they are tested
in seconds on any machine and on CI without an emulator. The Android part is glue: Keystore, SQLCipher, capture sources,
services, Compose.

**D2. minSdk 26 (Android 8.0), targetSdk 36, compileSdk 37.2.** 8.0 is the oldest release that has everything Engram needs
(hardware-backed Keystore, adaptive icons, channels, JobScheduler content triggers, the TEE-backed AES-GCM Keystore keys).
Below that Engram does not install. On Android 8 to 10 the biometric prompt falls back to the device credential screen.

**D3. SQLCipher (`net.zetetic:sqlcipher-android`) for the database, brute-force vectors in memory (no sqlite-vec).**
SQLCipher's community edition is BSD-style licensed and ships FTS5. sqlite-vec is a loadable native extension; loading an
extension into SQLCipher means shipping a custom SQLCipher build, which costs build time and risk for a phone-scale
benefit we do not need (a brute-force dot product over 50,000 x 384 floats takes a few tens of milliseconds). Embeddings are
stored as BLOBs inside the encrypted file and loaded into memory on unlock. If a corpus ever outgrows that, an ANN index can
be added behind the same `VectorIndex` interface.

**D4. A `SqlDb` interface in `:core`, two implementations.** The phone uses SQLCipher; JVM tests use plain SQLite (sqlite-jdbc,
FTS5 included). The *same* repository code and the *same* SQL run in both, so tests are meaningful. A small instrumented test
on an emulator proves the SQLCipher side (file is not plaintext, wrong key fails, FTS5 works).

**D5. No WorkManager.** Its merged manifest adds `WAKE_LOCK`, `FOREGROUND_SERVICE` and `ACCESS_NETWORK_STATE`, which the brief
and the CI check rule out. Deferred work uses `JobScheduler` directly (charging constraint, MediaStore content trigger for the
screenshot watcher): no polling, no wake lock.

**D6. Lock mode "standard" first.** The Keystore wrap key is device-bound; the app-level lock (biometric or device PIN,
auto-lock) is enforced by Engram and the master key leaves memory when locked. A "strong" mode (Keystore key that needs recent
authentication) invalidates the key when the user changes their lock screen and cannot be tested without a real phone with
fingerprint hardware, so it is described in the threat model and left for the owner's device testing.

**D7. OCR: PP-OCR (Apache-2.0) models on ONNX Runtime (MIT)** rather than Tesseract: no Maven Central AAR of Tesseract is
maintained, and compiling Tesseract + Leptonica for three ABIs is slower than shipping an ONNX pipeline whose pre- and
post-processing is plain Kotlin and therefore unit-testable on the JVM. ML Kit is excluded (proprietary).

**D8. Speech: whisper.cpp (MIT) through JNI**, the same engine and model family the keyboard app uses. Model: `ggml-base-q5_1`.

**D9. Embeddings: a hashed character n-gram embedder always, a multilingual sentence model when imported.** The built-in
embedder (feature hashing of word and character 3-grams, 256 dimensions) is deterministic, needs no model, handles Hinglish
spelling variation and is the fallback below the RAM floor. When the optional embedding model pack is imported, vectors are
recomputed with it (the `embeddings.model_id` column says which).

**D10. No language model in this version.** Rules first (dates, promises, questions, bookings, people). An optional small LLM through
llama.cpp is a later add; the extraction interface (`Extractor`) already allows it and treats its output as suggestions.

**D11. Models are imported, not downloaded.** Engram has no network. A model file is imported with the system file picker and
accepted only if its SHA-256 equals the pin in `models/models.json`. The files are published as release assets of this
repository (`models-1`) so the user can download them in a browser and import them. A separate model-pack APK is possible
later; the import path is the one that exists now.

**D12. Cards are produced by Engram alone.** `reply_owed`, `follow_up` and `travel` are computed from the user's own memory by
rules, each with a `reason` string. Atom may later rank them and draft replies.

**D13. Release versioning.** `versionName` is bumped in the pull request that should produce a release; the release workflow
publishes a GitHub Release when no tag for that version exists. While the signing secrets are absent it publishes nothing and
uploads a debug test build, labelled as such, as a workflow artifact. The workflow can be run by hand.

**D14. Branches and commits.** Work is on short branches (`feat/...`, `fix/...`); no tool or assistant names appear anywhere.
Commits are authored as the repository owner with the GitHub noreply address, and are not signed by this environment's key.

**D15. Metrics are three counters per day** (cards shown, acted, dismissed) plus "waited" (items prepared that did not
interrupt anyone). They are stored in the encrypted database, shown on the Privacy screen, and never leave the phone.
