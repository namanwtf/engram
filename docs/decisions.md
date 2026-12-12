# Decisions

Each decision has a date, the choice, and the reason.

## 2026-12-12

**D1. Module split: `:core` (pure Kotlin/JVM) and `:app` (Android).** The memory model, SQL schema and store logic,
extraction rules, search fusion, card generation, the Link protocol and the crypto formats are all JVM code, so they are tested
in seconds on any machine and on CI without an emulator. The Android part is glue: Keystore, SQLCipher, capture sources,
services, Compose.

**D2. minSdk 26 (Android 8.0), targetSdk 36, compileSdk 37.2.** 8.0 is the oldest release that has everything Engram needs
(TEE-backed AES-GCM Keystore keys; StrongBox where the phone has it, Android 9 and up; adaptive icons, channels, JobScheduler
content triggers). Below that Engram does not install. Below Android 11 the unlock uses the system's device-credential confirmation
screen instead of the biometric prompt.

**D3. SQLCipher (`net.zetetic:sqlcipher-android`) for the database, brute-force vectors in memory (no sqlite-vec).**
SQLCipher's community edition is BSD-style licensed and ships FTS5. sqlite-vec is a loadable native extension; loading an
extension into SQLCipher means shipping a custom SQLCipher build, which costs build time and risk for a phone-scale
benefit we do not need (a brute-force dot product over 50,000 x 384 floats takes a few tens of milliseconds). Embeddings are
stored as BLOBs inside the encrypted file and loaded into memory on unlock. If a corpus ever outgrows that, an ANN index can
be added behind the same `VectorIndex` interface.

**D4. A `SqlDb` interface in `:core`, two implementations.** The phone uses SQLCipher; JVM tests use plain SQLite (sqlite-jdbc,
FTS5 included). The *same* store code and the *same* SQL run in both. A small instrumented test on an emulator is meant to
prove the SQLCipher side (file is not plaintext, wrong key fails, FTS5 works): it is planned, and until it runs green the
SQLCipher claims in the threat model are design intent, not verified.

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
accepted only if its SHA-256 equals a pin compiled into the app (planned: `models/models.json`). The files are to be published as
release assets of this repository so the user can download them in a browser and import them. A separate model-pack APK is possible
later; the import path is the one that exists now.

**D12. Cards are produced by Engram alone.** `reply_owed`, `follow_up` and `travel` are computed from the user's own memory by
rules, each with a `reason` string. Atom may later rank them and draft replies.

**D13. Release versioning (planned).** `versionName` is bumped in the pull request that should produce a release; the release
workflow will publish a GitHub Release when no tag for that version exists, signed with the repository's signing secrets only.
Without them it publishes nothing and uploads a clearly labelled debug test build as a workflow artifact. It can be run by hand.

**D14. Branches and commits.** Work is on short branches (`feat/...`, `fix/...`); no tool or assistant names appear anywhere.
Commits are authored as the repository owner with the GitHub noreply address.

**D15. Metrics are three counters per day** (cards shown, acted, dismissed) plus "waited" (items prepared that did not
interrupt anyone). They are stored in the encrypted database, shown on the Privacy screen, and never leave the phone.

**D16. The recovery phrase is 17 pronounceable words with no word list** (16 words carry 256 bits, one is a check). A fixed word
list would be one more thing to license and ship; five-letter consonant-vowel words can be read aloud and mistyped words are
caught by the check word.

**D17. "Off until enabled" means: any source that acts without a user gesture** (screenshots, notifications per app, calendar,
other Cosmos apps) is off until the user switches it on. Typing a note, the share sheet, the tile, the camera, a voice note and
"paste" are the user's own gesture and work from the start; each can be switched off on the Privacy screen.

**D18. Locked-state calls from other apps.** While locked there are no keys, so no consent can be read and no audit row written.
A locked Engram accepts `memory.capture` only from callers on the pinned allowlist (the capture is sealed into the inbox with the
caller's package in its header and audited at the next unlock). Every other call is answered `locked`; those refusals are not
logged (there is nowhere safe to log them).

**D19. Extraction is rules first, and says how sure it is.** The rule extractor needs no model and runs in milliseconds on the
first 20,000 characters of an item. Every result has a span, a confidence and the rule that made it; the user can correct or
reject any of them and a correction survives re-extraction. Known gaps, to be closed by tests first: "last week" and "this weekend",
dd/mm dates with no year, "12 baje raat" meaning midnight, Hindi person names without a title or "जी", and the choice of the
start time of a booking when a message holds several unrelated dates. An optional small language model may later help with exactly
these; it is never required.
