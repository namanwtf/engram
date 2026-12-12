# Decisions

Each decision has a date, the choice, and the reason.

## 2026-12-12

**D1. Module split: `:core` (pure Kotlin/JVM) and `:app` (Android).** The memory model, SQL schema and store logic,
extraction rules, search fusion, card generation, the Link protocol and the crypto formats are all JVM code, so they are tested
in seconds on any machine and on CI without an emulator. The Android part is glue: Keystore, SQLCipher, capture sources,
services, Compose.

**D2. minSdk 26 (Android 8.0), targetSdk 36, compileSdk 37.2.** 8.0 is the oldest release that has everything Engram needs
(TEE-backed AES-GCM Keystore keys; StrongBox where the phone has it, Android 9 and up; adaptive icons, channels, JobScheduler
content triggers). Below that Engram does not install. Below Android 11 (and wherever the biometric prompt cannot be used but a screen lock exists) the unlock uses the system's
device-credential confirmation screen instead of the biometric prompt.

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
*Superseded by D25:* speech runs on ONNX Runtime, the engine OCR already plans to use (D7), with Whisper ONNX exports.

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
"paste" are the user's own gesture and work from the start; each can be switched off on the Privacy screen. A source that is not
built yet (today: camera, paste, notifications, calendar) gets no switch at all; its default stays in the engine so it is right
the day it is built.

**D18. Locked-state calls from other apps.** While locked there are no keys, so no consent can be read and no audit row written.
A locked Engram accepts `memory.capture` only from callers on the pinned allowlist (the capture is sealed into the inbox with the
caller's package in its header and audited at the next unlock). Every other call is answered `locked`; those refusals are not
logged (there is nowhere safe to log them).

**D19. Extraction is rules first, and says how sure it is.** The rule extractor needs no model and runs in milliseconds on the
first 20,000 characters of an item. Every result has a span, a confidence and the rule that made it; the user can correct or
reject any of them and a correction survives re-extraction. Every regex runs under a deadline of about 300 ms for the whole
extraction (a `CharSequence` view whose `charAt` throws once the time is spent); a text that runs out of time returns what the
finished stages found, and the tests assert that no ordinary shape ever needs the deadline. An optional small language model may
later help with the gaps below; it is never required.

Known gaps, to be closed by tests first:
- "last week" and "this weekend"; Hindi person names without a title or "जी"; the choice of the start time of a booking when a
  message holds several unrelated dates.
- dd/mm versus mm/dd: "03/04/2026" reads as 3 April (the Indian order) and is flagged `ambiguous` with confidence 0.7; the
  user's locale is not consulted. A year-less numeric date ("3/4") is not recognised.
- Time zone abbreviations are fixed offsets and the date part is still resolved in the device zone ("tomorrow 5pm PST" is
  tomorrow of the device). CST, BST and IST are flagged `ambiguous` unless the device zone is that zone.
- A booking whose start is date-only carries `startPrecision=day`, but `CardEngine.travel` (the store, on the feat/core-store
  line) does not read it yet: it should show a date without a time and must not schedule a time based reminder from it.
- Cancelled or delayed bookings are kept with a confidence below 0.6 and `status=cancelled|delayed`; nothing links them to the
  booking they cancel. Free-cancellation boilerplate is ignored by a short phrase list, not understood.
- Quoted replies are cut by marker lines (`>`, "On ... wrote:", "-----Original Message-----", an Outlook "From:/Sent:" block).
  A forwarded message ("Forwarded message" with a Gmail header) is kept on purpose; replies with no markers are not detected.
- "meeting" and the other event words are kept only with a date in the same sentence and without praise or thanks before them
  ("great meeting on Monday"); other nouns of that kind ("the dinner was nice on Friday") may still slip through.
- Questions in a message that carries OTP or promotion words, and questions put to "anyone / everyone / guys", stay below 0.6.
  The word lists are English only.
- Version numbers are rejected as dates by shape (dotted dates need a four digit year, no `.digit` after, no letter before);
  "03/04/05" is still read as a (flagged) date.
- A PNR is shared by all legs of one paragraph only when the paragraph names exactly one reference for that kind of booking.

## 2026-12-12 (review of the UI)

**D20. No unlock without a check when the phone has a screen lock.** The biometric prompt is used when Android reports it can
authenticate; otherwise, if the phone has a screen lock, the system's screen-lock confirmation is used; an error is shown and the
memory stays closed. The only way on without a check is "Continue without a lock check", offered only when Android says there is no
screen lock at all, and checked again at the tap. The alternative (offering to continue whenever the prompt is unavailable) let a
broken or busy biometric service open the memory for anyone.

**D21. One place switches a capture source.** The consent in the database, its plain copy (read by the share sheet, the tile and the
screenshot watcher while locked) and the thing that does the work are changed together, and the plain copy is refreshed at every
consent change as well as at unlock. A source that needs a permission is switched on only after Android grants it.

**D22. Locking does not wait.** `lock()` returns at once, with the state LOCKED and no session; closing the database and zeroing
the keys is queued on the vault's single worker thread (after any filing of captures that is running). Opening again waits for that
close. The cost is a short window in which keys are still in memory behind the lock screen; the alternative froze the screen for as
long as a `VACUUM` took.

**D23. The recovery phrase is shown once and cannot be shown or made again in this version.** It is dropped from memory when checked
or when the memory locks; a setup cut off before the check starts over with a new (still empty) vault. Making a new phrase for a
vault that has data needs the master key to be re-wrapped, which is planned with the strong lock mode and is not built.

**D24. Calls on the memory say what happened.** A call from a screen ends as worked, locked, or failed; a failure is said in words and
"forgotten" is said only when it was. Pages are read with the engine's offset behind a "show more" button.

**D25. Approving another app.** An app that gets `approval_required` starts `LinkApprovalActivity` with `startActivityForResult`. The
asking package is read from `getCallingPackage()` (filled in by the system; with any other start there is no caller and nothing can
be approved), never from an extra. The screen shows the package name and the whole signing certificate digest (two lines) next to the
label, because a label is whatever the app calls itself; the label is cut to one line and shown without control or direction-changing
characters. It is secure against screenshots, ignores touches while another window covers it and asks the system to hide overlay
windows (tapjacking), and keeps no saved state. If Engram is locked it asks for the phone's lock first, because the approval is
written into the encrypted database. "Not now" stores nothing; "Don't allow" stores a refusal, and an app that is refused is not shown
the screen again (it finishes with `RESULT_CANCELED` and no UI) until the user turns it back on on the Privacy screen, which lists
refused and turned-off apps with their switches. (While locked the refusal cannot be read, so the unlock prompt can still appear; it
is only after unlocking that a refused app is sent away silently.) An app that has the package name of a pinned Cosmos app but not
its key is not offered an Allow button: the screen says it is not the real app and finishes with `RESULT_CANCELED`. (A pinned entry
with no fingerprint in this build, because its repository variable is empty, has nothing to compare with and is treated as any other
app.) A grant is bound to the package and the signing certificate: a reinstall signed with another key loses it. Approvals and requests
waiting for a tap (forget, card actions) are listed on the Privacy screen, and only a tap there runs a waiting request: the Confirm
button opens a second dialog that shows Engram's own summary of what will happen and who asked, and the Privacy screen and that dialog
ignore touches while another window covers them and ask the system to hide overlay windows.

*One read rule.* Search, `memory.get`, `memory.forget`, `open` and cards all ask `Grants.canRead(sensitivity)`: the class
`memory.read.<sensitivity>` must be granted to that caller, exactly. There is no hierarchy to guess at read time. The hierarchy lives in
the consent rows instead: approving a class writes it and the read classes below it (general, personal, sensitive), each as its own
row, and turning a class off, or refusing it, applies to it and every class above it. So an app approved for personal can read general
items, and revoking personal while sensitive "stays granted" cannot happen (sensitive goes with it). The Privacy screen shows one switch
per stored class and turning one on or off applies the same rule and then reloads, so what it shows is what the handler enforces.
Pinned apps get the classes in `config/cosmos-trust.json`, which must list the lower classes too (`tools/ci/check_trust_asset.py`
checks it); a user's "off" never takes a class away from a pinned app. Cards need the `cards` class and the read class of their item.
`done`, `dismiss` and `snooze` on a card change what is behind it (an owed reply or promise is marked done) with no tap, as the user's
own taps do; they need only `cards` (plus that read class), and only actions that leave Engram wait for the user. Because the grants are
checked before any lookup, a caller that may read nothing cannot tell real ids from missing ones; a caller that may read some class
can still tell an id of a higher class (it is told it needs approval), which leaks nothing beyond what knowing an id (26 characters, 80 of them random) already implies.

*Bounded work for callers.* Cursors are an offset plus an HMAC (per process key) over caller, query, filters and grants, so a forged
cursor, or one from another caller, query or process, is `invalid_params`; offsets are capped at the search pool (500) and the engine
reads only the page. A query is at most 1 000 characters and a caller has one search or card list at a time (`busy`; a semaphore, not a
rate). A page is cut on the real serialised size (200 KB target, 256 KB hard) and a single oversize item is returned cut and marked.
`open` serves files up to 32 MiB, decrypting chunk by chunk, at most four at a time, with a 30-second write timeout and both pipe
ends closed on every failure path. The activity log writes a refusal once per caller, class and minute, keeps 90 days and at most
20 000 rows; a caller has at most 20 requests waiting and the same request is returned, not duplicated; rows are deleted after a week.
Reads by apps are logged with the tool name (`memory.search`, `memory.get`, `open`, `cards.list`) and all count as reads per app.

*Who is calling.* For a UID shared by several packages every package must be pinned and the caller gets the classes they all have;
if the certificate of any package cannot be read the caller is unidentified (no trust, no consent matches). Build-time fingerprint
variables hold one SHA-256 fingerprint, or two for a key rotation; anything else fails the build.

*Package visibility (Android 11+).* The manifest has `<queries>` for the pinned Cosmos packages (the same list as
`config/cosmos-trust.json`, checked in CI) so that the PackageManager shows them to the provider; `QUERY_ALL_PACKAGES` is not used. For
other apps the claim is that the system makes an app visible to the one it interacts with: per Android's page "Know which packages are
visible automatically" (developer.android.com, last updated 2026-12-04), "any app that launches an activity in your app using
`startActivityForResult()`" and "any app that starts or binds to a service in your app" are always visible without `<queries>`. That is
the documented rule; it has **not been tested on a device here** (there is no emulator in this environment), and whether a later
`call()` from a bound client still sees its packages should be checked on a phone with a second app. If it fails, the failure is closed:
the caller is unidentified and gets `approval_required` however often it is approved, which is confusing but safe.

## 2026-12-12 (notifications, calendar, permission flows)

**D26. Notifications are kept per app, from five fields, and never past Android's redaction.** A notification is kept only when the
source is on and its app is on the person's list (both `notification` and `notification:<package>`); the listener checks the package
against the plain copy before it reads anything else, and the store checks both consents again when the capture is filed. Only the
title, the text, the expanded text, the app and the time are read; ongoing, foreground-service, group-summary, media and empty
notifications are skipped, and the same content under the same key is kept once (a hash per key, in memory, recorded only after the
capture is in the inbox; it does not survive a restart of the process). Anything posted in another profile (work profile, private
space) is dropped before it is read: the person picked apps of their own profile. In a group chat the sender is the app's name for
the newest message's author, never the group's title. Notifications get their own share of the sealed inbox (300 of 500 envelopes,
32 MiB) and are dropped oldest first when it is full, so a flood of them cannot block a share or tile capture; the file name marks a
notification envelope for that. Forgetting the notification source switches it off and removes the app list, and the plain copy
holds only apps that are switched on. Each kept notification has a source key (`notification:<package>:<Android's key>:<SHA-256 of
title and text, 16 hex>`), so the unique index and the forget tombstones cover notifications as they cover calendar events: a repeat
after a restart is the same item, and one forgotten on its own is not kept again. The dedupe in memory only saves work. The number of
notifications dropped by the inbox quota is counted in plain preferences and shown on the Privacy screen. A notification the app
marked secret, or whose content Android 15+ replaced, is dropped whole: no marker item. A marker ("your bank sent something at 10:02")
would be noise on Today and a small leak of its own, and it was the less useful of the two choices the brief allowed. The listener
component is disabled until the source is on, so "off" does not depend on the listener ignoring callbacks. The list of picked packages
is in plain preferences (the listener must decide while locked); the alternative, sealing every app's notifications into the inbox
and filtering at unlock, would write other apps' content to disk. The apps to pick from are the launchable ones, found with a
`<queries>` entry for the launcher intent, not `QUERY_ALL_PACKAGES`. Detecting Android 15's redaction compares the text with the system
placeholder (by resource name and English wording), because there is no public flag; this is not verified on a phone.

**D27. One permission flow for every source.** `PermissionFlow` is a small state machine in `:app` with no Android types (Explain →
Requesting → Granted / Denied / NeedsRestrictedSettings / PermanentlyDenied), used for photos, calendar and notification access, and
tested on the JVM. The screenshot flow that existed is now one user of it. A settings page gives no answer, so the flow checks the
access when Engram comes back to the front, and only after it really went to the background. When notification access is still off
after its page on Android 13+ and the app was installed from a file (`getInstallSourceInfo().packageSource` is `LOCAL_FILE` or
`DOWNLOADED_FILE`), the flow shows the "Allow restricted settings" steps with a button to App info and checks again on return; for
any other install the "still off" dialog mentions the setting in one sentence. That "blocked" state is kept in memory only, so a plain
"back" does not mark the source as blocked for good. The source whose flow is waiting in Android's settings is written to plain
preferences (its name only) whenever the flow hands over to Android (its dialog, the access page, or App info after "refused for
good"), so a grant made while Engram's process was stopped is applied when Engram comes back (at the next
unlock if it is locked) and an abandoned flow disables the listener component again. A source that Android allowed while Engram had
locked itself is switched on at the next unlock the same way. Enabling or disabling the listener and arming the screenshot job talk
to Android's package manager and job scheduler, so they run after the consent change, outside the store's lock; the listener is asked
to re-bind only when its component was just enabled or the source was just switched on.

**D28. The calendar is read, never written, and re-imports update in place.** The instances of the next 30 days of each calendar the
person switched on (`calendar:<id>`) become `event` items whose stable key is calendar, event id and instance start (schema version 2
adds `items.source_key` with a unique index per source, and `items.source_hash` so an unchanged re-import writes nothing). Start, end,
place and attendees are stored as a `booking` extraction with the extractor `source:calendar`, which re-running the rules does not
replace; the item's due time is the start, so it shows on Today; an event with a place also makes a travel card (without "Add to
calendar"). An instance kept from a calendar that is still on, starting inside the window and no longer in the calendar, is forgotten
(a cancelled meeting leaves Today); a calendar that could not be read is left out of that check. The calendar is read when the memory
opens, when the source or a calendar is switched on, and on demand, one read at a time. There is no background job: a re-import must
update and delete items, which the write-only inbox cannot do, so a job would need the open memory, and a job that waits for charging
and idle almost always finds Engram locked and would wake for nothing at every calendar change (sealing a copy of the whole calendar
into the inbox instead would fill it with data the calendar already holds). Removals found by a read are forgotten with the calendar
as the actor and without compacting at once (a full-text optimize and `VACUUM` under the store's lock at every opening); compaction is
noted as due and runs at the next forget the person asks for or at an unlock while charging. A read that stopped at 1,000 instances
only checks for removal before the first instance it left out. Switching one calendar off stops reading it and keeps what was read
(as with every source). Forgetting one event leaves a hash of its source key (`source_tombstones`, schema 2) so the next read does not
bring it back; forgetting the calendar source deletes all of it, those hashes included, and switches the source off with every
calendar's switch, so nothing returns at the next opening. An attendee given by name becomes a person; one given only by address does
not; people who are no longer named anywhere are cleaned up once per read, and forgetting a person also removes their name from the
event's stated attendees. A read asked for while one runs is not dropped: the running one reads once more. A re-import keeps a
sensitivity the person lowered unless the new text classifies higher than the old text did.

**D29. Bank and payment texts are sensitive.** Besides one-time codes, the sensitivity rules mark as `sensitive` texts that say debited
or credited, a balance, a transfer reference (UPI, NEFT, IMPS, RTGS), a masked account or card number ("card XX1234", "card ending
1234"), a spend with an amount ("INR 500 spent", "Txn of INR 500", "Rs 500 kharch"), a 4 to 8 digit number next to the word "code"
(also कोड and ओटीपी) or in "use NNNN to log in / verify / sign in", a payment with the verb first ("Paid Rs. 500", "Sent Rs.20.00"),
"AC X1234", and the Hinglish "kat gaye" / "kharcha" near an amount, and the Hindi words for debit, credit, card, spending and transaction. The code rule also marks a few harmless
texts (a postal code); a false "sensitive" only hides an item from other apps, a missed one exposes it. Notifications are where these
arrive most; a sensitive item is never handed to another app without that class approved.


**D30. Notification text goes to other apps by the read class of its sensitivity, like every other source.** Cosmos Link returns
FTS snippets and item text to linked apps, so a kept notification could reach one. There is no separate data class for
notifications: the link protocol's one read rule (the exact class for the item's sensitivity) already covers them, a second axis
(class per source) would have to be added to the protocol, the approval screen, the trust file and its CI check, and a source class
would not say what matters (a one-time code is private whichever source it came from). What makes the rule enough is that a kept
notification is never `general` by default (the capture falls back to `personal`) and codes and bank messages are `sensitive`, which
only an explicit approval opens. The cost, said plainly: the pinned apps that hold `personal` (Valence, Atom) can read ordinary kept
notifications without asking. Tested in `NotificationLinkTest`: no grant gets nothing, `general` gets no notification item, snippet or
text, `personal` gets chat notifications and never a code.

**D31. A calendar consent is for a calendar, not for an id.** `Calendars._ID` is local to the phone and can be given to another
calendar after one is removed (an account is taken off and another added). The per-calendar consent therefore also stores the
calendar's account name, account type and display name (`capture_consents.identity`, schema 2). A read skips a calendar whose identity
no longer matches, neither reading nor emptying it, and the Privacy screen shows it as "needs choosing again" with its switch off;
switching it on records the new identity. A renamed calendar also needs choosing again: a false "changed" costs one tap, a missed one
would read a calendar the person never chose.

## 2026-12-12 (voice notes)

**D25. Speech runs on ONNX Runtime 1.28.0, with Whisper ONNX exports (multilingual tiny and base).** One inference engine for OCR
(D7) and speech instead of two native stacks; the pre- and post-processing (log-mel spectrogram, tokenizer, greedy decoding) is plain
Kotlin in `:core` and unit-tested on the JVM against a scripted model. `com.microsoft.onnxruntime:onnxruntime-android` is MIT
(its POM on Maven Central says so). **The version is pinned on purpose:** the AARs of 1.30.0, 1.31.1 and 1.32.0 declare `INTERNET`
and `ACCESS_NETWORK_STATE` and carry `ai.onnxruntime.telemetry.*`, an HTTP client started by a content provider
(`TelemetryInitializer`); 1.28.0 has none of it (its manifest declares nothing, its classes and native libraries reference no network
API; 1.29.0 could not be checked here). `tools/ci/manifest_check.py` now fails the build when those telemetry classes appear in the
dex, so a careless bump is caught. Cost: the full ONNX Runtime library is 20 to 35 MB per ABI, so the release APK carries only
arm64-v8a and armeabi-v7a (about 55 MB; x86_64 stays in debug builds for the CI emulators). Per-ABI APKs could halve it later.

**D26. Voice notes are transcribed while charging, or at once on request; never during capture.** A JobScheduler job with
`setRequiresCharging(true)` (and battery not low), armed while Engram is unlocked and a voice note is waiting, cancelled at lock.
Not "charging *and idle*": Android counts a phone as idle only after its screen has been off for a long while, and Engram locks when
the screen goes off (and after the auto-lock delay), so an idle job would always find the keys gone and could never read the audio.
Transcribing while locked would need the keys while locked, which the threat model rules out. "Transcribe now" on the item runs the
same code at once. Both stop between decoding steps when the memory locks or Android stops the job.

**D27. A voice note is 16 kHz mono 16-bit PCM in a WAV container, not AAC.** It is exactly what Whisper reads (no decoder, no
resampling, no lossy step before recognition), it is written and read in memory with a few lines of code that are unit-tested, and
it needs no file: `MediaMuxer` (the only MP4/AAC writer in the platform) writes to a seekable file descriptor, which would mean a
plaintext temporary file. The price is size: 1.92 MB a minute, 19.2 MB for the 10-minute maximum. That still fits one sealed
envelope (attachment limit 32 MB, envelope limit 64 MB; a test seals and opens a full 10-minute note), so no chunking is needed;
the inbox cap (256 MB) holds about 13 maximum-length notes recorded while locked. A raw AAC (ADTS) stream through `MediaCodec`
would be about 15 times smaller and can be added behind the same attachment kind later.

**D28. The transcript is the voice note's text; its origin is a row of its own.** Writing the transcript as the item's text sends it
through the same path as typed text (full text, vectors, rule extraction, sensitivity reclassification, cards). The `transcripts`
table (schema 2) keeps which model wrote it, the language(s) it detected, and the confidence: the mean probability of the tokens it
chose. An edit by the person marks it corrected, and a later run never overwrites a corrected transcript. Language detection
chooses only between English and Hindi (the logits of `<|en|>` and `<|hi|>` after `<|startoftranscript|>`), per 30-second window;
Hinglish is kept as Whisper writes it (Devanagari or Latin). **Gap:** search has no transliteration: FTS5 prefix terms and the
character n-gram vectors help with Latin spelling variants, but "mummy" does not find "मम्मी" (a test states this). Windows do not
overlap, so a word on a 30-second boundary can be cut.

**D29. Model files are found through a one-method interface.** `ModelFiles.path(modelId)` (in `:core`) returns the directory of an
imported model or null. The stand-in looks in `noBackupFilesDir/models/<id>/`; the model import (file picker, SHA-256 pins, the list
on the Privacy screen) is built on another branch and replaces it. The speech model ids and file names are listed in
`docs/models.md` so the two can be joined. Without a model, a voice note is kept with its audio and the item says "Transcript: import
the speech model to enable"; with a model but too little RAM, it says so and "Transcribe now" is not offered.
