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
*Superseded by D50:* speech runs on ONNX Runtime, the engine OCR already plans to use (D7), with Whisper ONNX exports.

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
built yet (today: camera and paste) gets no switch at all; its default stays in the engine so it is right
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

**D23. The recovery phrase is shown once and cannot be shown or made again in this version.** (Superseded by D100: the words are now kept sealed in the vault and can be shown again.) It is dropped from memory when checked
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

**D50. Speech runs on ONNX Runtime 1.28.0, with Whisper ONNX exports (multilingual tiny and base).** One inference engine for OCR
(D7) and speech instead of two native stacks; the pre- and post-processing (log-mel spectrogram, tokenizer, greedy decoding) is plain
Kotlin in `:core` and unit-tested on the JVM against a scripted model. `com.microsoft.onnxruntime:onnxruntime-android` is MIT
(its POM on Maven Central says so). **The version is pinned on purpose:** the AARs of 1.30.0, 1.31.1 and 1.32.0 declare `INTERNET`
and `ACCESS_NETWORK_STATE` and carry `ai.onnxruntime.telemetry.*`, an HTTP client started by a content provider
(`TelemetryInitializer`); 1.28.0 has none of it (its manifest declares nothing, its classes and native libraries reference no network
API; 1.29.0 could not be checked here). `tools/ci/manifest_check.py` now fails the build when those telemetry classes appear in the
dex, so a careless bump is caught. Cost: the full ONNX Runtime library is 20 to 35 MB per ABI, so the release APK carries only
arm64-v8a and armeabi-v7a (about 55 MB; x86_64 stays in debug builds for the CI emulators). Per-ABI APKs could halve it later.

**D51. Voice notes are transcribed while charging, or at once on request; never during capture.** A JobScheduler job with
`setRequiresCharging(true)` (and battery not low), armed while Engram is unlocked and a voice note is waiting, cancelled at lock.
Not "charging *and idle*": Android counts a phone as idle only after its screen has been off for a long while, and Engram locks when
the screen goes off (and after the auto-lock delay), so an idle job would always find the keys gone and could never read the audio.
Transcribing while locked would need the keys while locked, which the threat model rules out. "Transcribe now" on the item runs the
same code at once. Both stop between decoding steps when the memory locks or Android stops the job. *In practice* the charging job
runs only while Engram is open (or just left, before the auto-lock) on the charger, because the job is cancelled at lock; see D55.

**D52. A voice note is 16 kHz mono 16-bit PCM in a WAV container, not AAC.** It is exactly what Whisper reads (no decoder, no
resampling, no lossy step before recognition), it is written and read in memory with a few lines of code that are unit-tested, and
it needs no file: `MediaMuxer` (the only MP4/AAC writer in the platform) writes to a seekable file descriptor, which would mean a
plaintext temporary file. The price is size: 1.92 MB a minute, 19.2 MB for the 10-minute maximum. That still fits one sealed
envelope (attachment limit 32 MB, envelope limit 64 MB; a test seals and opens a full 10-minute note), so no chunking is needed;
the inbox cap (256 MB) holds about 13 maximum-length notes recorded while locked. A raw AAC (ADTS) stream through `MediaCodec`
would be about 15 times smaller and can be added behind the same attachment kind later.

**D53. The transcript is the voice note's text; its origin is a row of its own.** Writing the transcript as the item's text sends it
through the same path as typed text (full text, vectors, rule extraction, sensitivity reclassification, cards). The `transcripts`
table (schema 3; schema 2 added the source keys of D28) keeps which model wrote it, the language(s) it detected, and the confidence: the mean probability of the tokens it
chose. An edit by the person marks it corrected, and a later run never overwrites a corrected transcript. Language detection
chooses only between English and Hindi (the logits of `<|en|>` and `<|hi|>` after `<|startoftranscript|>`), per 30-second window;
Hinglish is kept as Whisper writes it (Devanagari or Latin). **Gap:** search has no transliteration: FTS5 prefix terms and the
character n-gram vectors help with Latin spelling variants, but "mummy" does not find "मम्मी" (a test states this). Windows do not
overlap, so a word on a 30-second boundary can be cut.

**D54. Model files are found through a one-method interface.** `ModelFiles.path(modelId)` (in `:core`) returns the directory of an
imported model or null. The stand-in looks in `noBackupFilesDir/models/<id>/`; the model import (file picker, SHA-256 pins, the list
on the Privacy screen) is built on another branch and replaces it. The speech model ids and file names are listed in
`docs/models.md` so the two can be joined. Without a model, a voice note is kept with its audio and the item says "Transcript: import
the speech model to enable"; with a model but too little RAM, it says so and "Transcribe now" is not offered. *Superseded by D79:
speech opens the import's files by id.*

## 2026-12-12 (voice notes, after review)

**D55. Transcription is said to run only while Engram is open on the charger, or on "Transcribe now".** The charging job of D51 is
cancelled at every lock, and Engram locks when the screen goes off, so on a real phone it almost never runs on its own. Of the honest
options (offer to transcribe when Engram is unlocked on the charger with notes waiting, or simply say so) the simplest was taken: the
item of a waiting note says "This happens on this phone only while Engram is open and the phone is charging, or now with Transcribe
now. Engram locks when the screen turns off, and nothing is transcribed while it is locked", and "Transcribe now" is offered on every
waiting note. Nothing starts silently that the person did not ask for, apart from the charging job while Engram is open.

**D56. A transcription try is counted before the model runs; three tries, then it gives up.** `MemoryStore.beginJob` increments the
job's `attempts` and commits before the audio is decrypted, so a try that ends the process (a native crash in ONNX Runtime, the
low-memory killer) still counts; at three the job is marked failed with "gave up after 3 tries" and is not run again on its own. A try
stopped from outside (a lock, the end of charging) is taken back: at once if the memory is still open, otherwise at the start of the
next run (the process normally outlives a lock; if it does not, one try is lost, so a note survives at least two such losses). A
model that cannot be opened is not counted against the note. "Transcribe now" resets the count: the person asked for another go. The
logic is `TranscriptionRunner` in `:core`, tested on the JVM with a scripted model (lock in the middle, stop, a correction during the
run, forgotten during the run, a failure, an out-of-memory error, the cap); the model, its tokenizer and its suppression list are
opened once per run, not once per note. A note forgotten while the model ran ends as FORGOTTEN, not as a kept correction.
A try that fails with an exception (an out-of-memory error included) records the error and leaves the job pending, so it is tried
again at the next run; only when it has had three tries is it marked failed. `beginJob` queues nothing for an item that is gone (one
forgotten while the model loaded), so no job row is left behind to be re-armed for ever. A note with nothing to transcribe (no audio)
or with a transcript the person corrected closes its job instead of leaving it pending.

**D57. Decoding feeds what every export traces.** The language is read from a throwaway decoder run on `<|startoftranscript|>` alone;
then a fresh run, with no cache, gets the full prompt `<|startoftranscript|> <|lang|> <|transcribe|> <|notimestamps|>` in one step,
and one token per step after that. (Feeding three prompt tokens to the cached branch, as before, is a shape some exports traced with a
sequence length of 1 may reject.) A window may hold 440 text tokens (Whisper's context is 448; the prompt takes 4). A window that still
reaches the limit (fast Hindi) is decoded again in two halves, and a half in two quarters; if a quarter still reaches it, its text
ends with " …" so the cut is visible. Whisper's suppression applies: `suppress_tokens` and `begin_suppress_tokens` from the model's
`generation_config.json` when the directory has one (the Hugging Face exports do), else the non-speech list built from the vocabulary
as Whisper's `non_speech_tokens` builds it (multi-token musical signs take the longest vocabulary prefix of their bytes, an
approximation of BPE's first token); the timestamp tokens are always suppressed. None of this has run against a real export (see
`docs/models.md`).

**D58. `whisper.json` is not pinned, so it is read as untrusted.** It lives next to the model files in the app's private
`noBackupFilesDir/models/<id>/`, which only Engram writes, but it is not covered by the SHA-256 pins of the import. Its file names must
be plain names in that directory (`[A-Za-z0-9._-]`, no `..`, checked again where the files are opened), tensor names are bounded,
`nMels` must be 80, and every number is clamped (layers 1-32, heads 1-64, head size 1-256, tokens 1-440, a RAM floor never below the
built-in one, at most ten two- or three-letter languages). A file that breaks a rule is ignored as a whole. The tokenizer is checked
too: ids from 0 to 262,144 only, so a hostile `tokenizer.json` cannot make Engram allocate gigabytes. *Superseded by D80: there is
no `whisper.json` any more; the tokenizer bounds stay.*

**D59. The inbox streams, and counts each try on disk.** A voice note's WAV array is sealed straight into the inbox file
(`Envelope.sealTo`), and an envelope is opened from the file as a stream into one exact array per attachment (`Envelope.open` over an
`InputStream`); the store then encrypts the attachment straight to its file (`BlobStore.writeWith`) and reads it back into one array
of the recorded size. A 10-minute note is now held once or twice at a time (about 19 to 38 MB), not five or six times (about 100 MB).
Each try of an envelope is counted in a small `<name>.try` file before it is opened; any failure, an `OutOfMemoryError` included, is
caught and counted, and the envelope is set aside as `.failed` after three, so no envelope can block the inbox, not even one that
kills the process. The count is written to a temporary file and renamed, so a kill in the middle never leaves a blank count. Only a
failure to *open* an envelope (damaged, not for this vault, too large) deletes it; a failure of the store after it opened, whatever
the exception, is a retry like any other. Before any array is allocated, the attachment sizes the header claims must fit in what is
left of the file, so a small envelope cannot make the parser allocate tens of megabytes. Each drain starts by deleting what a killed
process left half-written (`.env.tmp`, `.try.tmp`) and counts whose envelope is gone, under the same lock the writer of envelopes
takes, as does deleting the whole inbox. The per-envelope work is `SealedInbox.fileOne` in `:core` (tested on the JVM); the vault's
drain loop only calls it, on the vault's worker thread. Voice envelopes share the inbox with notification envelopes (D26): the
notification share (300 files, 32 MiB) counts only `.n.env` files, and making room drops only the oldest waiting notifications (with
their try counts) and adds them to the dropped count on the Privacy screen; a voice note, like any capture of the person's own, is
never dropped, and is refused only when it cannot fit even with every waiting notification gone. The try count, setting aside and
the clean-up of stale files work the same for both kinds (tested with a one-minute voice envelope among 300 notifications).
Set-aside envelopes are not waiting and are not counted by the quota.
The decrypted attachment arrays and the last plaintext chunks of the stream cipher are zeroed after use; strings (the header, the
text) and arrays the garbage collector has already copied cannot be.

**D60. Saving or discarding a recording is explicit.** While recording, the capture sheet and the quick note show "Discard" (the samples
are zeroed, nothing is captured) and "Stop and save"; Cancel and the Save of the typed text are disabled and the sheet cannot be
swiped or tapped away. Leaving the screen (home, another app, the screen turning off) still stops and keeps the recording, so a note
is never lost by accident. A tap on stop at the moment the ten-minute limit stops the recording no longer says "too short": exactly
one of the two gets the recording.
Text typed in the sheet while recording is **not** joined to the voice note: it is saved as its own note with Save, once the recording has ended. Joining them would
make the typed words the voice note's text, which the store treats as the person's own (a voice note with text gets no transcription
job, and a transcript never replaces it, D62), so the note would never be transcribed; a voice note with a separate typed caption
needs its own field and is left for later.

**D61. A transcript is part of the item's text, also for linked apps.** Cosmos Link (D25) returns item text and full-text snippets, so
a voice note's transcript reaches a linked app exactly as typed text does: under the same data class and the same grant as the item
(`read.general`, `read.personal` or `read.sensitive` by the item's sensitivity). There is no separate grant for transcripts. A voice
note is "personal" until it has text; storing the transcript can raise its sensitivity (never lower it), so a transcript with an OTP
in it needs the sensitive grant. The audio itself is an attachment served by `open` under the same grant. The transcript's record
(model, language, confidence) is not sent.

**D62. Text written on a voice note before its first transcript is the person's.** Editing the text of a voice note that has no
transcript yet stores a "corrected" record with no model, and drops its waiting transcription job; a run that was already under way
does not overwrite it, and `setTranscript` also refuses when a voice note has text but no record. The item then says "Written by you".
Only a real change counts: the edit dialog sends the text only when it differs from the stored text, `updateItem` compares again,
and before the first transcript a blank text is not a correction. So a voice note whose title alone was edited keeps waiting for its
transcript, and a transcribed note whose title was edited keeps its automatic transcript (tested).

## 2026-12-12 (models and OCR)

**D70. The OCR job needs charging, not idle.** The memory locks when the screen goes off, and a locked memory cannot be read, so
a job that also waited for the phone to be idle would almost never find the memory open. The job therefore requires charging
only; it is scheduled when the memory is unlocked with OCR work waiting, stops between text boxes when charging stops or the
memory locks, and is cancelled by "delete the memory". "Read text now" on an item runs the same code at once. No wake lock, no
foreground service. As for voice notes (D51, D55), in practice it reads pictures only while Engram is open on the charger. Its
JobScheduler id is 4204 (voice transcription is 4203).

**D71. OCR uses the same ONNX Runtime 1.28.0 as speech (D50), and 1.29.0 is ruled out too.** D50 could not check 1.29.0. Its AAR
from Maven Central, unpacked for this decision, declares `INTERNET` and `ACCESS_NETWORK_STATE`, registers the
`ai.onnxruntime.TelemetryInitializer` provider and carries `ai.onnxruntime.telemetry.*`, so 1.28.0 is the last Android package
without the uploader. Besides D50's fixed class names, the CI dex scan fails on any class under `ai/onnxruntime/` whose name
contains "telemetry" or "Telemetry", so a renamed uploader is caught as well.

**D72. Native libraries are stored compressed.** The ABIs are D50's: the release APK carries arm64-v8a and armeabi-v7a, debug
builds add x86_64 for the CI emulators, and 32-bit x86 is never shipped. On top of that the native libraries are stored compressed
in the APK and extracted once at install (`jniLibs.useLegacyPackaging`): a much smaller download, at the cost of some disk space
after install and a slower first install. Sizes of this build: about 25 MB for the unsigned release APK (two ABIs) and about 63 MB for the debug APK
(three ABIs, not shrunk); the release figure of D50 (about 55 MB) was without compression.

**D73. Text read from pictures is kept apart from the item's own text.** It lives in a `recognized_text` table (one row per
picture, with the model id and the mean CTC confidence) added by schema step 4 (`Schema.MIGRATIONS[3]`, version 3 to 4), after
the source keys of step 2 (D28) and the transcripts of step 3 (D53), which are unchanged. The item's text stays what the user
captured; search, vectors, extraction, sensitivity and cards read both through `AnalysedText.of(item)`. A new reading replaces the
old one for that picture; forgetting the item, and forgetting everything, deletes the rows (tested on a file database). Tested
migrations: a populated schema-3 database with a voice note, its transcript and a queued picture reaches version 4 with all of
it, and a schema-1 database still reaches the latest version.

**D74. Unpinned models need the hash typed.** Until a file is pinned, the import shows the computed SHA-256 and the
publisher's page and asks for the first 8 characters, so accepting is a deliberate comparison rather than a tap. Installed files
are content-addressed (`<id>-<hash prefix>.<format>`), switched on by an atomic rename after a second hash, and listed in an
`installed.json` that records how each was trusted. Files live in `noBackupFilesDir/models` and are deleted with the memory. The
same folder holds the speech directories of D54; the import's clean-up of crash leftovers deletes plain files only, never those.
Speech is not joined to the import yet (`docs/models.md` says what joining takes). *Superseded by D79: speech is joined and there
are no speech directories.*

**D75. The optional e5-small sentence embedder is not in this version.** It would add a model of about 120 MB (int8), a
SentencePiece tokenizer to write and test, a re-embedding of every item, and a second vector space next to the lexical one,
with no phone to measure speed or quality on. The lexical vectors stay. It can be registered later as one more entry in the pin
table.

**D76. Text read from a picture is part of the item's text for linked apps.** The full-text column that search snippets quote
holds the item's text and its OCR text, so a linked app's search can return either. Rather than strip OCR text from what linked
apps see, it is treated as the item's text: the same data class and grant decide, and because the OCR text goes through the same
sensitivity check, an item whose picture shows an OTP becomes sensitive and needs the `sensitive` class. `memory.get` returns the
item's own text only. A test (`LinkOcrTextTest`) checks that an app without the class gets none of it.

**D77. Pictures are decoded small, long screenshots in bands.** The detector never uses more than 2000 pixels on the long side,
so a picture is decoded at that size at most (ImageDecoder with a target size from Android 9, which also turns it upright from
its EXIF orientation; on Android 8 power-of-two sampling plus scaling while decoding, and the orientation read with
androidx.exifinterface). A picture more than 2.5 times taller than wide is read in square bands overlapping by a tenth, each
decoded on its own; each band owns the rows up to the middle of its overlaps and boxes found twice are dropped. Shrinking a long
screenshot whole would make its text too small to find, and decoding it whole would not fit in memory on a small phone. Very wide
pictures (panoramas) are not cut and are read shrunk.

**D78. A model that does not fit is refused, and only a broken picture fails a job.** A recogniser's class count must equal its
list plus blank and space; otherwise no text is decoded, the pair is recorded as mismatched and OCR is not offered with it, so a
wrong dictionary can never store shifted text. Each model is opened once after import to learn this early. A model that cannot
be loaded, or that fails while running, ends the run with every job still queued and no try counted, and only a failure that is
not about memory marks the file broken. Problems of one picture (too little memory, a missing or damaged file) count a try, 3 at
most, so they neither block the queue nor loop. Failed OCR jobs go back to the queue when the installed models change.

## 2026-12-12 (speech joins the model import)

**D79. Speech opens the import's own files; there are no speech directories.** Each Whisper file is an entry of the pin table
(`speech-whisper-{base,tiny}-{encoder,decoder,tokenizer,generation-config}`, `"model"` naming the model, MIT, no hash), imported
like an OCR file: pinned path exact size and SHA-256, unpinned path the typed first 8 characters of the hash, recorded in
`installed.json` and the audit log. `ModelFiles.file(id)` hands the speech code the inventory's content-addressed file, so there is
one place for model files, one hash check, one atomic switch, and remove and "delete the memory" already cover speech. The other
option, the inventory materialising a `<model id>/` folder with the publisher's names (by copying or linking), was rejected: a second
copy of up to 300 MB, or links whose targets can change, and a second layout that remove, clean-up and delete-all must keep in step.
Removing a speech file never touches an OCR file and the reverse (tested on the JVM and on the emulator); importing or removing a
speech file is no reason to put failed OCR jobs back in the queue, so that key counts OCR files only. An import arms only the
charging job of a kind with work waiting (before, any import armed the OCR job).

**D80. `whisper.json` is dropped.** It was the one file the speech code read that no pin covered (D58), and with content-addressed
files there is no model directory to put it in. A different export (other names, a split decoder) now needs its own entries in the
compiled pin table, so a new build anyway; the code keeps a `decoder-with-past` role for that day. The path-name rule moves to the
inventory: it hands out only names of the form `<id>-<16 hex>.<format>` that its record gives and that match the entry, directly
in its folder (tested with records pointing outside it).

**D81. One lock for heavy model work.** Whisper (job 4203) and OCR (job 4204) share the charging constraint, and each loads tens to
hundreds of megabytes of native memory; on a 2 GB phone both at once risk a native out-of-memory kill. `ModelWorkLock` (in `:core`,
tested on the JVM with threads) lets one kind hold the models at a time; the same kind shares (its runner serialises it). A job of
the other kind waits on a monitor that is woken when the holder lets go, when Android stops the job, or when the memory locks: no
polling, no wake lock, no timer. Stopped while waiting, it has read and counted nothing (OCR ends its run as `NotReady`) and asks to
be run again. A tap ("Transcribe now", "Read text now") goes before waiting jobs and asks a running job of the other kind to stop
at its next step; that job leaves its work queued with no try counted and asks JobScheduler to run it again (`jobFinished(true)`).
The first opening of newly imported files (a check) takes an **exclusive** hold, shared with nobody, not even its own kind:
otherwise a check could load base next to a running tiny, or open the model a cold-started job 4203 is opening. Rejected: ending the second job at once and re-arming it when the
first is done (a race with JobScheduler's own bookkeeping of the job that just ended, for no gain).

**D82. A model's hash is computed again just before it is opened.** The size check at every status read does not see bytes that
changed in place. Before ONNX Runtime parses a speech or OCR model, its SHA-256 is computed again from its bytes, once per stored file
per process (again if its modification time changes); a file whose bytes no longer match is not opened and shows as damaged until it
is imported again. Cost: hashing the whole model once per process (base int8 is expected to be under 100 MB; the ceilings allow 300 MB), a second or
two per 100 MB on a phone (not measured).

**D83. A speech model's files are checked against each other when first opened together.** The import cannot tell base's encoder
from tiny's, or an English-only (`.en`) model from a multilingual one. When the files of a model are first opened together (after
the last one is imported, at start, and at every run), the shapes the sessions declare are compared with the model: 80 mel bins,
encoder width, the decoder cache's layers, heads and head size; a decoder that writes exactly as many tokens as the tokenizer has;
`<|en|>` and `<|hi|>` in the tokenizer. English-only models cannot be told by their language tokens (their tokenizers list all of
them too, every special id one lower), so a decoder writing 51,864 tokens, or a tokenizer whose `<|startoftranscript|>` is not 50,258,
is refused as English-only. A tokenizer without the 1,501 timestamp tokens (older tokenizer files) is refused too, as its size differs
from the decoder's; supporting one would need the timestamps handled by id. Metadata only, nothing runs. A mismatch shows the model as "these files do not belong together" and it is not used; a file
the runtime (or the tokenizer parser) refuses shows it as damaged. Recorded per set of stored files, so any new import is checked
again; a failure for want of memory is never recorded. Which dimensions the real exports declare is not verified; an open dimension
is not held against them.

## 2026-12-12 (export, import and recovery)

Numbered from D90: main uses D25 to D31, D50 to D62 and D70 to D78, and D79 and up are taken by a branch in flight, so starting at D90 keeps the numbers from colliding when they are merged.

**D90. One versioned export file, encrypted under a key from the recovery phrase.** `ENGX`, a format byte and a short plain-text
header (format, schema, time, random export id, key derivation, key check) followed by one STREAM-AEAD body (the 64 KiB chunk format of
attachments) whose every chunk also authenticates the whole header. The export root is HKDF-SHA-256 of the phrase's entropy under its
own label (`engram/export-root/v1`); the body key is HKDF-SHA-256 of that root with the export id as salt and the label
`engram/export/v1`. The root is deliberately not the recovery key (`engram/recovery/v1`), which is the AES-GCM key of the vault's
recovery wrap `mk.rec`: one key, one use. It is never the database or file key either. (An earlier draft of this branch derived the
export key from the recovery key; it was changed before the format shipped, so format 1 has only the separated derivation.) The body is length-prefixed records (event log, items, people,
corrections, consents, card states, files in 64 KiB pieces) so it can be streamed both ways and reused later by a sync (none is built).
The check value in the header tells a wrong phrase from a damaged file. Format 1 is fixed at database schema 5 (D103 came before format 1 shipped): the header always
says 5 and a reader refuses any other schema, telling an older file from a newer one. A test walks every table and column of a
migrated database and fails unless each is exported or left out on a list with its reason, so a migration cannot drop data from
exports unnoticed. See docs/export-format.md.

**D91. The phrase is typed at export time.** (Superseded by D106 for a memory that keeps its backup words; still how a memory made by 0.1.0 exports.) The vault keeps neither the phrase nor anything made from it after setup (D23), so there
is no "already unwrapped" recovery key to use. Keeping one would make every unlocked session able to write a file that opens with the
phrase alone. Instead the person proves who they are (biometric or screen lock), types the 17 words, and Engram checks them by
unwrapping its stored recovery copy of the master key and comparing it with the open master key (constant-time) before it asks where to
save. The export root lives in memory from that check to the end of the export, and is zeroed then or when the memory locks. The typed
phrase itself is a Kotlin `String` in the text field and cannot be zeroed (see the threat model); it is never saved. Once written and
closed, the file is read back from its place and authenticated from end to end before the export counts as done and is logged.

**D92. Restore goes into a new, empty memory only.** No merge (two event logs and two sets of corrections have no obvious right answer)
and no replace of a memory that holds anything (one mistyped tap would destroy it). From the first screen, "Restore from an export"
makes a new vault whose recovery wrap uses the export's phrase, so the same 17 words open the restored memory, and counts the phrase as
checked. From the Privacy screen the option exists only while the memory is empty (nothing kept, nothing waiting): it deletes that empty
vault and opens the restore step. The phrase is checked against the file before any vault is made; a restore that fails for any reason
rolls back and deletes the new vault.

**D93. A restore never switches a capture source on; it switches every one off.** Every capture source except a note typed in
Engram (which needs no switch) is set off at the end of a restore, whatever the export says: screenshots, notifications, calendar and
other apps, voice notes, and also the share sheet and the tile, which a new memory would have on. So the restore screen's sentence
"every way of capturing starts off" is true as written; a test checks every source, and an app test checks that every switch the app
shows is in that list. Every consent row of the export comes back, off: one app's notifications, one calendar with the identity it
was given for (D31), so the lists still show them and the person can switch them on again; a calendar whose id now means another
calendar on the new phone shows as "needs choosing again". Approvals of other apps are not exported. The person switches sources
on again on the next setup screen, each through its own permission flow. The audit log and the counters are not carried over (they
describe the old phone); the restore itself is written to the new audit log, and an export to the old one.

**D94. Derived data is made again, not imported.** Full-text rows, vectors, automatic facts and links and the cards are rebuilt by
running the same analysis as at capture; only what the person made or judged (confirmed, corrected, rejected facts and links, renames
and merges, promises marked done), and what a source or a model produced that analysis cannot make again, is taken from the file:
the facts a calendar stated about its events, items' source keys and fingerprints (two items with one key are damage), the hashes of
keys forgotten one by one, transcripts and text read from pictures, blank readings included (the analysis and the full-text rows
read them; only a file never transcribed or read waits for a model again). A calendar key is made of the phone's own calendar id and
event id (`calendar:<calendar id>:<event id>:<start>`), so it only holds on the same phone: restored there, a calendar read updates the
restored items in place and a forgotten event stays forgotten; on a new phone the ids differ, so the events are read again as new
items next to the restored ones, and a forgotten event can come back. The restore screen says so. Keying on the calendar's identity
and the event's UID instead is a later change; it needs a new key format. Derived rows of the rules found in a file are skipped.
Card decisions are matched to
the rebuilt cards by an anchor (the item, the promise's words, the booking's value and position). Cost: a restore takes as long as
analysing every item once, and a card whose anchor changed with a newer extractor comes back as new.

**D95. A system screen opened by Engram is not "leaving" for up to two minutes.** The file picker for an export or a restore and, where
the in-app biometric prompt cannot be used, the screen-lock confirmation screen put another activity on top of Engram. With "lock at
once" chosen, that would lock the memory before the picker returned. While such a screen is open the auto-lock waits at least two
minutes; locking on screen-off still applies, and leaving Engram any other way is unchanged. The biometric prompt (Android 11 and up)
is drawn over Engram without stopping it, so it gets no grace. When the system screen answers while Engram is still in the background,
the two-minute timer is replaced by the person's own delay counted from when Engram was left (or the lock falls at once when that is
used up or the delay is "at once"); a picker that cannot be opened ends the grace and says so. The timing is a plain class
(`LockTiming`) with its own tests. During the export itself the normal auto-lock applies, and a lock stops the export and
deletes the unfinished file.

**D96. Forgetting does not reach an export, and Engram says so.** An export is a copy handed to the person; Engram cannot find or
delete it later. The Privacy screen says, next to the export button, that a later forget does not reach a file already made, and the
threat model lists it. A test proves both sides: an export taken before a forget restores the forgotten item, one taken after does not.

**D97. A restore holds the inbox, and replacing an empty memory asks for the screen lock.** Between making the new vault and the
restore's own "is it empty" check, a share from another app could land in the memory and make the restore fail (and the capture be
deleted with the failed vault). So while a restore runs, the new vault's sealed inbox is not drained. What arrived meanwhile is not
filed later: when the inbox is opened after the restore, every source is off (the restore has just switched share off too), so the
store refuses it and the envelope is deleted; the person shares it again. Deleting an empty memory from Privacy to restore in its place asks for the screen lock (or fingerprint, face)
first, like the export does.

**D98. Models are not in an export.** The OCR and speech models live as plain files in `noBackupFilesDir/models`, outside the encrypted
memory, and are public files anyone can get again; putting hundreds of megabytes of them in every export would make exports slow and
large for nothing. After a restore the person imports them again on the new phone; the export and restore screens say so. What the
models already produced (transcripts, read text) is in the export, so nothing has to be read again unless it never was.

## 2026-12-12 (simpler app)

Numbered from D100, after the export decisions (D90 to D98).

**D100. One first screen, and backup words that can be shown again (supersedes D23).** The first run is one screen: the name, "Keep
what matters. Only on this phone." and "Start". Start makes the vault and opens Home; there is no phrase to copy, no check of three
words and no list of sources (each source stays off until it is switched on in Settings, with its own permission flow). With no
screen lock the screen says so in one line and Start still works (D20). The 32 bytes behind the 17 backup words are kept in the vault,
sealed (AES-256-GCM, AAD `engram/backup-words/v1`) under a key derived from the master key (HKDF label `engram/backup-words/v1`),
in `vault/words.sealed` next to the recovery wrap `mk.rec`. So they can only be read while the memory is open. Settings > Backup shows
them only after a fresh check of the screen lock (biometric or device credential; with no screen lock at all, after a tap, D20), and
only while they still open `mk.rec` to the open master key, compared in constant time: words that no longer match are never shown.
Screenshots are allowed on that screen while the words are shown (people want to save them); the screenshot watcher never files
one taken while they were shown or within 30 seconds after (the times they were on screen are kept, as numbers only, in memory and in
plain preferences, renewed every minute, so a process that dies with them on screen stops skipping after two minutes). Pausing the
app hides them, and the window is made secure on that pause whatever D101 says, so the recents picture is blank on every version
(Android 13+ also has `setRecentsScreenshotEnabled(false)`); leaving the screen hides them too. A screen that has no prompt to show
(no FragmentActivity) fails the check unless Android says the phone has no screen lock at all: a missing prompt is never a pass. Copy
puts them on the clipboard marked sensitive (the extra `android.content.extra.IS_SENSITIVE`, set on every version; Android 13+ honours
it) and, after a minute, clears the clipboard only if it still holds Engram's clip; when Android does not let Engram look (it is in the
background), the clearing waits until Engram is in front again and the clip is still its own, so something copied since is never
wiped. The screen says "Anyone with these words can open a copy of your memory." A quiet Home card, "Save your backup words", stays
until the person taps "I saved them"; "Not now" puts it away for 30 days, then it comes back. A vault made by 0.1.0 keeps no words.
Settings > Backup says so plainly (Engram did not keep them; it does not say the memory has none) and offers "Type your words to keep
them": the typed words are checked as an export checks them (they must open `mk.rec` to the open master key) and only then sealed
in. Recovering such a vault with the typed words keeps them too. "Make new words" first warns that the old words stop opening this
memory and that exports made before still need them, and asks to confirm; then the master key is wrapped again with new words (since
D139: a new master key, so that the old words open nothing made afterwards). Forget
everything also makes new words (an export made before still opens only with the old ones), and deleting the vault deletes them.
Cost: anyone who has the unlocked phone and passes its screen lock can read the words; before, nobody could, the person included
(threat model).

**D101. "Hide Engram in screenshots and recent apps", on by default.** (Superseded by D261: off by default.) A switch in
Settings > Privacy sets FLAG_SECURE on the main screen and the quick-capture sheet, live. It is on for a new install and after the vault is
deleted. Off, screenshots and the recents picture show Engram. Some screens stay secure whatever the switch says: the approval of
another app (LinkApprovalActivity and its dialogs, against tapjacking and screen capture by the app asking), and every field where
the backup words are typed (restore, recovery, the export of a memory without kept words). The Backup screen is the one exception
the other way (D100).

**D102. Home has two tabs, Settings sits behind a gear.** "For you" opens first: reply-owed, follow-up and travel cards, dates found
in captures in the next two weeks, and open promises the person made, each with its one-line reason. "Everything" is every capture,
newest first, grouped by day, with filter chips (screenshots, pictures, voice, notes, notifications, people). The search field sits on
top and covers both. The Timeline, Search, People and Privacy tabs are gone; people open from the People chip and from items. Settings
has five pages: Sources, Backup, Models, Privacy, Forget; the longer explanations are folded. The "Add" button opens a sheet with Note,
Voice and Picture: a picture comes from the system photo picker (no storage permission), with an optional typed note kept in the same
item, and is filed as a CAMERA capture, which now has its own switch ("Pictures you add", on by default like the other things the
person does by hand). An unfolded phone (any window that is not compact by WindowSizeClass) shows the list beside what is open.

**D103. Every capture gets a title and a one-line summary, made on the phone by rules (schema 5).** In `:core`, `GistRules` makes them
from the text and the facts found in it, in this order: a booking ("Flight to Delhi · Mon 9:40"), a promise ("You said you'd send the
deck to Riya"), a question ("Riya asked about Friday"), a date ("Dentist · Thu 4 pm"), else the first meaningful line, with Hindi
templates for Devanagari text and tests in English, Hindi and Hinglish. They are stored (`items.auto_title`, `auto_summary`, `gist_v`,
added by `MIGRATIONS[4]`, so `Schema.VERSION` is 5) and made again whenever the item is analysed again, a fact is rejected or restored,
or a person is forgotten. Items kept before schema 5 (or by older rules, `gist_v`) get theirs after the unlock, in the background on
the vault's worker thread, 50 at a time, holding the store's lock for one item at a time; opening the memory does not wait for it.
The person's own title and summary (`items.title`, the new `items.summary`) are corrections and are never
written by the rules. Search covers all four. Export format 1 carries `items.summary` and leaves the rule-made columns out on purpose
(they are made again by analysis after a restore); `FORMAT1_SCHEMA` is 5. Format 1 has not shipped, so the format number stays 1.

**D104. "Remind me" posts the only notification Engram ever posts** (until the morning brief and night review of D160). On an item, "Remind me" offers later today, tomorrow at 9 and next
week. It sets an inexact `AlarmManager` alarm (`set`, RTC_WAKEUP; never exact alarms, `SCHEDULE_EXACT_ALARM` and `USE_EXACT_ALARM`
are refused by the manifest check) and, when it is due, posts one notification on a "Reminders you set" channel at default importance:
"You asked to be reminded. Tap to see it." with private visibility; nothing from the memory is in it. Tapping it opens the item once
the memory is open. `POST_NOTIFICATIONS` is asked for (Android 13+) only the first time a reminder is set, after a short dialog. The
reminder book (item id and time, nothing else) is a plain preferences file outside the vault, because the alarm has to fire while
Engram is locked. Every forget, by any path (the person, a linked app over Cosmos Link, a source), tells the app which items went
(`Forgetter.onForgotten`), and their reminders and any reminder notification on screen (tagged with the item id) go; the next unlock
also drops reminders of items that no longer exist. Deleting the vault clears the book and every notification of Engram's. The
alarms are set again after a reboot and whenever a reminder is set (a force stop drops them), not at every start of the process. The
item screen reads the reminder time with the rest of the item, off the main thread. "Add to calendar" opens the calendar app's new-event screen (`ACTION_INSERT`; Engram writes nothing and needs no
permission), and "Open link" opens an http or https address found in the item in the person's browser. Nothing happens without a tap.

**D105. Screenshots of the screens are drawn on the JVM.** Robolectric 4.17 (MIT) in native graphics mode with Roborazzi 1.81.0
(Apache-2.0) draws the stateless parts of each main screen with made-up data, in light and dark, on a phone (411 x 891 dp) and an
unfolded phone (841 x 701 dp), into docs/screens. The tests run only with `-Pscreenshots`: they download an Android runtime of about
200 MB from Maven Central, so they are not part of CI. Robolectric 4.18 needs a native runtime jar that Maven Central would not serve
here (HTTP 429), so 4.17 is used. docs/screens/README.md says how to make them again.

**D106. An export is keyed by the kept backup words; restore stays on the first screen (supersedes D91).** Since D100 the vault keeps
the words, so after the screen-lock check an export takes the export root from them (`HKDF(entropy, "engram/export-root/v1")`,
exactly as from typed words; a test checks both give the same key) and the person types nothing. A memory made by 0.1.0 that keeps no
words still has them typed and checked as in D91. The first screen has a small "Restore from a backup" under Start, which opens the
restore screen of D92: a new phone has no kept words, so they are typed there, and the restored memory keeps them as its backup words.
Settings > Backup shows Restore only while the memory is empty. A restore still switches every source off (D93), the models note stays
(D98), and the two-minute grace of D95 is used only for system screens (the file pickers, the screen-lock confirmation and the photo
picker). The fields where words are typed are secure whatever the screenshot switch says (D101).


**D110. AI comes from Atom, off by default, in three plain modes.** *(Superseded by D370 and D372: one switch, "Use Atom's AI", on by
default, on-device only; the cloud mode and "Include personal items" are gone. The status words and the `ai_setting` audit rows stay,
on the page of D373.)* Engram ships no language model. Settings > Privacy > "AI from
Atom" is Off, "Only Atom's on-device models" or "Also Atom's cloud model"; the cloud mode needs a confirmation that says the items
may leave the phone through Atom (since D174, only work the person confirmed their company allows). A second switch, "Include personal items (notifications, messages)", is off by default. The
section shows Atom's state in words: not installed, no AI for other apps (an older Atom), not the real Atom (another signing key),
or ready with the models Atom names. Every change of these settings is an audit row (`ai_setting`). Atom does not offer the AI role
yet, so with today's Atom the section says "no AI for other apps" and nothing is sent.

**D111. The AI provider role is an addendum to Cosmos Link v1.** spec/cosmos-link-v1-ai.md adds a role any Cosmos app could offer:
the meta-data `io.github.namanwtf.cosmos.AI` = 1 on the Link service, `ai.info` (models, on device or cloud) and `ai.generate`
(task, instructions, data items, question, privacy, `max_output_chars`, `deadline_ms`) over the same AIDL and JSON-RPC, with errors
`not_available`, `cloud_refused`, `busy`, `timeout`, `too_large`, `user_disabled` (and Link's own `not_allowed`, `approval_required`).
It states what a provider must do (treat data as untrusted, return text only, keep nothing, honour `on_device_only`, ask its user
before a new caller, log, check the caller, no background work) and has a checklist. Section 5 says what Engram does; it is
informative, not part of the contract. Section 7 of spec/cosmos-link-v1.md points to it.

**D112. The provider is checked by package and certificate, and bound only for one request.** *(Still true for a tap's request. The
binding for `ai.info` is adjusted by D373; the digests of captures share one binding per batch while Engram is open, D390, with every
other guarantee here kept.)* The client finds services for the
Link action whose meta-data offer the AI role, takes only Atom's package from the pinned allowlist (config/cosmos-trust.json, the
same `ATOM_CERT_SHA256` fingerprint), compares the signing certificate SHA-256 before binding and again once connected, binds the
explicit component, sends `initialize` and one request off the main thread, stops waiting at its deadline (45 s by default, never
more than 60 s of binding), and unbinds in all cases. The binder calls run on two daemon threads shared by the whole process: a
binder call cannot be interrupted, so a provider that never answers keeps a thread until its process dies, and with two it can keep
at most two; later requests then wait in line and end at their own deadline, abandoned before anything is sent. The binder calls run on their own thread; when Engram stops waiting (deadline,
Stop, a setting changed, a lock) the exchange is marked abandoned under a lock before the unbind, and the request is sent only if it
was not, so a late `initialize` never lets the items go after Engram gave up. The provider's identity is checked by package and
certificate through the package manager, before binding and after connecting, not by the UID behind the binder: Android has no
client API for a bound service's UID. The remaining gap (the package replaced between the second check and the call) needs a
reinstall that drops the binding, or root, which the threat model already leaves out. A package has exactly one Cosmos Link
service with PROVIDER = 1 (now said in the spec); a package with two is not used as an AI provider. No polling, no wake lock, no foreground service, no binding kept between taps.
A debug build also trusts `io.github.namanwtf.atom.debug` signed with Engram's own debug key, behind BuildConfig.DEBUG_TRUST, and
lists that package in `<queries>` only in the debug manifest. tools/ci/check_trust_asset.py allows that extra query only for a debug
APK and fails a release dex that carries the debug entry's name ("atom (debug build)") or the debug package name.

**D113. Every AI request is an audit row without content.** *(Adjusted by D370 and D371: the data class is always `on_device_only`
now, and `begin` re-checks "sensitive, a call or a stay" instead of the personal switch; old `allow_cloud` rows stay readable.)*
Action `ai.generate`, actor the provider's package, data class the
privacy mode (`on_device_only` or `allow_cloud`), the number of items, and a detail line: task, characters sent, where it was
answered (on_device or cloud), the result (ok, an error name, cancelled, or pending) and the ids of the items sent; for `privacy_broken`, where the provider said
it ran. No question, item text or
answer is written. A tap that has nothing it may send (only sensitive items, or only personal ones with the switch off) stops in
Engram before Atom is looked for and writes no row; from the moment Atom is looked for a row is written, with item ids only if the
data was handed to the provider (so "not installed" or "not the real Atom" rows carry none). The row of a request that reaches
Atom is written before anything is sent (result `pending`, with the ids about to go) and updated with the result; when it cannot be
written (Engram locked, or a database error, told apart on screen) nothing is sent, and a row left `pending` by a lock is read as
"sent or about to be sent; no result was recorded". Writing the row and remembering it cannot be cut in half by Stop, and the
result is written even if the request is stopped just then, so a request has exactly one row. `begin` runs under the store's lock
and checks that every item of the plan still exists: an item forgotten after the plan was made means no row and the error
`forgotten`, and nothing is sent. It also applies the plan's rule again to the items as they are then: an item marked sensitive since,
or now personal while that switch is off, means no row and the error `changed`. The watch is released when the request ends,
whatever happens to its result; a call still waiting for a thread when Engram gives up is dropped before it starts, so not even
`initialize` reaches the provider. From then on the request is watched: the forget marks it inside its own transaction, and the
client asks right before it hands the items over, under the same lock as the deadline check, so a forget before that moment means
nothing is sent (the row ends `forgotten`, without ids). What is left is a forget that starts after that check, while the items are
already crossing the binder: they were sent, and the forget removes the id from the row as below. The Audit screen shows
these rows in plain words, and the new value of every `ai_setting` change. Item ids are ULIDs and carry the item's creation time, so
the forget (`Forgetter.forgetItems`, every forget path goes through it) removes the forgotten ids from every `ai.generate` row in its
own transaction; the count of items sent stays (tests check both, also for a request still running during the forget). Other audit
rows hold counts, not ids. `open_in_atom` is counted with the reads per app. No schema change: the existing audit table is used.

**D114. What is sent, and how it fits.** *(Adjusted by D371: personal items are no longer held back by a switch; they go to Atom's
on-device model only. The sizes, the cuts and the 8-item limit stand.)* Never a sensitive item. "Personal" for the AI switch means
what other people wrote: a
notification, a message, an incoming item or anything with a sender; that is what the switch holds back by default. (Engram's own
sensitivity rules call almost every capture "personal", so that class would leave nothing to send.) Each item goes as id, kind,
time and text (title, text, text read from pictures or voice notes). At most 8 items and about 24 KB of JSON: the budget is shared
out evenly, each item is cut at a word or at least a whole grapheme (never inside UTF-8, a surrogate pair, a combining mark, a
virama, a ZWJ sequence or a flag), cut items are marked `truncated`, and the encoded request is measured again before sending.

**D115. Ask, Draft reply and Summarize: text out, nothing done.** *(Adjusted by D370, D371 and D373: no cloud answer is shown, the
saved answer's personal key only keeps it from making a person or a card, Ask and the card buttons show only with the switch on and
Atom on the phone, and Settings asks Atom for `ai.info` once per run when the page is shown.)* Search has an "Ask" button when AI is
on: Engram runs its own
search for the question, sends the top 8 allowed hits with the `answer` task, and shows the answer with "Answered by <model> on this
phone" (or "in the cloud via Atom") and the items it cites as chips. Citations that name no item that was sent are dropped. The
answer is not saved; Save makes a typed note through the normal capture path, with the question as title (cut on a whole
character) and "from Atom" in the text, which is forgotten like any note. When any item that was sent was personal, the note is
marked personal too (a reserved conversation key, so no person and no card is made of it) and is not sent again while that switch
is off. A changed search clears an answer to the old question (the same words, ignoring case and spaces at the ends, keep it). Ask and the card dialog each have their own request, so stopping
one leaves the other, and changing the mode or the personal switch stops both. Settings binds Atom for `ai.info` only on "Check
again" or when AI is first switched on; opening Privacy reads the package manager and shows the last answer. A reply-owed card offers "Draft with Atom" (the draft is shown with Copy only); follow-up and
trip cards offer "Summarize with Atom". Answers are cleaned of control and bidi-override characters and cut to the task's limit;
links in them are not made clickable and nothing in them is run. The instructions ask for the language and script of the question
(English, Hindi in Devanagari, or Hinglish); whether a model follows that is up to the model.

**D116. "Open in Atom" is a plain share.** An item's menu has "Open in Atom" when Atom is installed, passes the package and certificate
check, and has a screen for shared text: `ACTION_SEND`, `text/plain`, with Atom's package set. It is not offered for sensitive items.
The first time, a note says the text goes to Atom and Atom's rules apply from there. The package and certificate check runs again
at the tap, and the share is made only if it still names the same package and its audit row was written. The note counts as seen
once the share screen has opened. It needs no AI role, so it is the one AI feature
that works with today's Atom. It is an audit row (`open_in_atom`).

**D117. A fake AI provider lives in the debug build only.** For instrumented tests, app/src/debug has a non-exported
`FakeAiProviderService` that answers `ai.info` and `ai.generate` (a local or cloud answer, `busy`, a slow answer, or a slow
`initialize`), and refuses to bind until a test switches it on. It answers its own debug action, not the Cosmos Link action, so
Engram's package keeps exactly one Link service in debug builds too (the first version listed it under the Link action, and the
Link instrumented tests, which expect one service, failed on the emulators); the tests give the client that action. It cannot
live in the test APK: that APK's services run in their own process, where the test cannot see what the fake received. It is not in the release source set, so it is not in a release APK, and the manifest check stays
green because it is not exported. The tests bind it through the real client: found, checked, called, unbound; a provider with
another key is never bound; a release-like build with no fingerprint trusts nothing; a cloud answer to an on-device request is
refused; the deadline unbinds; nothing is sent after the deadline or a cancel, even when `initialize` answers late; nothing is
bound when the audit row cannot be written. They are compiled with the other checks and run by the e2e workflow's emulator; they have not run
here (no emulator).

**D118. The release workflow passes every app's fingerprint.** The "Build and sign the release APK" step and the workflow's
environment passed only ENGRAM_CERT_SHA256 and VALENCE_CERT_SHA256, so a release build pinned no key for Atom, Orbit or Kaon (they
were trusted by nobody). They now pass ATOM_CERT_SHA256, ORBIT_CERT_SHA256 and KAON_CERT_SHA256 too (repository variables), and
tools/ci/test_check_trust_asset.py fails if any certVar of config/cosmos-trust.json is missing from that step.

## 2026-12-13 (setup guide and source health)

**D120. "Set up Engram" is one list in Settings, and a quiet card on Home until it is done.** The first run stays one screen
("Start", D100); setup comes after, at the person's pace. Settings > "Set up Engram" lists every step with a one-line reason and its
status: done, needed, not possible on this phone, or coming. The steps: choose sources; for each chosen source that needs an access
(screenshots, notifications, calendar) that access, through the same guided flow as Settings > Sources (`SourceSwitches.fix`, with
the restricted-settings explanation for sideloaded installs); notification apps when none is picked; notifications (for reminders now
and for the morning brief and night review that come later, explained before Android asks; if Android will not ask again, a short
dialog opens the app's notification settings); "Let Engram run in the background" (D121); the maker's own settings (D123); models
(opens Settings > Models with their state; "not possible" when the phone has too little memory for any); automatic backup to a
folder (shown as "coming" until the backup part of the program reports its state through `SetupFacts.backupFolder`); a screen lock
(`KeyguardManager.isDeviceSecure`, opens Android's security settings); the backup words (opens Backup). Nothing is forced and no
step blocks another. Home shows "Set up Engram, n of m steps done" while a step is needed; "Not now" puts it away for seven days.
The rules (`SetupGuide`) are plain Kotlin, tested on the JVM.

**D121. Engram asks for REQUEST_IGNORE_BATTERY_OPTIMIZATIONS.** Engram's only background work is the screenshot job (a JobScheduler
content trigger) and the notification listener. Phones that stop background apps (MagicOS on the owner's Honor, MIUI, ColorOS,
Funtouch, One UI) stop exactly these, and then nothing is kept while the person believes it is. The permission lets the guide show
Android's own one-question dialog ("Let app always run in background?") for Engram; without it the person has to find Engram in a
long list of all apps. It is a normal permission: it grants nothing until the person says yes, the dialog is shown only when the
person taps the step and after Engram says why in its own words, and the state is read again from `PowerManager` every time the
screen comes back. If the dialog cannot open or the person said no once, the step offers Android's battery-optimisation list
instead. It brings no wake lock, no foreground service and no polling (the manifest check still forbids those) and nothing runs more
often because of it. tools/ci/manifest_check.py lists it with this reason. If Engram is ever published on Google Play, Play's policy
for this permission must be checked first; the list fallback works without it.

**D122. Source health: "probably stopped by the phone" first, then "unusually quiet", computed on demand.** `:core`
`health/HealthCheck.report(signals)` gives a `HealthReport`: per watched source (each enabled passive source that keeps things by
itself; notifications per enabled app) its rhythm, and the problems in this order:
1. *Access lost*: the source is on but Android's access is gone (fix: the source's guided flow).
2. *Listener stopped*: notification access is granted but the listener is not connected (the process notes the connect and
   disconnect callbacks; a process younger than 20 seconds is given the benefit of the doubt). Fix: ask Android to rebind it.
3. *Job stopped*: the screenshot job is missing although it was armed in this boot (the boot count of `Settings.Global` tells a
   reboot apart from a phone that cleared Engram's jobs; switching the source off forgets the count, so switching it on again is not
   a loss), or a screenshot newer than the job's last run has waited more than 15 minutes. A loss counts for a day, and only until the
   job has run again after it; turning battery saving off or "I changed these" in the maker step settles it. Fix: the background
   steps of the guide.
4. *Restart missed*: the phone restarted more than 10 minutes ago and Engram's boot receiver has not run for it (the phone probably
   blocks auto-launch; screenshots then wait until Engram is opened). The receiver notes its run even when the app's own start has
   already armed the job. Fix: the maker's app-launch page.
5. *Unusually quiet*, from the item log (`items.created_at`, the real time of each capture), never from a timer. Built so that a
   healthy source is almost never called quiet: a false alarm costs trust, a real stop is caught a little later instead.
   - A source needs 7 days of history and 10 captures. Its rate is shown as the median of captures per day over the last 14 days.
   - Captures under 10 minutes apart are one burst. The silence runs from the last capture to now. The same wall-clock stretch is
     looked at on each of the 42 days before (a calendar day back, so a change of clock time does not shift it), when it lies
     inside the history and both its ends are on days of the same kind as now (weekday or weekend): a night is compared with nights,
     a Sunday with Sundays.
   - With at least 8 such stretches, the source is quiet when the silence is at least 6 hours and three typical gaps, the stretches
     held on average at least 4.6 bursts (a source behaving as before would have stayed silent this long with a chance under 1 %,
     e^-4.6), and at most one in ten of them was empty. With fewer, it is quiet only after two days and twice the longest gap it had.
   - A source switched on before the 56 days that are read, with nothing in all of them, is reported as silent for weeks, after
     the sources that are quiet now.
   - A simulation of healthy sources (a steady chat, a busy app, a slow app, a bursty app, screenshots) looked at every two hours
     for 25 days gave under 1 % false alarms when measured (QuietRulesTest fails above 2 %), where the first rule (85 % of at least 4 windows) gave about 13 %;
     the same simulation stopped on a Wednesday is caught within a day for an app with one an hour, within three days for the bursty
     and screenshot kinds.
   - Screenshot silence is not judged while the job is waiting and no screenshot waits for it: then none was taken.
   - "That's normal" on a quiet line holds that source's verdict until it keeps something new.
   - The calendar is listed but not judged: it is read only while Engram is open.
Quiet is not judged while captures still wait in the sealed inbox (shown as "checking"), and not for a source that already has a
problem higher up. The report is computed while Home or the guide is on screen: when it opens or comes back to the front and when the
memory changes meanwhile; five seconds after the last of them has gone nothing is computed (no work in the background). The morning
brief of a later part of the program calls the same `report`. Nothing is posted. Per watched source the report keeps two times in the
vault's meta table (not exported): the latest capture it saw, so that forgetting the newest items is not taken for a silence, and
the time of "That's normal". When the newest capture of a source is forgotten (even one no report has seen), the Forgetter sets that
time to the time of the forget, so the exact time of the forgotten capture is not kept. Forgetting the source or everything removes them, and a source that is no longer watched loses them at
the next report (tests prove both). Home shows one quiet line with the first problem and its one tap; the guide shows every source.

**D123. Maker settings come from one data file, and every page is resolved before it is opened.** `:core`
`resources/engram/maker-settings.json` lists, per maker (Honor, Huawei, Xiaomi/Redmi/Poco, Oppo/Realme/OnePlus, Vivo/iQOO, Samsung,
Asus, Meizu, Nokia/HMD, Tecno/Infinix/itel), the explicit activities of its app-launch and battery pages; `MakerSettings` matches
`Build.MANUFACTURER` first, then `Build.BRAND`. The app tries each page of the asked kind only if the package manager resolves it to an
exported activity, starts the first that works, and opens Engram's own App info page when none does. The words for each maker (the
switches to look for: on MagicOS "Manage manually" with auto-launch, secondary launch and run in background on) are string
resources. To resolve them on Android 11+, the manifest names the 16 packages of the table in `<queries>` (not QUERY_ALL_PACKAGES);
tools/ci/check_trust_asset.py fails when `<queries>` is not exactly the pinned Cosmos apps plus these packages. Engram cannot read
these settings, so the step is done when the person says "I changed these" (kept per maker). None of these pages has been tried on a
phone, the owner's Honor Magic V6 included: they come from public notes on maker restrictions and are not verified.

**D124. What setup and health keep, outside the vault.** The plain preferences (readable while locked, cleared with the vault) gain:
when the Home card was put away, the maker the person confirmed, whether the battery question was asked and whether battery saving
was off when last looked at, for the screenshot job the time it was found missing, the time it last ran and the boot count when it
was armed, and the boot count Engram was last started for. Times, counts and flags only; no content, no app names (the per-app times
of D122 are in the vault). The settings pages the guide opens get the lock's grace of D95, as the photo picker does, but five minutes instead of two: a maker's
app-launch dialogs take time.

## 2026-12-13 (calls and places)

Numbered from D140 (the block of this work).

**D140. Calls come from the call log, read while Engram is open.** A new source, `call_log`, off until it is switched on in Settings,
Sources: a short explanation, then Android's request for READ_CALL_LOG; refused for good, the settings advice. On a sideloaded install
on Android 13+ the call log can be a restricted setting that Android refuses without a dialog; the restricted-settings help is shown
only when that block is detected (Android 13+, installed from a file, and the app-op `android:access_restricted_settings` not
allowed for Engram); when Android does not say, a refusal is shown as a plain refusal. Each call is one item (kind `call`) with a row
in `calls`: the number, the name the dialer cached (`CACHED_NAME`), which way (incoming, outgoing, missed, declined, voicemail;
blocked calls and calls answered on another device are not kept), when, how long, and how the number was presented
(`NUMBER_PRESENTATION`): a withheld, unknown or payphone number is shown as "Hidden number", "Unknown number" or "Payphone" and its
number is stored empty, never as the dialer's placeholder (`-1`, `-2`). Never the sound of a call. The log is read when the memory
opens, when Engram comes back to the front (at most once a minute), when the source is switched on, on "Read the call log now", and,
while the process lives and the source is on, when Android says the log changed (a ContentObserver: nothing polls, nothing runs in
the background). The cursor (in the encrypted `meta`) holds the newest call time, the highest row id seen and a floor: a read takes
the rows with `DATE >= newest - 10 minutes` or `_ID > highest id` (a long call is logged when it ends, after a later short one, with
an earlier `DATE`), but never before a day before the newest call seen (a dialer that restores years of call log with new ids
brings none of them back) nor before the floor, oldest first, at most 2,000 rows; the first read goes 30 days back. The source key
`call:<id>:<date>` makes a re-read a no-op and keeps a forgotten call forgotten. A call dated more than a minute in the future does
not move the cursor. Switched off during a read, the read stops without moving the cursor. Forgetting the source, or forget
everything, starts the cursor again at that moment with the floor there, so nothing from before is read back. No rule runs on a call
(what a source said, not text to read). The cached name stays in the call's row and the call item's own text (so Engram's own search
and the item screen find it); it is not the item's sender and never enters the people graph (D142). "Change name" on the item
corrects it (`name_by_user`), and a later read of the same call keeps the corrected name. Part 7 joins calls to people by name or
number in Engram's own screens. Missed calls of the last week with no call back after them are call-back candidates
(`LocalSources.callBacks`) for the people pages. A number that looks like a bank's short code, or a name with bank or OTP words,
makes the call sensitive. **For the owner to confirm:** Engram uses `CACHED_NAME` without READ_CONTACTS (the dialer wrote it into
the call log; READ_CONTACTS stays on the manifest check's never list). The name never leaves Engram's own screens (D142). Not
verified on a real phone: what each dialer app writes in `CACHED_NAME`, `TYPE` and `NUMBER_PRESENTATION`, and the restricted-settings
app-op on each Android version.

**D141. Places are stays, from location Android already has; no network location.** A new source, `places`, off until switched
on, asked in two steps: location while in use (Android offers precise and approximate together; either is accepted), then, on
Android 10+, location all the time (a stay ends when the person leaves, usually while Engram is closed). No Play services, and never
`NETWORK_PROVIDER` or the fused provider (both may ask a server where the phone is). Two settings (D147): **Passive only** (the
default) makes no request of Engram's own: a `PendingIntent` to a non-exported receiver gets the fixes Android already has for other
apps (`PASSIVE_PROVIDER`, throttled to at most one a minute and after a 30 m move), at no extra cost; the screen says plainly that
places can be missed when no other app asks for location. **Use GPS now and then** (off by default, needs precise location) adds a
`GPS_PROVIDER` request (satellites; Engram sends nothing, though the phone may download assistance data such as SUPL or
XTRA when the GPS starts) at most every 15 minutes after a 100 m move; the screen says it costs battery.
There is no service, no wake lock and no alarm, and Wi-Fi scans are never used (ACCESS_WIFI_STATE stays forbidden). A fix within
25 m and 5 minutes of the last one kept is dropped where it arrives. The receiver hands its work to one worker thread (`goAsync`),
never the main thread. Each kept fix is sealed to the inbox public key in a file of its own with a random 16-byte name
(`files/places`, at most 1,500; past that every other file in the middle is dropped, never the first, which holds the arrival of the
open stay, nor the newest), so it can be written while locked and read only while the memory is open. The detector (pure, in :core,
incremental) runs at most every 2 minutes after a fix while the memory is open, and at unlock and when Engram comes to the front;
each run takes the buffered fixes, updates its state and deletes them. Its state, kept in the encrypted `meta` (never exported), is a
summary of the open stay (first and last time, weighted centre, mean accuracy, count), at most one fix away that may be noise, and a
floor before which no fix counts; it does not grow with the stay. Rules: at least 10 minutes within 120 m of the centre (20 minutes
and 1.5 km with approximate location), fixes worse than 250 m (5 km) dropped, a single jump that comes back within 10 minutes
ignored, no stay longer than 7 days. A silence means "did not move": the departure is placed where the first fix away could have been
reached at 30 km/h with 5 minutes to spare, and never more than 12 hours after the last fix inside. A stay keeps only its rounded
centre (4 decimals, about 11 m), its accuracy, arrival and departure, and the place it falls in. The requests follow the switch, the
pause and the GPS setting: armed when the memory opens, when Engram comes to the front, at boot and when the source is switched on;
removed when it is switched off, paused until resumed (a timed pause stops only GPS, D146), forgotten, or the vault is deleted, and the buffer is cleared after they are removed.
Cost: a stay shows only after it has ended and the detector has run (a departure can wait for the next fix or the next unlock);
in passive-only mode, a place where no app asked for location is not seen at all. Battery: passive costs nothing; GPS now and then
wakes the GPS at most every 15 minutes. Not measured on a real phone. (Both changed by D433: the passive request is one fix in 5 minutes,
and GPS now and then is one short try at a time, no longer a standing request.)

**D142. Calls and stays never leave the phone, except in the encrypted export.** Owner decision. `LocalOnly` (in :core) names the
kinds and sources (`call`, `stay`; `call_log`, `places`), and every way out checks it: Cosmos Link search, get, open, forget and
cards leave them out (search drops the kinds from a request; `capture` from another app cannot make one), the AI role neither sends
them in `ai.generate` nor offers them to "Open in Atom", and the AI packer drops them whatever its caller passed. There is no Link
tool and no data class for them. They also never feed a structure a shareable item reads: a call or stay item is never mentioned in
the people graph (`Graph.mention` refuses a local-only item, and the capture does not call it), gets no extracted entities, links,
facts, commitments or gist, no embedding, and an empty FTS `extra` column; only its own FTS row holds its text, and every Link and
AI query filters local-only items (a search for another app leaves them out inside the full-text query itself, so they cannot
fill the pool of candidates ahead of what it may see). So a dialer's name ("Asha Raghunathan") cannot become a person that a note's "Asha" resolves to,
and cannot reach `memory.get` people, search, embeddings or cards. Tests in :core (`LocalOnlyGraphTest`, the reviewer's probe
among them) check each path. They are in the encrypted export and the backup (D145).

**D143. The person names places.** No map and no place names from the internet. When unnamed stays of the last 14 days lie within
150 m of one another on at least two days, For you shows "Name this place?" with the days and the time spent there, quick labels
Home, Work and Gym, any other name, or "Don't ask about this place" (an unnamed place in state `ignored`, so its stays are not offered
again; it can still be named from a stay). Naming makes a place around the stays (radius from their spread, 100 to 500 m; with
approximate location, 1.5 to 3 km) and gives it every unnamed stay inside; the stays' text becomes the name, so a
search finds them, and a name the sensitivity rules call private (a clinic) makes them sensitive. A stay outside every named place
says how far the nearest named place is ("Unnamed place, 400 m from Home"). Rename and delete from the stay or from Settings.

**D144. Delete by hour, day or place; forget cascades.** Settings, Sources has "Delete an hour or a day" under Calls and under
Places, also while the source is off (a day of the last 30, then the whole day or one hour of it up to now; no hour after now is
offered, and the whole of today means up to now, so the detector's floor is never set in the future and Places never stops waiting
for it). Calls that began in it are forgotten as
items (with tombstones, so a re-read does not bring them back). For places: the waiting fixes are taken in first; a stay wholly
inside the range is forgotten; a closed stay that overlaps it is trimmed to the part outside (one that spans the whole range is split
in two, the later part a new stay); a stay still open is closed at the start of the range (if long enough) and its fixes before the
end are dropped, and the detector's floor moves to the end so a fix that arrives late cannot bring the time back; the waiting fixes
before the end are deleted. "Delete place and all its stays" forgets every stay at the place, the place, and an open stay inside it.
Forgetting an item deletes its `calls` or `stays` row; forgetting the source deletes all of them (and, for places, the named places,
the detector's state and the fix buffer) and switches the source off; forget everything clears the three tables, the detector's state
and restarts the call cursor at that moment; forgetting a person takes their name off their calls (found by name in `calls`; the
number stays). Tests in :core.

**D145. Export: tables 13 to 15, and schema 5 files still read.** Format 1 now holds schema 6: the header's `schema` is 6, and a
reader accepts 5 or 6. Tables `calls` (13), `places` (14) and `stays` (15) come after card states; each table says from which schema
it exists, and a file of schema 5 that holds one is refused as damaged. A schema 5 file is read as it is and simply has none of
them. The restore checks every row (the item exists and has the right kind, a known call type, a known number presentation with an empty number when it is withheld, `name_by_user` 0 or 1, lengths, coordinates, radius,
accuracy, a stay no longer than 7 days, a stay's place in the file) and sets the call cursor to the newest call restored. The fix
buffer is never exported (it is not in the memory and holds only the open stay).

**D146. Pause with an end.** Calls and Places can be paused for an hour, until tomorrow morning, or until resumed. "Tomorrow
morning" is the next 06:00 on the phone: before 06:00 that is 06:00 the same day, from 06:00 on, 06:00 the next day. A pause is
a list of times kept in the plain preferences (only the times, nothing about what was paused), remembered for 40 days after it ends
so a call made during a pause is still left out when the log is read later. When a pause begins, the open stay is closed first. A timed pause
(an hour, until tomorrow morning) keeps only the throttled passive request, whose fixes are dropped where they arrive, so Places goes
on by itself when the pause ends with nothing to wake Engram; the GPS request, which costs battery, is removed and comes back on
"Resume" or at the next unlock or return to Engram after the pause. "Until I resume" removes every request until "Resume". Calls inside a pause
are skipped when read and the cursor moves past them. Resuming ends the pause now; the time it covered stays paused. Nothing wakes the
phone when a pause ends.

**D147. Location without the network.** Decided in the review of the places source. Engram's location settings are exactly
two: "Passive only" (default) and "Use GPS now and then" (GPS_PROVIDER, 15 minutes and 100 m, precise location only; how it
asks changed with D433). Never
`NETWORK_PROVIDER` and never the fused provider, because either may send nearby cell and Wi-Fi to a location server. A third choice,
network-assisted location for indoor places or phones whose GPS is slow, was left out on purpose; **for the owner to decide** whether
to offer it later, with its cost (a location server learns where the phone is) said on the switch.

**D148. Calls and places in the source health (D122).** Switched on, Calls and Places are watched sources of the health report like
any other: the guide lists each with its last capture, and a lost access (the call log or location taken away in Android's settings)
is a problem with the source's own guided flow as the fix. Neither is ever called "unusually quiet": calls are read only while Engram
is open, a stay is kept only once it has ended, and in "Passive only" Places is silent wherever no app asks for location, so a
silence says nothing about the phone (as for the calendar). They are not setup steps.

## 2026-12-13 (automatic backup, program part 2)

Numbered from D130, the block of part 2 of the "basic Engram" program. The key handling is in docs/threat-model.md, "Automatic
backup: keys and timing", written before the code (and rewritten, before the code was changed, when the first design was dropped:
see D130).

**D130. The daily backup is a copy of the locked vault's own ciphertext; "Back up now" is an export.** The owner's phone charges
overnight, locked, and Engram locks at screen-off, so a backup that needs the open memory (the first design, "option (a)": an export
written only while unlocked) would almost never run; it was dropped. The daily backup is a **vault snapshot** (D131): while Engram is
locked, a job copies the files that are already ciphertext on disk (`engram.db`, `blobs/*`, `inbox.pub`, `inbox.key`; not the waiting
envelopes, D131) together with `vault/mk.rec`, the master key wrapped under the recovery key of the backup words, which every vault has
had since 0.1.0. The words open `mk.rec`, the master key opens the rest, so a snapshot restores on a new phone with the 17 words
alone. **The job uses no key and adds no key at rest**: nothing is derived, unwrapped or stored that was not on disk already.
Rejected: keeping the export root (or MK) at rest under the Keystore for a locked job (a second key that opens every backup on disk);
writing an encrypted export into Engram's storage at every unlock for a locked job to copy out (twice the space, and a second copy
every forget would have to reach). "Back up now", while Engram is open, keeps the export path (D90, under the kept words' export
root, D106); a memory that keeps no words (0.1.0) cannot use it, but its snapshots work. The work is `core/.../backup/` (`AutoBackup`,
`VaultSnapshot`, `SnapshotFormat`); the app side is `app/.../backup/` and `Vault.lockedGeneration`, `stillLocked`, `restoreSnapshot`.

**D131. Snapshot format 1, and what it may hold.** Magic `ENGS`, format byte 1, a plain-text header (format, the database's schema
version as last opened, creation time, set id, `key=recovery-phrase`, `wrap=vault/mk.rec`), then entries (path, size, bytes), then a
trailer with the SHA-256 of each entry and of every byte before it (docs/export-format.md). An explicit allowlist
(`SnapshotFormat.allowed`, tested) names the only paths it may hold: `vault/mk.rec` (always first), `vault/inbox.pub`,
`vault/inbox.key`, `engram.db`, `blobs/<id>`. Never `mk.ks`, Keystore aliases, preferences, `words.sealed`, `vault.ok`, the files of
a change of key (`rotate.*`), a journal or WAL, `.tmp`, try counters, models, and **no inbox envelopes**: they are sealed to
`inbox.pub`, which is plain, so anyone could put one in a snapshot and have it filed as a capture at restore (the first version did
file them; the review found it). Captures made while locked are filed at the next unlock and are in the backups after that;
so are location fixes buffered while locked (D141, `files/places/`, not in the allowlist): the stays made from them are in the
backup made after the next unlock. The
container has no MAC (a locked job has no key): the parts authenticate themselves (SQLCipher's page HMAC, GCM on files, `mk.rec` and
`inbox.key`), and `inbox.pub` is checked at restore to be the public half of `inbox.key` (a random probe sealed to it must open with
the private key; `InboxKeyCheck`), so a swapped public key cannot have later captures sealed to someone else. Tampering can therefore
only leave out or substitute whole parts with those of another snapshot of the same memory and words: at worst an older state of the
memory. The trailer catches corruption, not tampering. Without the words a snapshot shows the number and sizes of the attachment
files, the time ordered ids in their names, the database's size and the header: what a copy of the data directory would show; an
export shows only its size. A restore (on the first screen, the same "Restore from a backup", told apart from an export by its first
four bytes) fails closed: the words must open `mk.rec` before anything is written; every path must be allowed, in order, once; every
hash must match; the database must open (SQLCipher under the key from MK), migrate, pass `quick_check` and have every attachment file
it names; the inbox key pair must match. A file under `blobs/` that no attachment row names is deleted. Then MK is wrapped by the new
phone's Keystore, the typed words are kept sealed (D100), and every capture source is set off and every other app's approval is
revoked, as after an export (D93). Any failure deletes everything it wrote.

**D132. A snapshot is taken only of a closed database, and an unlock always wins.** The job waits for the close the lock queued,
refuses a database with a journal or WAL next to it (`NOT_CLOSED`), and reads a generation counter that `unlock`, `recover`,
`create`, `createForRestore`, `restoreSnapshot`, `newBackupWords` and `destroy` bump before they touch a file; it is checked after
every read. An unlock during the copy (tested on the JVM and on the phone, where the unlock runs on another thread while the copy is
held mid-file) drops the copy: the `.partial` is deleted, the ledger cleared, nothing is shown as a failure, and the copy is made at
the next lock. Nothing that opens the vault ever waits for a backup. A change of key that is not finished (`vault/rotate.ok`, D139)
also refuses the copy. The file names, the `.partial`, the ledger, the read-back and the rotation are shared by both kinds: names are
`engram-backup-<set>-<UTC yyyyMMddTHHmmssZ>[-n].engram` (the set is 8 random hex digits kept by the app); a run deletes what a killed
run left, notes `<name>.partial` in the ledger (a preference written with `commit`), writes and closes it, reads it back from the folder
(an export is authenticated to END; a snapshot is compared, entry by entry and whole, with the SHA-256 of what was copied), renames it
to `.engram` (or copies it under that name and checks again, for a folder app that cannot rename), and only then rotates. A folder app
that renames it to a name that is not read back as this set's backup fails the run, and that file is deleted. Any failure before the
rename deletes what the run wrote; older backups are untouched.

**D133. When it runs: on the charger, locked, at most once a calendar day, and never in a loop.** JobScheduler job 4215: "charging"
and "battery not low", persisted (Android keeps it across a restart of the phone, with the RECEIVE_BOOT_COMPLETED permission Engram
already holds for its other persisted jobs and reminders; no receiver is added for it). When it is armed is a pure function in core,
`BackupSchedule` (tested), over plain preferences: after a good backup it waits until a minute after local midnight; a run that found
Engram open (or was dropped by an unlock), or found another backup running, does not arm it again, the next lock does; a folder that
cannot be reached counts as a failure and is not armed while it cannot: at the next lock or app start, if Android still holds the
folder's grant (an SD card or USB drive unplugged for a while), it is armed again behind the back-off, and if the grant is gone only
choosing a folder again arms it; any other failure (stopped by Android, a failed write or check, a
database not closed, a forget's tidying pending) arms it again only after a back-off of 3 hours, doubled with each failure in a row,
at most 24. The first version armed it at once after every run that made no backup, which on the charger copied the whole vault again
and again. It is also armed at app start, at every lock and when a folder is chosen (each time through the same function). Job 4216
is "Back up now" (an export, deadline 0, on battery too, while open; a thread of its own if Android refuses the job). No polling, no
wake lock, no foreground service, no notification, no network. Settings > Backup shows "Last backup: N days ago", in the error colour
from day 3 with the reason.

**D134. Keep the last N good backups; forget reaches them by rotation, and at once on request after "forget everything".** N is 3 by
default, 1 to 10, set on the Backup page; exports and snapshots of the set count alike (tested). The rotation keeps the new backup
and the newest N-1 others of the set and runs only after the new one is named; the new one stays even when the clock went back, and a
backup named more than a day in the future counts as older than every other (the earliest of those first), so a wrong clock cannot
keep one for ever; the order never depends on the order the folder lists its files in. A forgotten item is in no
backup written after the forget: the database runs with `secure_delete`, a forget merges the full-text index and runs `VACUUM`, and
the close at lock finishes a compaction left pending and checkpoints any WAL. A compaction put off for the charger is run at that
close while charging, and always when a backup folder is chosen; if one still cannot finish (no room for `VACUUM`), the close keeps a
plain flag and the job takes no snapshot (`FORGET_PENDING`, shown as such) until a close has finished it. Tested on the JVM (the plain
test database's bytes) and on the phone (forget, lock, snapshot, then every page of the copied SQLCipher database decrypted with the
test's key: the text is absent, and present in a snapshot taken before). A backup written before the forget is deleted once N newer
good ones exist. "Forget everything" notes the exact names of this set's backups then in the folder (partial ones included); the
Forget and Backup pages offer "Delete old backups now", which deletes exactly those names, and "Keep them". "Make new words" (D139)
does the same on the Backup page: "Delete old backups (they open with your old words)?". The first version deleted
everything dated up to the forget's time, which a clock change could stretch or shrink. Out of reach, and said so: copies kept by a
sync app or cloud, backups of other sets, a folder Engram can no longer open.

**D135. The health hook is a small core API.** `core/.../backup/BackupHealth.kt`: `lastBackupAgeDays(lastGoodAt, now, zone)` (whole
calendar days, 0 today, null never; a time in the future counts as today), `isDue` (none yet this calendar day), and
`status(folderChosen, wordsKept, lastGoodAt, now)`: OFF, NEEDS_WORDS, NEVER, CURRENT, or LATE from `LATE_AFTER_DAYS` = 3. The app's
`Backups.health()` passes `wordsKept = true` (a snapshot needs no kept words) and `Backups.lastBackupAgeDays()` gives the age from the plain
preferences. Part 1's setup guide (D120) takes its backup step from it (`backupSetupStatus`, tested): needed with no folder and again
when LATE (the step then says "Last backup: N days ago" and opens Settings > Backup), done otherwise. Part 1's health report (D122)
has no backup line: a late backup shows in the guide and on the Backup page, not on Home.

**D136. What the app keeps about backups is plain and separate.** A preferences file of its own, `engram_backup`: the folder's URI and
name, the set id, how many to keep, the last good backup's name, time, size and duration, the last failure (a word), its time and how
long that run took, the failures in a row, the time before which no retry is made, whether the folder must be chosen again, whether a
forget's tidying is pending, the ledger's one file name, the names of the backups in the folder at the last "forget everything" or "Make new words" and which of
the two it was, and
the schema version the database was last opened at (for a snapshot's header: a locked database cannot be read). No content, no key.
A run writes these only if no "Change folder", "Stop backing up" or new folder happened meanwhile (an epoch counter), so a job that
ends after the person stopped it writes nothing into the cleared preferences. No schema change; the audit row `backup` (an export)
and `restore` (a snapshot) use the existing table; the export format and `ExportSchemaGuardTest` are untouched. "Change folder",
"Stop backing up to this folder" and deleting the vault give the folder's grant back; the files in it stay.

**D137. One whole backup a day, for now, and a copy is not resumed.** Measured on the JVM, a message-sized item adds about 870 bytes
to an export; a snapshot is the size of the vault on disk (the database with its indexes, which is larger than an export's rows, plus
every file). Estimate for two years on the owner's phone: about 110,000 items, a database of a few hundred MB with its full-text
index and vectors; pictures expire after a month (part 8), about 0.3 GB; voice notes are kept (about 0.3 GB a year at 3 minutes a
week). So one snapshot is about 0.5 to 1.5 GB in the second year, and three kept take up to about 4.5 GB of the folder. At the flash
speeds of a current phone that is tens of seconds to a few minutes to copy and as long again to read back (not measured on a phone),
once a night on the charger. Android stops a job after about 10 minutes: the copy is then dropped like any failed run (deleted, shown
as "stopped after N min" with the time it ran) and the next starts from the beginning after the back-off of D133; it is not resumed,
because a resumed copy would mix files from two closes of the database. So a memory too large to copy in one run fails a few times a
day at most and says so. Correctness first: every backup is a whole, independently restorable file. Incremental snapshots (only the
database and the files added since) are the next step if the time, the folder's size or a sync app's traffic becomes a problem.

**D138. A snapshot is checked twice and never trusted.** After writing, the read-back compares every entry with the SHA-256 taken
while copying from the source files (structure, sizes, order, hashes, the whole-file hash, nothing after the end): it proves the
folder holds the bytes that were copied, without any key. At restore the same trailer is checked again, and then every part has to
open under its own authentication. A header's schema newer than this build knows is refused (UNSUPPORTED_VERSION) before anything is
written.

**D139. New words make a new master key.** Every snapshot carries `mk.rec`. If "Make new words" only wrapped the same master key under
new words (as since D100), the old words, or the old `mk.rec` in any old snapshot, would give the master key of every later snapshot:
new words would cut nothing off. So "Make new words", and "forget everything" (which makes new words for the empty memory), change the
master key and everything it reaches (`core/.../vault/KeyRotation.kt`): every attachment's wrapped file key is wrapped again under the
new file key, in one transaction with a marker row; the database is re-keyed in place (SQLCipher `rekey`); the inbox gets a new key
pair under the inbox lock, and envelopes still waiting are sealed again to it, as are the location fixes buffered while locked
(D141, sealed to the same key; FixBuffer's lock is held too, so none is sealed to the old key meanwhile); then `words.sealed`, `mk.rec` and
`mk.ks` are replaced. The attachment files keep their bytes and their own random keys: those keys are, after the change, only in the
re-keyed database under the new file key, and a file that was in an old snapshot is readable from that snapshot anyway; encrypting
every file again would cost a copy of all of them for nothing. Crash safety: the new keys are first written beside the old ones
(`vault/rotate.back`: the new master key sealed under a key derived from the old one; `rotate.rec`, `rotate.words`, `rotate.pub`,
`rotate.key`), then the marker `rotate.ok`; from the marker on the change only goes forward. `finish` is called at every unlock and
recovery while the marker is there, with whichever master key opened the vault (the old one opens `rotate.back`; the new one is
checked against `rotate.words` and `rotate.rec`), and picks up at the step it stopped at (each step can be repeated). Steps that
rename two files are ordered so that every state between them is picked up: the inbox's public key is put in place before its
private key (a capture sealed while locked between the two renames is sealed to the new key, whose private half is still in
`rotate.key`), and `finish` also finishes the reverse state. No single bad item stops the change (which would keep the memory
closed for good): a wrapped file key that does not open stays as it was; set-aside envelopes (`.failed`, never filed again) are
deleted, not sealed again; a waiting envelope or buffered location fix that is certainly damaged (it does not open, or is larger
than any envelope) is deleted at once. Any other failure on one item (a read or write error, no memory on a busy heap) stops the
change, to be tried again at the next unlock. The passes over the inbox's items that stopped are counted in `vault/rotate.tries`,
written to disk before each pass's work (so a process killed while working counts too). After 3 stopped passes (the inbox's own
limit) the next is the last chance: an item that fails on it is deleted and the change goes on, so the memory opens by the fourth
unlock however many items fail, a passing failure never costs a good capture, and a lasting one never keeps the memory closed. On
that pass each item is noted on disk before its work (a line added to `rotate.tries`, not the file written again per item); one
noted twice, that is that killed the process on two last-chance passes, is deleted untried by the pass after (one kill could be a
passing one, as the app swiped away, so it is tried once more; each such item costs up to two more unlocks). The retry the vault makes right after a failed "Make new words", only to reopen the memory, is not
counted. A count that cannot be written stops the change and is never a reason to delete an item: with the storage full it is
said as "free some space" at unlock and recovery. Nor is a storage that fills during a pass, on any pass: a write error with less room
than the item plus 4 MB stops the change as "free some space" (`NotEnoughSpaceException`, with the error as its cause, rather than a
bare failure on the lock screen), and takes back the pass's count (`stopped=N` written over in place, padded to the same length) and,
on the last chance, the item's note (cutting `rotate.tries` shorter); neither needs room, so repeated full-storage stops never add up
to a last chance or to a deletion untried. The room
to seal the largest waiting item again plus 4 MB is checked at the start of that step too (items are sealed one at a time, each beside
its old copy until the rename; set-aside ones are deleted, not sealed, so they need none), since a change resumed at an unlock is past
the re-key's check. Every deletion is counted in
`vault/key-change.dropped` (one whose file could not be deleted too), which survives a crash and is read once when the memory
opens, for one line in the activity log ("Dropped a damaged capture"). The re-key needs free storage about the size of the
database (its journal keeps the old pages): it is checked before
`rotate.ok` is written (new words are refused, the old ones still work) and again before the re-key; a change cut off that cannot
finish for want of space says so at unlock and recovery ("free some space", `NotEnoughSpaceException`), and SQLite's "disk full" during
the re-key is reported the same way. A lock asked for while the keys change (the screen went off) still applies: the memory opens with
the new key and locks at once, and the new words are not put on screen (Settings > Backup words shows them). The open session is
taken for the change only if no lock came first (a lock during the inbox's drain queues a close that wipes the keys): otherwise
nothing is changed. From that moment until the change is over no snapshot starts or goes on (a flag the snapshot job reads, and a
generation bump right before the files change), and a snapshot is refused while any `vault/rotate.*` file is there, being prepared or
prepared. After "forget everything" the kept words are replaced only when the change succeeds; when it cannot (no free space), the
old words still open the empty memory and Engram says so. The old key
opens the database until the re-key, which is atomic; if the re-key happened and the next step did not, the new key opens it. Tested
on the JVM with a crash before every step, a recovery with either words after a crash, a failed re-key, and a wrong key; and on the
phone: after new words, the old words open old snapshots but not a new one, and the old database key does not open the new snapshot's
database. Also on the JVM: a crash between the two inbox renames with a capture made meanwhile, the reverse state, a damaged envelope,
an out-of-memory error once only (the capture survives), a read error or an out-of-memory error every time (the change completes on
the fourth unlock and the memory opens, with one failing envelope or five), the immediate retry not counted, a resumed change on a
full disk (stopped as no space, every capture kept), a storage that fills during an early pass (stopped as no space, no try used) or
during the last chance (stopped as no space, the capture kept however often), a 20 MB set-aside envelope with 15 MB free (passes), an item killed on one last chance (tried again and carried)
or two (deleted untried), and too little free space before and during the change; on the phone, a
lock during the drain refuses the change and the next snapshot is the old, whole memory. Rejected: re-wrapping MK only (cuts nothing off); a new vault filled by an export and import (twice the space, and slow).
The "Make new words" warning says that backups and exports made before still open with the old words, until they are deleted; the
Home card asking to write the words down is brought back before the change starts, so a change cut off and finished later still asks.

## 2026-12-13 (what matters to me, program part 6)

Numbered from D170, the block of part 6 of the "basic Engram" program.

**D170. What matters to the person, and a ranking that says why.** Settings > "What matters to me" holds three things the person
sets: important people (picked from the people Engram knows, or typed; a typed name is matched to a known person by name, alias or a
bare first name only one person has), goals and themes (a few words each, at most 120 characters and 50 goals, with an optional end
date after which the goal is kept but no longer used), and work or personal labels for apps and people (D174). They live in one new
table, `matters` (schema 7), inside the encrypted memory. Home's "For you" is ordered by `Ranker.score(candidate, context)` in
`:core` (pure Kotlin, tested): a sum of bounded signals, each with a plain reason when it counts for enough (0.05). The engine's own
card priority (half its weight), from or about an important person (0.35), a goal (0.3 times how much of the goal matched), an open
loop that grows with its age (a reply owed 0.15 + 0.02 a day, a promise of the person's 0.12 + 0.015 a day, someone else's 0.08 +
0.01 a day, each counted for at most 10 days), how near a due date is (overdue or today 0.3, tomorrow 0.25, within 3 days 0.15, a week 0.08;
an event two thirds of that, and nothing once it has passed), recency (kept in the last two days, 0.1 fading; "New today" on the day itself), the person's own gestures
(a typed note, a voice note, a share: 0.03) and the feedback of D173. The reasons read "From Asha (important to you)", "About your
goal: Visa application", "You owe a reply since Tuesday", "Due tomorrow"; at most two are shown, strongest first, in one line under
each card, date and promise. A card below the "later" line comes forward when it scores at least 0.45; one the person marked down
beyond what one tap can do (D173) goes to "later". Each candidate's words are worked out once per ranking and its text is read only up
to 4 000 characters; the context holds no names, only the keywords of the goals (a test ranks 300 things against 50 goals and fails
above 3 seconds on the build machine; no phone was measured). Nothing is pushed: the ranking only orders what Home shows (the attention budget is unchanged). Cards for other
apps (`cards.list`) are not reordered or hidden by it. A gentle Home card, "What matters to you?", appears once something has been
kept for three days and nothing is set, and "Not now" puts it away for 30 days.

**D171. Goals match by words on the phone.** A goal matches an item by its keywords (stop words of English, Hinglish and Hindi
removed; at least three letters, two with a digit, or two Devanagari letters) found in the item's words, exactly or by a shared stem
(a common start of at least four letters and 70% of the shorter word; numbers must be equal). Half of the goal's keywords must match.
When an on-device sentence model (D9) is loaded, its cosine between the item's vector and the goal's (0.6 or more) also counts; the
built-in hashing embedder is not used for this, because it matches spellings, not meanings. No sentence model ships today, so only
the words are used (docs/models.md).

**D172. Work and personal labels: work is narrow.** *(The AI no longer reads these labels, D371; they stay for What matters and the
ranking.)* An app (by package) can be marked Work or Personal; a person (by exact name,
covering every name Engram knows for that person, nothing looser) can be marked Personal; and the owner can mark one item Work or
Personal (`item:<id>` labels, which hold no name). Anything not marked is personal. An item is work only when the owner marked that
item work, or it is a message an app posted (a notification) from an app marked Work; in both cases a Personal person who sent it or
is named in it makes it personal, and an item the owner marked Personal is personal. A person's Work mark alone never makes anything
work: a typed note that names a work colleague, a message from family that names one, are personal. What the person made, shared or
saved (typed and voice notes, screenshots, shares, saved Ask answers, whose "app" is the AI provider) is personal unless marked work
one by one; the app does not ship a screen for marking one item yet (the store and the export carry it). Forgetting a person marked
Personal while keeping their items leaves a nameless `item:<id>` Personal mark on each kept item they sent or are named in, so their
DM in a work app stays personal. Merging two people moves their labels and importance to the one kept.

**D173. Feedback the person can see and undo.** Every card, date and promise on "For you" has a 48dp menu with "Not important" and
"More like this"; each tap is a row of a new table, `feedback` (schema 7): the item, what it was shown as, and the features it
teaches, worked out at the tap (the person, important or the sender; the app; the kind of thing shown; the goal it matched). The
weights are worked out again from these rows whenever For you is read: each feature moves by 0.05 a tap, at most 0.3 either way,
and the sum on one thing is at most 0.6, so one tap cannot bury or lift anything far, and nothing decays in the background. A thing
counts as marked down, goes to "later" and reads "Shown less", only when its feedback is below what one tap can reach (-0.21): one
"Not important" on one note never demotes the other notes or a reply owed to an important person. "Not important" also takes that
one thing off For you; the screen lists what was taken off, each with Undo, and undoing a learned effect that a tap taught puts the
thing back too. The message after a tap has Undo (the row is deleted). The "What matters to me" screen lists every learned effect in
words ("You marked 6 things from Swiggy as not important: shown less"), each with Undo, which turns that feature off in the rows that
taught it, with Undo on the message to turn it on again; removing an important person or a goal has the same Undo. The table keeps
the newest 5 000 taps (the bound is a test seam). Forgetting an item deletes its taps,
forgetting a person removes them from the important list and the labels and deletes every tap that learned about them, removing a
goal clears it from the taps, a forgotten source drops the labels of apps nothing is kept from any more, and forgetting everything
empties both tables (tests prove each).

**D174. Personal never goes to a cloud model; work only after the person confirms (owner decision).** *(Removed by D370: nothing goes
to a cloud model through the AI role, so there is no cloud request for the work rule to allow. The labels of D172 stay for What
matters.)* Changes D110 and D115: "Also
Atom's cloud model" no longer sends everything it may with `allow_cloud`. A request asks for `allow_cloud` only when the person has
also switched on "My company allows work material in cloud AI" (off by default, after a confirmation, an audit row `ai_setting
work_in_cloud=...`), every item in it is work (D172), and, for Ask, the person marked that one question as a work question (a "Work
question" chip beside Ask, shown only with both switches on, off by default and off again after each Ask). Otherwise the request is
`on_device_only`: any personal item in it, or a typed question not marked work, makes the whole request on-device, and Atom must
refuse rather than fall back (`cloud_refused`). The card tasks (Draft reply, Summarize) carry no typed question and follow their item. Until the switch
is on, work counts as personal. The plan is checked again under the store's lock when the audit row is written: if a label changed
since, a cloud request is not sent. "Include personal items" still decides whether what others wrote is sent at all, now only ever
on-device. Calls and stays are never sent, whatever their labels (D142). An answer marked as from the cloud to an on-device request
is refused (D114). "Open in Atom" is a share of one item's text to Atom's screen under Atom's own settings, and is unchanged. The
switch and the time "Not now" holds the Home card of D170 are kept in the plain preferences (a yes or no and a time, nothing from
the memory), cleared with the vault.

## 2026-12-13 (Day page)

Numbered from D150 (the block of this work).

**D150. A day is assembled when it is shown, from one indexed read per source.** `core/day/DayAssembler.day(date, zone)` reads
the day's window (its first instant to the next day's first instant in the phone's zone, so a day is 23 or 25 hours across a change
of clock time) with one query per source, each through an index on time: items kept that day (`items_created`), their pictures and
people, things due that day and calendar events starting that day (`items_due`, events looked up to 14 days back so one that began
earlier still shows), the facts of those events, calls and stays (`calls_started`, `stays_arrived` through `LocalSources.between`),
the end of the last stay before the day and the start of the first one after it (`stays_arrived`), promises made that day and
promises due that day (`commitments_due`), and the people of everything kept on another day that shows (events, things due,
reminders, and the item that holds a promise made earlier, so the filter by person keeps that promise). `DayAssembler.assemble` is
pure: it orders one timeline (all-day events first, then by time), cuts stays and meetings at midnight and says when they began the
day before, fills the time between stays with "moving" (3 hours or less from the end of one stay to the start of the next, also when
one of them is on the day before or after) or "not known" (longer, or nothing on the other side), never a track; puts an all-day event
on its own dates (its first date is the calendar's own, midnight UTC of that date, kept in the item's source key and
read with it; its length is the stored length in whole days; so an event synced in Kolkata and seen in Los Angeles, Honolulu or
London, or synced in Los Angeles and seen in Kolkata or Auckland, covers the same dates; an older row without that key is rounded to
the nearest midnight in the phone's zone, right while the two zones are less than 12 hours apart); shows something kept and due on the same day once, as kept;
leaves out reminders of items put away; groups notifications by
app and clock hour (an hour repeated when the clock goes back is its own group); gathers the people of the day (found in items,
meeting attendees, the name on a call) by their normalised name; and makes the header from facts (`DaySummary`) that `DayPhrases`
turns into words: English in `:core` for tests, the app's own from string resources, so Hindi is a translation of those strings.
Nothing of a day is stored or cached; a change to the memory reads the day again. Measured on the JVM (sqlite-jdbc, no SQLCipher, one
core of the build machine): a synthetic two years (per day 150 notifications, 6 stays, 8 calls, 15 screenshots, 3 calendar events
and 1 promise; 40 people) is 285 MB, 142 MB a year with 1 KB of vectors per item; assembling any of 62 days spread over the two years
takes 12 to 21 ms median, 27 to 38 ms at the 95th percentile and 29 to 59 ms at worst, and 11 to 18 ms filtered to one person
(two runs, on a machine shared with other builds). The test fails when the median
passes 150 ms or the 95th percentile 300 ms, in the test thread's CPU time (D187: so other builds on the machine do not fail CI). The test
builds the database with plain batched inserts in about 8 s and runs in the normal `:core:test` (about 40 s in all), so CI runs it on
every build; no separate task was needed. Not measured on a phone (see threat-model.md).

**D151. Time indexes made at every open, without a schema change.** `items_due` (on `items(due_at)`) and `commitments_due` (on
`commitments(due_at)`), both partial (`WHERE due_at IS NOT NULL`), are created with `CREATE INDEX IF NOT EXISTS` after the migrations
at every open, after every migration (now up to version 7, from "what matters"), so a memory from an earlier build gets them at its
next unlock and they need no schema version of their own. They only make the Day page faster, so making them never stops the memory from opening: a failure (a nearly
full phone, SQLITE_FULL) is rolled back, noted in the activity log (`index_failed`, with the error's class only) and tried again at
the next open; the page then reads without them, more slowly. An index holds only what its table holds; forget removes rows, and the index with them. A test checks every
query of the Day page with `EXPLAIN QUERY PLAN`: each reads through an index, none scans a table; joins whose order SQLite would get
wrong are pinned with `CROSS JOIN`.

**D152. A note about a day is a typed note from the source "Day page".** "Add a note to this day" keeps a typed note (kind `note`)
with the new source `day_page` and the actor `day_page` in the audit, so the page shows it under "Your notes about this day" and not
in the timeline. Its time is now for today and noon of that day for an earlier day (a note with the time it was typed would land on
the wrong day); a day still to come takes no note. It goes through the sealed inbox and `Capturer` like every capture, under the
consent key of typed notes (`manual`): switching typed notes off stops these too, and there is no separate switch. A restore leaves it
on like typed notes (`Restorer.SOURCES_OFF` leaves out both). It can be forgotten by source in Forget, like any source.

**D153. Where a day opens.** A day opens from "Days" on Home (today), from a day heading in Everything, and from the date line of a
memory (a calendar event's own day, otherwise the day it was kept). Arrows, a horizontal swipe (mirrored for right-to-left
languages) and a date picker move between days. `NavState` keeps the day as a detail with the person it is filtered to, so folding,
unfolding and back keep the filter, and a state holder keyed by date keeps the rest (scroll, an open group); the state of a
day no longer in the stack is let go, so the saved state does not grow with every day browsed. Saved with the Activity
it is `d:<ISO date>`, plus `:<entity id>` when the filter is a person of the people graph: a name is memory text and is not saved, so
after Android ends the process a filter by a name only on a call or a meeting is gone, and one by a known person is found again by
id. Moving to another day starts with everyone and closes what was opened from the old one; tapping the date of a memory opened from
that same day goes back to it rather than opening it twice. On a phone held upright the day is a screen like a memory and back returns. When the
window is wide (an unfolded foldable), the day takes the list's place and what is picked in it shows beside it; a day opened from a
memory keeps that memory beside it, so the two are seen together. Back closes what is beside the day first, then the day.

**D154. What the Day page changes, and what it does not.** Every correction goes through the store call that already makes it
elsewhere, so the audit, forget and the other screens follow: naming or renaming a stay's place (`LocalSources.nameFromStay`,
`rename`), who a call was with (`correctCallName`), an item's title, summary and text (`updateItem`, kept as the person's own, D103),
"Not part of my day" (`forgetItem`, the same forget as on the item, with its reminder; for a stay, `forgetBetween` over its time in
this day only, so the part of a stay that crosses midnight on the other day is kept), and "Delete an hour of places and calls"
(`forgetBetween` for calls, places or both, up to now, said in one message; the hours offered are those of the whole day, whatever
the filter; a stay crossing the hour is cut, D144). Calls and stays are shown here because
this is Engram's own screen (D142); the page adds nothing to Cosmos Link, AI requests, cards or the people graph: a name heard only on
a call is a chip that filters the day, never a person. The page posts no notification and schedules nothing. The people chips filter
the timeline; a person who is in the people graph also gets a link to their page.

## 2026-12-13 (open loops and people, program part 7)

Numbered from D180, the block of part 7 of the "basic Engram" program.

**D180. Open loops and the person page.** An open loop is something open between the owner and one person, shown on screen only (no
notification of its own; the morning and evening notifications of part 5 may count them through `OpenLoops.list(now, filter)`, which
gives the loops in order with a count per side and a short English line per loop, `OpenLoop.describe(now)`). "I owe": a reply owed
(an incoming message, notification or screenshot with a question to the owner, confidence 0.6 or more), the owner's own promise, and
a missed call not returned. "Owed to me": their promise, and a question the owner asked them (D182). A question that opens with
someone else's name and a comma ("Riya, are you coming tonight?" from Mom in the family chat) is no reply owed: when that name is a
person Engram knows who did not send it, or when the conversation's name is not the sender's (a group). The owner's own name is not
known, so in a one-to-one chat Engram cannot tell from a group (a chat known only by an app's conversation id), "Naman, are you
coming?" may be missed; a question is never moved the other way. Every loop carries the memory it came from, a plain reason ("Riya
asked you this 2 days ago and you have not replied"), its source and day, and the "What matters" reason when there is one ("From
Riya (important to you)", D185). Actions: Done, Not a loop, Snooze to a day (tomorrow, in 3 days, next week or a date picked; it comes
back at 06:00 that day), and for an owed reply whose memory names an app, "Open the app": the app's own launch intent, explicit and
resolved before it is used; when there is none, "That app is not on this phone, or cannot be opened from here". Nothing is sent or
typed for the owner. The open loops screen has two tabs, grouped by person in the order of D185; it is reached from a quiet row on
Home (For you, when anything is open; and at the top of the People filter) and every person page shows the loops with that person.
The person header has the "important" switch of "What matters" (part 6). The core code is `core/people/` (`OpenLoops`, `People`,
`CallMatch`, `MattersRanker`); the screens are `ui/people/OpenLoopsScreen`, `LoopViews`, `PersonDetailScreen`.

**D181. Missed calls as loops, and how they close.** A missed call within the last 7 days (the window of D140's call backs) that the
owner has not returned is a loop "Call back <name>" with the number of missed calls and the last one's time; 7 days after the last
missed call it is gone, returned or not (the call stays in the memory). It closes by itself when `CallRules.callBacks` sees an
outgoing call to the same number afterwards, or when a later outgoing or answered call has the same name as the phone showed (a second
number of the same contact). Done marks the call item done; Not a loop does the same (a call is a fact, there is nothing to reject).
Its id names the newest missed call from that number, so a new missed call is a new loop, and a snooze on the older one does not hide
it. The call is joined to a person at read time only: by its name (the person's name or an alias, never a bare first name, because
the phone wrote it and "Asha" on a call is not "Asha Sharma"), else by its number when every named call with that number (its last 10
digits, at least 7) is that person's. An ask (D182) is matched by a unique first name too, because the owner wrote it. Calls never
enter the graph (D142). A missed-call loop is local-only: `OpenLoop.localOnly` is set, it has no card, it is never in `cards.list` for
other apps, nothing in Cosmos Link or AI reads loops, and it is never given to the "What matters" ranking or its learning (D185).
`LoopFilter.includeLocal` is false by default, so anything that does not ask (the brief notifications of part 5) never gets one;
Engram's own screens ask for them. Tests in `OpenLoopsTest` and `LoopRulesTest` check a linked app's `cards.list`, the shareable card
list, the default filter and the ranking with a missed call open.

**D182. "I asked" only in text the owner wrote.** A question the owner put to someone ("asked Riya to send the plan", "Riya se pucha
ki...", "रिया से पूछा...", "Arjun, can you share the deck?") is kept with `askedOf=them` and `to=<name>` by `AskRules`, which runs
only when the capture is owner-written (`OwnerWritten`: a typed note, the Quick Settings tile or a voice note, never an incoming
capture). "Asked <Name>" with a capitalised name is sure (0.75); a name in lower case or Devanagari, and every "<Name>, ...?", is
unsure (0.55) and makes a loop only when the name is a person Engram already knows, because a capitalised word before a comma is as
often "Sorry," or "Thanks,". Interjections and politeness in English, Hinglish and Hindi ("Sorry", "Thanks", "Wait", "Ok", "Hey",
"Please", "Listen", "Arre", "Acha", "Haan", "Yaar", "अरे", ...) and assistants ("asked Google", "Alexa") are never names. Each ask of a
note is its own loop (its id holds a hash of the name and the question). Shares are left out on purpose: the share sheet cannot tell
text the owner typed from text another app passed on. Calendar events the owner organised are not covered: the calendar source does
not keep the organiser, so there is no rule for them yet (**not done**). The loop closes by itself when that person writes later in
the same thread, or a later capture from them is linked to them. The rules are version 2 (`RuleExtractor.VERSION`); once per version,
after an unlock, the owner's own notes of the last 21 days (the only ones whose asks could still be open, so a few dozen to a few
hundred notes, one at a time under the lock) are analysed again (`OpenLoops.reanalyzeOwnerNotes`). It stops before the next note when
the vault locks, without marking the version done, so the next unlock starts again. A new analysis keeps what the person corrected
and does not bring back what they rejected (a test checks both), and what it finds again keeps its id (`Graph.replaceExtractions`: an
extraction by kind, words and place in the text, a promise by direction and words, the anchors the Restorer uses), so a follow-up or
travel card the person dismissed or acted on stays so after any new analysis (new rules, an edit, read text; a test checks it). A
promise whose words the new rules change is a new promise and can bring a new card.

**D183. Every loop ages out; "probably done?" first, never a silent close.** Reply owed and "I asked" loops close by themselves only on
a clear sign (D180, D182). Otherwise, after 14 days the loop shows "Probably done?" with "Still open" and Done; 7 days later (21 days in
all) it is no longer shown. Promises have no sign that closes them, so they age out too: one with no date is "probably done?" 14 days
after it was made and gone 7 days later; one with a date is "probably done?" 7 days after the date and gone 7 days later. A date more than two years
after the promise was made ("I will pay you back by 1 January 2099", or a year read wrong) is more often a misreading than a plan:
the date is still shown, but the promise ages as one with no date, so it is never left open for years with no "probably done?". "Still open"
restarts the clock from the tap: 14 days to "probably done?" (for a dated promise, the later of its date plus 7 days and the tap plus
14 days), then 7 more. A snooze hides the loop until its day; when it ends, the clock restarts from that day as for "Still open", so a
snooze longer than what was left never lets a loop close unseen. Done uses states that already exist and are exported: the item's
state `done` (reply, question, call) or the commitment's state `done`. Not a loop rejects the question extraction or the promise
(commitment and extraction `rejected`), which is the extraction feedback of the rules (a new analysis does not bring it back), and is
learned by "What matters" (D185). Every query of `OpenLoops.list` reads a bounded window through an index: the memories of the last 21
days (by `items_created`, then their facts and promises by item), older promises whose date is at most 14 days past or still ahead
(by the commitments' due index `commitments_due` of D151, however long ago they were made, so "the renewal papers by March 2028"
written in 2026 stays until its date), and the memories that carry a mark (by id). Measured on
the JVM with two years of data (40 000 memories, 8 000 questions, 5 000 promises): about 290 open loops, p95 under 90 ms; `LoopScaleTest` bounds the median at
150 ms of CPU time (D187), and its real guard is the query-plan checks (no table scan, never through every question).

**D184. The person page and its timeline.** The header gives the name, other spellings, how many memories and calls, how many in
the last 30 days, the day of the last contact (calls included) and the "important" switch (D180). "Recent" is every memory linked to
the person and every call joined to them (D181), newest first, 30 at a time with a keyset cursor (time, id) and "Show more". Measured
on the JVM with 20 000 items, 4 000 mentions and 10 000 calls: 38 ms a page and 43 ms for the header, so no index and no schema change.
Fixing a person keeps provenance: rename keeps the old name as an alias; merge moves links and aliases, and when one of them had the
memory only as a link the person rejected (a split) while the other has it, the person's own link wins, so a merge after a split keeps
the memory; "About someone else" on a memory (split) moves that memory's mention to another person (found or created, confirmed),
marks the old link rejected, adds the new one as corrected with `how=user:split` (`user:split:sender` when the mention moved was the
sender, so a reply owed follows the sender and never a person the memory only mentions) and the old link's confidence and extraction
id (a sender's link has none; a later analysis replaces the rules' extraction and the corrected link stays), moves that memory's
promises, and survives a new analysis; Not a person and Forget reuse the existing graph and forget paths, and forgetting a person
takes their name off their calls with or without their memories. Each is audited (`person_renamed`, `person_merged`, `person_split`,
`person_rejected`) with no names in the audit.

**D185. Order: "What matters", with due date and age underneath.** The store sets `OpenLoops.ranker` to `MattersRanker`: each loop that
is not local-only is scored by part 6's `Ranker` like anything on For you (an important person it is from or about, a goal, what the
taps taught, the loop's age and date) and carries its reasons. A local-only loop (a missed call) is never given to the ranking or its
learning, so no caller's name or number reaches them; it is placed by its age alone, scored with the ranking's constants for a reply
owed of that age. Loops that are probably done go last; equal scores keep the plain order, `DueAndAge` (due time, an undated loop
counting as due 2 days after it began, then age). "Not a loop" is recorded as a "Not important" tap on that memory (as a reply owed, a
promise or a follow-up), never for a missed call; `OpenLoops.onVerdict` stays as a hook for anything else.

**D186. Loop marks in meta, not exported.** A snooze (`loop:<id>` = `snooze:<until>`) and a "Still open" (`keep:<at>`) are times in the
vault's meta table, which is not exported (ExportSchemaGuardTest lists it). They are tidied when loops are read: a snooze that ended
becomes a "Still open" at its end, and a "Still open" older than 21 days (which no longer changes anything) goes. A restore therefore
brings loops back as if neither had been tapped: a snoozed loop shows again, and a loop kept open past its age by "Still open" is
gone after a restore if it is older than 21 days (a promise: past its own age-out); Done and Not a loop do come back (D183). Marks are
forgotten with their items (a loop id holds its item id), with the person whose promises they were, and with everything. Loop ids
hold item ids and a hash of a promise's or an ask's text, never the text. The meta row `ask_rules_v` holds the version of the rules
the owner's recent notes were last analysed with (D182).

**D187. Speed tests count CPU time and fail only when the code is slower.** The tests that bound a time (`extract.PerformanceTest`,
`people.LoopScaleTest`, `day.DayPerformanceTest`, `people.PeopleTest`'s person page, `matters.RankerTest`, `shots.ShotsScaleTest`) run
in the normal `:core:test`, on CI and on machines busy with other builds, where wall time can double. They measure the test thread's
CPU time (`ThreadMXBean`, test helper `Timing`; SQLite runs on that thread, so its work counts; wall time where the JVM gives none),
and assert a median or the best of three runs, with bounds several times what is measured. A regex case over its second is run again
up to three times and fails only if no run was within it (a regex that backtracks is slow every time). The real guards stay as they
were: the query plans (no table scan, the time indexes), and the extraction deadline, which a slow regex must never trip. The
results tests of the rules run with a generous deadline, so a pause of the machine cannot cut an extraction short in them. A memory dated after now
(the phone's clock was set ahead, then put right) is not read by the open loops' time windows until its time comes, so it is never
left open for as long as the clock was wrong. Measured in CPU time on the build machine: a day of the Day page 6 ms median, the open
loops of two years 17 ms median, a page of a person's timeline 36 ms.

## 2026-12-13 (screenshots: reading within a week, old images)

**D190. Only images expire, and only when the person confirms.** The memory of a screenshot (its item, the text read from it, the
people, dates and facts found, its links and a small preview, D192) is kept for years; only the full image may go. After the
person's setting (Settings > Screenshots: 30 days by default, 60, 90 or "never offer"; kept in the vault's `meta`, not exported) a
screenshot becomes a *candidate* (`ExpiryCandidates`) when all of these hold: it came from the screenshot watcher (D194); its text
has been read (a reading is stored, even an empty one), so the image is never the only copy of what it says; its full image is
still there and the person has not kept it; its preview exists (D192), so no image is offered or removed unseen; the person gave it
no title and no summary of their own; no open promise and no open or snoozed card (a reply owed, a follow-up, a trip) is about
it; no booking or promise was found in it (whatever its date) and no date from now on, unless the person rejected that fact; its
due time, if any, is past; and it is not linked to an important person or goal. That last rule is `ImageImportance`; its default
asks what matters to the person (program part 6, D170 to D174; `MattersImportance`): a screenshot that names a person they marked
important (`Ranker.importantPerson`), or whose words (title, text, the text read from it) are about one of their running goals
(`Ranker.goalMatch`: the goal's words, `GoalMatch`, or the sentence model when one is loaded), is kept, the same answer For you gives
for "this matters because…". It adds the people Engram sees the person deals with (D191). Engram has no other "important" mark on
items, so the person's marks are "Keep this image" on the item (and on the review, below) and a reminder set on it. **One
importance for every caller**: the app's is `Shots.importance(context)` (the default plus the reminders), and the
Settings count, the review, the removal and the night review of part 5 all use it, so the number said is the number of tiles shown.
Candidates are never removed by themselves: Settings > Screenshots shows "n old screenshots can go" and opens "Old
screenshots you may not need" (`SettingsPage.OLD_SCREENSHOTS`; route `s:OLD_SCREENSHOTS`; `OldScreenshots.intent` for a
notification; the night review of program part 5 shows `ExpiryCandidates(store, Shots.importance(context)).count(now)` and links there). The review is a grid of
previews, all selected; a tap unselects one; "Remove n images" removes the selected full images and keeps the unselected ones,
"Keep all" keeps them all. Kept means kept: a kept image is not offered again until the person switches "Keep this image" off on the
item, so the review does not ask about the same pictures every night. `ImageExpiry.remove` checks each image again in the same
transaction (a promise found meanwhile keeps it, and so does a missing preview). The review makes the missing previews of would-be
candidates when it opens, in the foreground and bounded (48, a few seconds; `ShotPreviewWork.forReview`); a screenshot whose picture
cannot be decoded at all never gets one, so it keeps its image. Each tile tells TalkBack its day, its rule-made title or first words
read from it, and when its preview cannot be shown; such a tile starts unselected. The removal is audited (`image_removed`, a count).

**D191. Every screenshot is read within a week; five days of waiting is said, and nothing else is.** The reading itself stays as it
was (D70: the OCR job, 4204, while charging and Engram is open; or "Read now"), behind the shared model lock with speech (D81): "Read
now" asks a background transcription to give way, like "Read text now". The order of work changes: what came in in the last two
days first, newest first (what the person may look for now), then the backlog, longest waiting first, so nothing passes the week
while new screenshots keep arriving (`ScreenshotBacklog.order`, from an index on the job queue). `ScreenshotBacklog.backlog(now)`
(how many wait, how many were taken five or more days ago, since when, and how many failed) is the function the morning brief and
night review of part 5 call. The week runs from when the screenshot was taken, not from when its job was queued (a screenshot kept
late, or restored, is not given a fresh week). So screenshots restored from an export, or caught up after the phone stopped the
watcher for days, show as overdue at once, all of them: that is true (they have not been read for that long), and "Read now" or a
night on the charger clears it. From five days on, the health report adds "n screenshots have waited 5 days for their
text; plug in the phone while Engram is open, or Read now" (n: the late ones) after the problems of the sources themselves (with
"Open Models" instead when no reading model is in, or when the app did not say whether one is). A screenshot whose reading failed
after every try waits for nothing, so it would pass the week unseen: the report says "n screenshots could not be read" with "Read
again" (`ScreenshotBacklog.readAgain`: their jobs queued once more from zero tries, then read now) or "Leave it"
(`ScreenshotBacklog.leaveFailed`: their jobs are marked `given_up`, stop counting and are not queued again with new models; "Read
text now" on the item still reads one), so the line can always go; Settings > Screenshots says it too. "Leave it" is a mark on the
job, and jobs are not exported: a restore queues a reading for every screenshot without one (D193), so a left screenshot is read
again on the new phone, and if it still cannot be read it is counted once more and can be left again. That is on purpose: the mark
says this phone's reader gave up, and another phone or a newer model may read it. A reading that failed because
the picture file is gone ("no such picture") is not counted and not queued again: nothing could read it. The item says since when it waits. No
notification. Besides what matters to the person (D190), the default `ImageImportance` keeps a screenshot that names a person the
person confirmed or renamed, or someone named in at least ten different captures of the last 90 days (`PeopleImportance`; a link
the person rejected does not count); the app adds the items with a reminder. `ImageImportance` is one function over a list of
candidate ids, and importances add up (`a + b`), so more can join without touching the queries. What matters (the people, the goals,
the learned weights) is read once per count or page (`ImageImportance.prepare`), and not at all while the person has no important
person and no goal; the words of a screenshot (at most 4,000 characters) are read only while a goal runs, and a quick test passes
over words that hold the first four letters of too few of each goal's words before the full match (a text with letters or marks that
folding may change is always matched in full, so the answer is the same). Over two years of screenshots with 1 to 2 KB readings, an
important person and two goals, the count takes about 0.5 s on the JVM, against 0.2 s with nothing set (`ShotsScaleTest`); the night
review can stop counting at a cap (`count(now, cap)`, "100 or more"), a few tens of ms.

**D192. A screenshot keeps a small preview.** At capture the watcher makes a preview from the bytes it has just read (`ThumbnailMaker`:
decoded at a power-of-two sample, scaled to 256 px on the long edge, WebP at quality 60 on Android 11+, JPEG before; usually 5 to 20
KB) and files it with the screenshot as an attachment of kind `thumb`, encrypted under its own key like every file. The store keeps a
`thumb` only on a screenshot, only an `image/` type of at most 256 KiB, one per item; a preview is never read by OCR. Screenshots
kept before this (and any whose preview failed) get theirs from `ShotsJobService` (4230: charging and battery not low, armed at
unlock when one is missing, cancelled at lock, never persisted), newest first, or from the review as it opens (D190). Only a real
decode failure (no size found in the picture, or the decoder gives nothing back; `PreviewSteps`) means "no preview possible"; it is
remembered as a `preview` job in state `failed` (forgotten with the item; never pending, never run), so job 4230 is not armed for it
again and again. Running out of memory, an error, a failed compression or read, or Engram locking are tried again later. Lists show
the preview instead of decoding the full picture. Forget removes the preview with the rest; exports carry it (D193). Cosmos Link
serves it under the same grant as its item.

**D193. A removal keeps the item, its text, facts, links and preview; schema 8 records it, and export format 1 carries it.** On
removal the image's attachment row (with its wrapped key) and its OCR job go in one transaction, the readings stay (their
`attachment_id` is cleared, so the export stays consistent), and the file is deleted after the commit. The file's own key goes with
its row; until SQLite checkpoints its write-ahead log the old page may still hold the wrapped key, and the flash may hold the file's
encrypted bytes until it reuses the blocks, so "deleted" means unreadable through Engram, not wiped from the chip. The item shows
"Image removed on <date>; text kept" with its preview. Where that is recorded needed a schema change: `meta` is not exported and the
event log is append-only (and drives the health report's last-capture times), but the removal date and the "keep" choice must
survive an export. Schema 8 adds `image_expiry(item_id, state 'keep' | 'removed', at)`, forgotten with its item, and two indexes
(D195), and drops the index on `items(source)` alone, which `items_source_created` now serves (each query by source was checked to
still use an index). Export format 1 now holds schemas 5 to 8: table 18 `image_expiry` and the file kind `thumb` exist only in a
schema 8 file (an earlier file holding either is damaged), an older build refuses a schema 8 file as newer, and a restore checks that
a `removed` image did not come back with its item, that states and previews belong to screenshots, and that a preview is small
(docs/export-format.md). Schema 6 is calls and places (D140) and 7 what matters to the person (D170); 8 was the next free version
when this merged.

**D194. Only the watcher's screenshots are ever offered.** Pictures the person shared into Engram, added in the capture sheet or
received any other way are not candidates, whatever their age: the person chose to keep that picture, while a screenshot is taken in
passing and its value is mostly its text. A candidate is an item whose source and kind are both `screenshot`. A later change to this
needs a decision of its own.

**D195. Two years of screenshots: what they take and how they stay fast.** At 15 screenshots a day, two years is about 10,950.
Full images (a phone screenshot is roughly 0.3 to 1.5 MB, say 0.6 MB): about 6.6 GB if every image were kept; with the default 30
days and the review confirmed, about 0.3 GB of recent images plus whatever the person keeps. Previews: about 12 KB each, about 130 MB
for two years. Text: a screenshot's reading is usually 0.3 to 2 KB (Devanagari takes three bytes a character), and with its
full-text rows, facts, links and a 256-float vector (1 KB) the database grows by about 3 to 5 KB per screenshot, 35 to 55 MB for two
years. So after two years the memory of the screenshots is about 0.2 GB, and the images are what the setting and the review decide.
`ShotsScaleTest` writes such a history (10,965 screenshots with text, facts, links and preview rows, beside 29,240 other items) and
checks that the old-screenshot count, a page of candidates, the waiting list and a day's items each take well under 1.5 s on the
JVM (tens to about 200 ms here), and the whole count while goals run under 4 s (about 500 ms here, near 1 s on a loaded build
machine, so it has its own bound), and come from indexes (`items_source_created`, `jobs_kind_state`, added in schema 8, and
`items_created`); not measured under SQLCipher on the owner's phone. A page of candidates is read a few times its size at a time (four
times, at least 64 rows), then filtered by importance, and only the page gets the words that name its tiles.

## 2026-12-13 (morning brief and night review, program part 5)

Numbered from D160, the block of part 5 of the "basic Engram" program.

**D160. Exactly two scheduled notifications a day, inexact, never late.** The morning brief (default 07:30) and the night review
(default 21:30) are the only notifications Engram schedules; "Remind me" (D104) stays as it is, because the person asked for each
one. Each brief has its own switch and time in Settings > "Morning brief and night review" (both on by default; nothing is posted until
Android allows Engram's notifications, which the setup guide's step asks for after saying why, as for reminders).
The morning time can be set from 04:00 to 11:30 and the night time from 17:00 to 23:45, so a brief always belongs to one date and its
latest moment is clear. Each is an `AlarmManager.setWindow(RTC_WAKEUP, time, 15 minutes)` alarm (request codes 4225 and 4226, from
the block of part 5); no SCHEDULE_EXACT_ALARM or USE_EXACT_ALARM, no wake lock beyond the alarm's own broadcast, no polling, no
foreground service, no job. The rules are plain functions (`BriefSchedule`, tested): the next slot is the next date whose time is still
ahead (a time that does not exist on a day the clocks go forward moves to the first time that does; one that happens twice takes the
earlier); a brief is posted only between its time and its deadline (12:00 for the morning, 03:00 the next day for the night) and only
if none was handled for that date; otherwise it is skipped and the next one armed. "Handled" is kept apart from "posted": a brief
Android refused to post, or that failed while being composed or posted, is handled for its date too, so its alarm moves to the next
date instead of firing again at once (a refused post had re-armed the alarm for right now, every 15 minutes until the deadline). Nothing
is armed, and an armed alarm is cancelled, while there is no memory (the vault's `vault.ok` is absent: never made, or deleted; the
receiver also checks it before it reads anything) or while Android does not let Engram post; Engram arms them again each time it comes
to the front (on the receiver's own thread, so that arming and the one after a fire never race), so a permission granted later starts
the briefs. The first arming with nothing handled yet (a new memory, or after deleting one) is noted per brief, in plain preferences
(kept through switching and retiming, gone only when the briefs' settings are cleared); a slot whose time had already passed at that
first arming is not posted late: its date counts as handled. A slot that came due after it fires as usual, even when the phone locks
or Engram comes back to the front after the slot and before its alarm arrives (late in its window, or held back by Doze): a memory
made at 06:00 gets its 07:30 brief, one made at 08:00 starts with the night review. A brief posted before 06:00 (a night review that fired after midnight)
is silent. So a phone that was off at 07:30 and comes on at
13:00 gets no morning brief that day, and a phone that changes time zone gets each brief at the new local time. The alarms are armed
again at boot (the existing boot receiver), at TIME_SET and TIMEZONE_CHANGED, at MY_PACKAGE_REPLACED (one new non-exported receiver),
at every lock, and when a brief setting changes.

**D161. The brief digest: worked out while open, sealed under its own Keystore key, one file, gone with any forget.** At 07:30 the
memory is closed and must stay closed. So whatever a notification will say is computed while Engram is unlocked: at every lock
(before the database is closed), once after each unlock's inbox drain, and when a brief setting changes; for the next morning brief
and the next night review, each for its own date and ranked as of its own time. At the lock the keys wait for it, so it has a deadline
two seconds ahead, checked before the slow steps, between the morning part, the night part and the withheld list, and again before
the write: past it, no digest is written (an older one is deleted) and the lock goes on, so the keys stay at most one step past the
two seconds. Any failure while making or sealing it (the Keystore refusing, a full disk) deletes the digest too; the paths that close the memory at once
(making, restoring or deleting the vault, a change of key) do not make one. It holds counts and at most five lines of at most 60
characters each, already worded, plus the calendars to read live (D163); with "Counts only" no lines. It is AES-256-GCM under a
separate Android Keystore key, `engram.brief.v1`, with no user-authentication requirement (else the locked alarm could not open it),
in `files/brief/digest.sealed`, never in a snapshot (not on the allowlist), an export or Android's backup. Every forget deletes it at
once (a hook on the Forgetter for every path) and a new one is computed straight after (a digest is made and written under the
store's lock, so one made just before a forget is never written after it); the same hook takes a brief shown on screen away (as a reminder goes with its item); forget everything and deleting the vault
delete the key too; pausing a source, switching a source off and turning both briefs off delete it. Why not the sealed inbox's
public key: the inbox is write-only on purpose, nothing locked can read it. Why not plain preferences: the lines are personal, and the
file costs one Keystore call. The threat model says what a thief and root can see ("Morning brief and night review").

**D162. What the notification may say.** `VISIBILITY_PRIVATE`, with a public version that names nothing ("Your morning brief is
ready"). Notification text leaves Engram (watch, computer, notification listeners, maybe the lock screen), so: nothing from calls or
places, ever, not even in a count (missed-call loops are left out of the counts; the day sentence keeps only its promises or "things
kept"); no text of an item classified sensitive (it is counted); at most three open loops and five lines, each a template filled with a
short fragment and cut to 60 characters. The live calendar read (D163) never reads an event's location; an event's title is shown, and a
title can name a place ("Dinner at Bukhara"). An event the memory forgot (its tombstone, including "Not part of my day" on the Day
page), holds as sensitive, or whose title the sensitivity rules mark sensitive, is shown by its time only ("09:00 Private event"):
the digest carries short hashes (the first 8 bytes of SHA-256) of those instances' keys (calendar, event, start): every forgotten one
(the newest 2,000), every sensitive one from yesterday on (the soonest 2,000), and the series (calendar, event) of every sensitive one,
so marking one meeting of a weekly series keeps the rest of it private, those the sync has not brought in yet included. The receiver
asks the system calendar for each instance's event id to match them. Settings offers "Show a few lines" (default) and "Counts only". A brief is never silent: with
nothing due it says "Nothing due today" with the first event, if any, so the person learns that no news is news. One channel,
"Morning brief and night review", default importance, no sound of its own; the reminder channel is separate, so the person can mute
one and keep the other.

**D163. At fire time: the digest, the system calendar and plain preferences, never the vault.** `BriefReceiver` (not exported) hands
the work to `BriefFire` in `:core`, whose only inputs are interfaces: the digest reader, the live facts (events from
`CalendarContract.Instances` for the calendars the digest names, read only while the calendar source is on in the plain copy of the
switches and calendar access is granted, and only when each calendar's account and name still match; and the automatic backup's state
from its plain preferences, so a backup made overnight is not reported late), the ledger of what was posted, and the poster. It cannot
open the vault (a test checks its inputs and the receiver's source). A digest made for another date is stale (Engram was not opened
since), and so is a night part made before the start of its own date (Engram locked late the night before): its counts are not
shown; the notification gives the live events and "Open Engram for today's brief". The receiver hands its work to one background
thread with `goAsync()` and always finishes. Tapping it opens Engram's unlock, then the brief screen of that brief's own kind and
date (the intent carries both, nothing else), computed live.

**D164. What each brief says, and the brief screen.** Morning: today's events (live), the first one prominent; the person's promises
and reminders due today and overdue; the open loops in part 7's order (the Ranker of D170 through `MattersRanker`, D185), three in
the notification and ten on the screen, with "N more open loops" opening the Open loops screen (the notification counts them all); promises
made to the person that are due today; apps that went unusually quiet (the `HealthCheck.report` of D122, with the same signals the
setup guide gathers); a backup problem, only when there is one (D135); the screenshot backlog, only when a screenshot waited five days.
Night: the day's sentence (the Day page's header, D150) with "Open today"; loops opened today and promises made today, to confirm or
correct (a promise made today is listed once, as a promise); "23 old screenshots can go", only when there are some, opening the old-screenshots review; tomorrow's first event. The
screen (from a sun button on Home, "Today's brief", and from the notification) shows the morning brief until 16:00 and the night
review after (until 03:00), the other one a tap away; it is computed live from the open memory, includes calls and places, and links to Settings. Every line says
why it is there (the Ranker's reasons, or "Due today", "Overdue since Tuesday", "In your calendar", "Usually keeps 30 a day; nothing
since 08:10") and opens its source; every line has its correction in place through the existing calls: Done (a promise ticked off, a
loop closed by `OpenLoops.done`, a reminder cancelled), Not a loop (a promise dropped and its fact rejected, as the item screen does, or
`OpenLoops.notALoop`), Not important (the feedback of D173, with Undo; never on a missed call, which is never given to "What matters")
or Snooze (`OpenLoops.snooze` until 06:00 tomorrow, as the Open loops screen's "Tomorrow"), each only where that call exists. The lines are
templates (`BriefPhrases`, string resources in the app, English in `:core` for tests), so Hindi is a translation.

**D165. Built against small interfaces while parts 4, 7 and 8 merge.** The brief reads open loops, the day's sentence, the screenshot
backlog and the old-screenshot count through `LoopFeed`, `DayHeaderFeed`, `BacklogFeed` and `OldShotsFeed`. Part 7 is on main:
`OpenLoopsFeed` is `OpenLoops.list` with `LoopFilter(includeLocal = ...)` passed explicitly, in its order and with its reasons; the
digest always asks with `includeLocal = false` (D181), so missed calls never reach it, and only the brief screen asks for them. A loop
part 7 shows as "probably done?" (D183) is left out of the brief: the brief is for what still needs the person, and the Open loops
screen asks about it. A promise loop carries the commitment behind it, so a promise already listed as due or overdue is not listed
again as a loop. Part 4 is on main:
`DayHeadlines` is the Day page's own sentence (`DayAssembler`, `DayPhrases` from its strings), and the notification's version of it is
the same summary without places, people met and calls (people on answered calls are among those met). Part 8 is on main too:
`ShotsBacklog` is `ScreenshotBacklog.backlog`, a morning line only when a screenshot waited five days (opening Settings > Screenshots);
`OldShots` is `ExpiryCandidates(store, importance).count(now, cap = 100)` with the app's `Shots.importance(context)`, the same as the
review screen, so the number said is the number of tiles shown; a count at the cap is said "100+ old screenshots can go". The night
line opens the old-screenshot review, and the night notification gets a "Review" button that opens it too (request code 4227 from
part 5's block; it only opens the page, where removing asks). Part 8's failed readings ("could not be read; Read again") are not in
the briefs: the setup guide's health line has them.

**D166. "Brief posted" goes to the activity log, with counts only.** A notification is data leaving Engram's screen, so the activity
log should show it; but the receiver cannot open the vault. It notes in plain preferences which brief was posted when, with its counts
(numbers only), and the next unlock writes one audit row per note (`brief_posted`, data class `brief`, the counts in the detail, never a
title) and deletes the note. What the brief screen shows is not logged: it is Engram's own screen, like Home.

**D167. No "things Engram was unsure about" line yet.** The rules' confidences are not calibrated (a 0.6 date is not right 60 % of the
time) and nothing on main asks for a correction of a low-confidence fact cheaply, so such a line would be noise. The night review asks
to confirm the loops and promises of the day instead, which is where a wrong guess costs most. Revisit with real use.

**D168. The setup guide covers the briefs.** The notifications step is needed while Engram cannot post, or while a brief is on and the
briefs' own channel is blocked, and says it is for reminders and the briefs. The maker step says that a phone that stops Engram
(MagicOS: "Manage manually", auto-launch on) may keep the briefs from arriving. The briefs' settings page says the same, with a way to
the guide, on a phone with such settings, and says so when Android does not let Engram post. Both reuse part 1's flows.

**D169. Composing a brief stays under 300 ms.** A test fills two years of a plausible life (150 notifications, 6 stays, 8 calls, 15
screenshots, 3 events and a promise a day, 40 people) straight into the schema and composes both briefs for many days. As D187 has it,
the test counts the test thread's CPU time, not wall time (other builds on the machine once pushed a wall-time 95th percentile to
255 ms), and bounds the median at 300 ms, with a loose 600 ms on the 95th percentile that only catches a few days gone far wrong;
the times are printed (no phone was measured). Only indexed reads by time
and the open commitments are used; the quiet-apps check reads the last 56 days of the watched sources, as part 1 does. The first
measurement was 280 ms at the 95th percentile, almost all of it `Graph.entity`, which counts every link of a person to give one name;
the briefs read names in one query instead, and the same measurement is now about 60 ms for either brief and 90 ms for the digest
(both briefs). The digest is made at most once per unlock (after its first drain) and at the lock, not after every capture. Part 7's
`OpenLoops.list` grows with the number of memories newer than the day asked about, so the test does not measure days of the past on a
database that already holds their future: it measures the 14 newest days, newest first, and before each removes the memories made after
it, so each day sees its own past only, as a phone that ran two years does. The questions in it carry who was asked (`askedOf`), as the
extractor writes them, so reply loops are listed (the test checks it). Measured so on the build machine, with part 8's screenshot counts
in, in wall time: morning p95 about 48 ms, night 65 ms, digest (both) 86 ms; in CPU time: medians 18, 22 and 34 ms, p95 28, 41 and
55 ms. Not measured on a phone.

## 2026-12-15 (the miuix look, UI redesign part 1)

Numbered from D200, the block of the UI redesign. Part 1 is the foundation (library, theme, shared building blocks), Home, the lock
screen and the first run; parts 2 and 3 move the other screens to the same building blocks.

**D200. miuix 0.9.4 draws the new look.** The owner found the stock Material 3 screens "horrible and scary": a purple-blue palette,
dense grey text, outlined cards and warning-style copy. The new look is the calm, picture-first layout of Nothing's Essential Space,
drawn in the style of Xiaomi's HyperOS with miuix (`top.yukonga.miuix.kmp:miuix-ui` 0.9.4, the newest release that is not a
prerelease; Apache-2.0; minSdk 24). It is built with Kotlin 2.4.20 and Compose 1.12, which match this build (Kotlin 2.4.21, the Compose
BOM 2026.12.00); nothing in Kotlin, AGP or Compose was upgraded for it. Its Compose Multiplatform dependencies resolve to the AndroidX
artifacts the app already pins. It brings `miuix-core`, `miuix-squircle`, `miuix-shader`, Poko's annotations and materialkolor's
`material-color-utilities` (for miuix's wallpaper colours, which Engram does not use; MIT, a port of Google's Apache-2.0 code); every
one is Apache-2.0 or MIT, listed in `docs/licenses.md`. Two resolved versions move: `androidx.navigationevent` goes from 1.1.0 to 1.1.2
(miuix asks for the newer patch), and `org.jetbrains.compose.material3:material3-window-size-class` comes in at `1.12.0-alpha03`, a
prerelease (the alias JetBrains publishes; its code resolves to the AndroidX window-size-class the app already pins). None declares a permission, provider, service or receiver, and the manifest check passes on both APKs.
`miuix-preference` (HyperOS settings rows) is not added yet: part 1 has no settings rows; the part that rebuilds Settings adds it, with
the same check. Only the system font is used: no font of Nothing's, no logo, icon or illustration of theirs, none of their words.

**D201. One palette, the same on every phone.** A soft grey page (#F2F2F2; dark: black), white cards (dark: #1C1C1E) with about
20 dp corners (miuix draws them as squircles), no outlines and no shadows. One accent for switches, checkboxes, links, the chosen
filter and the one primary button of a screen; secondary buttons are miuix's grey ones. Red only for an error and for forgetting. No wallpaper (Monet) colours any more: Engram looked different on every phone, and its screenshots could
not show what a person would see. `EngramTheme` provides `MiuixTheme` with these colours (and the content colour miuix leaves unset)
over a Material 3 `MaterialTheme` mapped to the same look, so the screens not rebuilt yet already sit in the family: the page is
`background`, every surface a card, sheet, menu or dialog is drawn on is white (`surface`, all `surfaceContainer*` but the highest),
outlines are faint, secondary and tertiary are quiet greys and slate blues (no purple, no pink), there is no tonal tint, the shapes
are 8, 12, 20, 24 and 28 dp, and the type scale takes miuix's sizes (titles 32, 24, 20, 17; body 16 and 14; notes 13 and 11) with no
fixed line height and no extra letter spacing, so Devanagari is never clipped. The title bar of `ScreenFrame` takes the page colour.
The quick-capture sheet uses the same theme.

Every text colour passes 4.5:1, worked out with the WCAG formula. miuix's own blue #3482FF does not: white on it is 3.6:1, and as text
it is 3.3:1 on the page and 3.2:1 on the pale blue of a chosen filter (#EAF2FF); its red #E94634 is 3.5:1 on the page. Our 15 to 17 sp
button labels are not "large text" (18 sp, or 14 sp bold), so 3:1 is not enough for them. So in light mode the accent is a deeper
blue of the same family, #2563EB: white on it 5.2:1, on the page 4.6:1, on a card 5.2:1, on #EAF2FF 4.6:1 (the chosen filter's text
and the soft badges use it too). In dark mode no blue can carry white text and also be read as text on black, so the accent is a
lighter blue, #5C9DFF (7.7:1 on black, 6.3:1 on a card), and what is written on it is dark navy #06204A (5.9:1): the primary buttons
and the "+" are light blue with dark words, in miuix and in Material alike. Errors are #C62828 in light (5.0:1 on the page, 5.6:1 on a
card) and #FF6B5E in dark (7.5:1 on black, 6.1:1 on a card). The grey second lines are miuix's 60 % black (5.5:1 on the page, 5.3:1
on the switch's track) and 50 % white in dark (5.2:1 on a card). The chosen segment of Home's switch is black (dark: white) text on a
white (dark: #4A4A4D) pill, with its icon in the accent where the switch is wide enough for icon and name (on a phone's bar only the
name fits). Not checked on a phone: how HyperOS and MagicOS system fonts set these sizes.

**D202. Home: a headline, sections, a grid and a floating bar.** For you starts with today's date and three round buttons (the Day page
of today, the brief of now, Lock now: what the title bar had), then a sentence that counts what is waiting, the counts in bold ("You
have 1 reply owed, 1 thing to do and 2 things coming up.", plurals from resources; "Nothing needs you right now." when there is
nothing, "Nothing kept yet." with the old line about sharing when the memory is empty). Then the gentle prompts (D203), the open-loops
row, and the sections under small uppercase letter-spaced labels: TODAY (dates found for today and promises due today or late), NEEDS
YOU (reply-owed and follow-up cards, then the other promises) as task rows inside one white card, and COMING UP (trips and dates found
in what was kept) as wide cards in a horizontal row, all as tall as the tallest, each with its facts as pills and a picture when there
is one; a trip has its two buttons ("Dismiss" grey beside "Add to calendar" in the accent), a date opens what it was found in. The
headline counts exactly those rows: the replies owed and the things to do are the rows of TODAY and NEEDS YOU (a date found for today
is a thing to do), the things coming up are the cards of COMING UP, and what waits behind "N more for later" is not counted (a unit
test holds the counts to the sections). A task row's circle is its "I replied" or "Done" (the same action the button
was, said to TalkBack as "I replied: Riya asked about Friday"); a tap on its words opens what it is about (the card's "Open"); under
its title is the card's own line (the question asked, when it is due), never replaced by the ranking's; its "more" button (named
"More options for ...", as the feedback button was) shows why it is there (the ranking's line and the card's own sentence, D170) and
holds everything else: "Draft a reply", "Tomorrow", "Dismiss", AI from Atom, "Not important", "More like this".
Cards below the priority line stay behind "N more for later". Everything is a two-column staggered grid of capture tiles
(`LazyVerticalStaggeredGrid`) grouped by day under the same labels, each day's label opening that day (D153), with the filters as pills
above. Search is no longer a field at the top: the floating bar at the bottom holds a round "me" button (a person glyph, never a photo;
it opens Settings), the For you | Everything switch, a round search button that opens the field over the top (back or its close button
closes it; with nothing typed it says in one line what search finds), and a round accent "+" that opens the capture sheet; the big
"Add" button of the shell is gone. Each part of the switch is a tab whose touch area is the bar's whole height (52 dp, 48 in a narrow
pane); only the white pill drawn in it is inset. At a large font size (130 % and up) the switch has a row of its own above the round
buttons, and the buttons of a card stack instead of sitting side by side, so no word is cut; the lists leave room for the taller bar.
The bar sits on the solid page colour with a 24 dp fade above it, so nothing shows through around its buttons, and a message (with
its Undo) appears above the bar, not over it. Where the bar is narrow (the list pane when unfolded) the switch shows the
unchosen side as its icon only, still named for TalkBack. Content scrolls under the bar and leaves room for it at its end. The unfolded two-pane layout is unchanged: Home is the list pane, with its own bar; what is open
beside it is marked in the accent (a ring round a trip, a date or a tile; a pale blue task row). Every action Home had is still there and named for TalkBack.

One behaviour is new, on purpose: Undo after the circle. The circle sits right beside the words that open a thing, and "I replied" on
a reply also marks its message done, so a slip costs more than a tap. After a circle, "Marked as done" shows for a few seconds with
Undo (the snackbar's long duration), as "Not important" already does (D173). The Undo puts back exactly what the tap changed and
nothing else: the card's state, when it was acted on and its snooze; the promise's state; the owed message's state; and the day's
"acted" count of the day it was counted on (even when the Undo comes just after midnight), which goes back down (a row that reaches 0
is removed), so the Privacy screen's statistics show the tap as never made. A second "done" on a card that is no longer open or
snoozed, or on a promise that is no longer open, changes nothing and offers no Undo, so a double tap cannot leave the first tap's Undo
with nothing to put back; Home also ignores a second tap on a circle while the first is still being written.
For a promise's circle, the follow-up card made from the same promise, which the next refresh resolves, comes back too. It only puts
back what is still as "done" left it, so nothing changed meanwhile is overwritten. `CardEngine.undoDone` does it, from the
`DoneUndo` that "done" now returns (`CardEngine.promiseDone` for a promise; Cosmos Link callers ignore it), and a unit test checks the
round trip row by row (`CardDoneUndoTest`). The Undo is offered in Engram only, never to another app.

**D203. Tone: fewer words, no alarms.** The prompts (save your backup words, set up Engram, what matters to you) are suggestion cards: a
title, one line, a grey "Not now" beside the one thing to do, a soft blue icon; never a warning colour or a bordered alert. No "Why you
are seeing this" block on the list: the reason moved behind each row's "more" button, word for word. Red stays for real errors. What is
sensitive, forgotten or only on this phone is still said wherever it was said; part 1 removes no safety text.

**D204. Lock and first run: a calm page.** A big title, a short line, and at the foot one accent miuix button ("Unlock", "Start") with
the other choice as plain accent text ("Use my backup words", "Restore from a backup"); the no-screen-lock way in stays a grey button,
so it never looks like the way forward (D20). A problem is said in red and read out by TalkBack. The building block (`CalmPage`) is
shared for other full pages. The words typed to recover and the restore step keep their layout and take the new theme.

**D205. Shared building blocks, in `ui/common`.** `SectionLabel`, `GroupCard`, `PillChip`, `SuggestionCard`, `TaskRow`, `EventCard`,
`CaptureTile`, `FloatingBottomBar` with `BarButton` and `SegmentedPill`, `CalmPage` with `CalmTitle`, `CalmText`, `MainButton` and
`QuietTextButton`, and `BlockDefaults` for their sizes. Each is drawn with miuix, keeps 48 dp targets and TalkBack labels, and says in
its KDoc what it is for, so the later parts rebuild the item page, the capture sheet, Settings, open loops, people, the Day page, briefs,
what matters and setup from them rather than drawing each screen anew. Material components stay where miuix has none yet (menus, the
search field, date pickers). Everything in them that can be tapped is at least 48 dp in both directions (the circle, the "more"
button, the switch's parts, card buttons, a tappable pill through `minimumInteractiveComponentSize`); the round bar buttons are 52 dp,
48 in a narrow pane. A row of a card (`TaskRow`) is at least 60 dp high; its words are a 48 dp
target of their own. `MainButton` tells TalkBack its words and "Working" while its spinner shows.

**D206. The screenshots show the new look.** The JVM screenshots in `docs/screens` are drawn again with the new theme (light and dark,
phone and unfolded). The made-up reply card in the screenshot data now carries the card engine's own actions ("Open", "Draft a reply",
"I replied", "Tomorrow", "Dismiss"), and every made-up thing on For you has a ranking, as in the app, so the pictures show what a phone
shows. Home is also drawn at the largest font size (200 %, phone, `home-font-200-*` and `home-everything-font-200-*`), so the bar and
the cards are seen not to cut words. The pictures come from Robolectric's
software drawing, so the exact corner curve, the font and the shadows on a real phone have not been checked against them.

## 2026-12-15 (the miuix look, UI redesign part 2)

Part 2 moves the content pages to the building blocks of part 1 (D205): the item page, the capture sheet, search results, the Day
page, the brief and the AI views on Home. Nothing they do changes; only where things sit and what draws them.

**D210. Page blocks, in `ui/common/PageBlocks.kt` and `CaptureRow.kt`.** What two or more content pages need, each with its KDoc, 48 dp
targets and TalkBack names: `LargeTitlePage` (miuix's large title on the grey page, folding into the bar as the content scrolls, a
back arrow, round actions) and `SmallTitlePage` (the small bar of a page that opens one thing); `PageIconButton` (a round 48 dp icon
button); `CardRow` (a 56 dp row of a white card: an icon in a soft round badge, words, a grey line, a chevron; red words for what
forgets, the accent for a link); `FoldRow` (a row that folds something away, its state read by TalkBack); `RowDivider`; `CalmDialog`,
`DialogButton` and `CalmConfirmDialog` (miuix's `WindowDialog` with grey buttons, the accent for the way forward, red words for what
deletes, stacked at a large font size); `CalmTextField` (miuix's text field, the label inside or floating above); `PageHeadline`;
`SoftBadge`; `LinkPill` (a pill in the accent that leads somewhere); `extractionIcon`; `Modifier.cardSlice` (a row of a white card
drawn row by row in a lazy list, so long lists stay lazy); `CalmSearchField`; and `CaptureRow` (one capture as a row: its picture or
its kind's icon, title, one line, where it came from and when), which replaces Home's `FeedRow` and is used by search and the Day page.
They live in new files so the other part of the redesign, done at the same time, does not collide with them. In part 1's
`Blocks.kt` one thing changed, backwards compatible: `CardButtonSpec` takes `enabled` (default true), for Ask's "Saved".

**D211. The item page: one capture, picture first.** The item page has the small bar (the kind as its title, a back arrow), then the
picture with round corners, the title and summary large, and the facts as pills: where it came from, when (a link pill that opens
that day when the page knows how), and up to six facts found in it, each with its kind's icon. A voice note's player, a call's or
stay's details and a note's text sit in one white card; the text read from a picture in another. What can be done with it is one
card of rows: the quick actions (Add to calendar, Remind me with its choices in a menu, or the reminder set, which cancels; Open
link), Share, Edit, and "Open in Atom" (it was in the "more" menu; the bar at the bottom is gone, so it is a row now). "Why Engram
noticed this" folds the details away (privacy, the facts to confirm or take out, promises, links, attachments): every one of them is
still there, a tap away, opened at once when the page is opened for it. "Forget this" is a red row of its own card, with the same
confirmation. The dialogs (edit, forget, name a call or a place, correct a transcript, delete a place) are `CalmDialog`s with the same
words and the same checks.

**D212. The capture sheet is miuix's bottom sheet.** "Keep something" is a `WindowBottomSheet`: the title in the middle, X on the left
to cancel and a Save pill on the right (no buttons at the foot), three tiles to choose a note, a voice note or a picture (the chosen
one pale blue, a tab to TalkBack), then a large text field (20 sp, five lines) for a note, the recorder for a voice note (an 80 dp
round microphone; while recording a grey box with a red dot, the time and the level, "Discard" grey with red words and "Stop and
save" in the accent) and the picture with a "Choose another" pill over it. While recording, the sheet cannot be swiped or tapped
away and the X is hidden, as before; leaving the screen still stops and keeps the recording. The quick-capture activity uses the same
header, Save pill and field. The sheet and the dialogs are their own Android windows, made with the default secure policy, so they
take `FLAG_SECURE` from the activity when "Hide Engram in screenshots" is on, as Material's sheet and dialogs did (checked in miuix's
code; not seen on a phone).

**D213. Search results are calm rows in a white card.** The search field is a round white field on the grey page with its close
button; the results are `CaptureRow`s in one white card under "Best matches", each saying the day and the time (a search reaches back
over many days), with the matched words as its line; "Show more results" is a white button. Ask (D115) is a small accent pill at the
right, with "Work question" as a pill beside it when it is offered (D174), off for each question, as before.

**D214. The Day page: a timeline of white cards.** The large title is the day ("Today", "Yesterday", a date), with the note and "more"
buttons. Under it a bar moves a day back or forward, with the date in a white pill that opens the date picker (Material's, kept; the
whole date, or the short one in a narrow pane or at a large font size), and the swipe still turns the day. The day's sentence is the
headline; its people are pills that filter it, with the line that says so and "Show everyone" and "Open" as accent text. Then the
timeline: a label for each clock hour in which something begins (all-day meetings under "All day"), the entries of the hour as rows
of one white card (their kind's icon, the words, a grey line and small pills for the time, how long a stay was and where a meeting
is), and a time not known or spent moving as a quiet grey line between the cards, not a card. A missed call is red. A captured thing
is a `CaptureRow` with its picture. An app's notifications are one row that opens into them, in the same card. Every row keeps its
"more" menu (Material's menu, D205). The dialogs (a note, "Not part of my day", delete an hour) are `CalmDialog`s with the same words;
delete an hour lists its hours as rows that turn pale blue with a check when chosen (radio buttons to TalkBack) and its two
checkboxes are miuix's.

**D215. The brief: a headline and sections, like For you.** The large title (Morning brief or Night review) with the switch to the
other one and the brief's settings as round buttons. A headline counts what needs the person: the morning how many things are due
(reminders, promises, open loops, what someone promised them) and, in grey, how many events; the night how many things started today
and how many events tomorrow. It is never silent (D164): with nothing due it says "Nothing due today", with nothing to confirm
"Nothing to confirm today". Then each section is a label over a white card of lines (the line, and why it is there, in grey); a line's
corrections are small accent pills under it, each still read by TalkBack with the line it is for; "N more open loops" and "Open today"
are the last rows of their cards. `BriefContent` is the screen without its model, for the screenshots.

**D216. The AI views on Home.** The Ask answer is a white card: a small accent heading, the question in grey, the answer as plain
selectable text, who answered and where, the items it used as pills that open them, and Copy, Close and Save as buttons ("Saved",
not tappable, once saved). A draft or summary for a card is a `CalmDialog` with Close and Copy (Stop while it works). Nothing in them
sends anything, and an answer is still kept only when the person taps Save.

**D217. Dialogs move to miuix, with the same confirmations.** Every dialog of these pages is a miuix `WindowDialog` (through
`CalmDialog`); each asks what it asked before, with the same words, and a destructive action is still a second tap. Material stays for
the date and time pickers and the menus (D205). A miuix dialog is dismissed by back or a tap outside, as Material's were.

**D218. Screenshots of the content pages.** New pictures in `docs/screens` (`ContentScreensTest`): the Day page (phone; unfolded beside
an item opened from it), filtered to one person, empty, and at the largest font size (200 %); the morning brief (phone and unfolded),
the night review, and a morning with nothing due; search results (phone; unfolded beside the item opened) and with an Ask answer;
and recording a voice note in the sheet. The item and capture pictures are drawn again. The capture sheet is drawn as miuix draws it
(white, round top corners, 24 dp at the sides), on its own, without the dimmed page behind.

**D219. Not checked on a phone.** How miuix's sheet and dialogs behave with the keyboard and the gesture bar on HyperOS, MagicOS and
other skins, back gestures and predictive back on them, `FLAG_SECURE` on those windows while the switch changes with one open, the
large title folding on a real scroll, and TalkBack reading the new rows in order. The JVM pictures use Robolectric's software
drawing; contrast was worked out from the colours (D201), not measured on a display.

## 2026-12-15 (settings in the miuix look, UI redesign part 3)

Part 3 of the redesign moves Settings and every page under it, Privacy, Set up Engram, What matters, open loops, a person's page and
the two pages where backup words are typed (restore, recovery) to the HyperOS look of D200 to D206. Nothing they do has changed: the
same switches, the same questions before anything is forgotten, the same typed phrases, the same secure windows while words are typed.

**D220. miuix-preference 0.9.4 for the settings rows.** `top.yukonga.miuix.kmp:miuix-preference` 0.9.4, the same project and release
as `miuix-ui` (D200); Apache-2.0 (its POM). It moves no resolved version (the dependency report gains only it and its Android
artifact), and its manifest declares nothing but its package and minSdk 24, so the manifest check passes on both APKs. Engram uses its
dropdown row (`WindowDropdownPreference`); the arrow, switch and choice rows are drawn on miuix's `BasicComponent` in `ui/common`
(D222), because miuix's own switch row puts the switch beside the row as a second TalkBack target.

**D221. One page shape for Settings: the shared large title over a lazy list.** Every Settings page, Set up Engram, What matters,
open loops and a person's page are a `LazyTitlePage` (`ui/common/SettingsBlocks.kt`): part 2's `LargeTitlePage` (D210; miuix's large
title on the grey page, folding into the bar as the content scrolls, a back arrow, round actions) with a lazy list of grouped cards
inside it, kept at a readable width in the middle of a wide window, and an optional bar at the foot (the buttons of a review). There is
one large-title page in the app; Settings only adds the list. (Before part 2 was merged this part drew its own title; it was folded
into part 2's when both met.)

**D222. Rows in white cards, with small grey titles.** A page is groups: a small grey title (a heading to TalkBack, in the grey that
passes 4.5:1), a white card of rows, an optional short grey line under it. The rows are `ArrowRow` (opens something: an icon in a soft
blue circle, a title, an optional summary or value, a chevron; red words for forgetting), `SwitchRow` (the whole row is one switch to
TalkBack; an optional 48 dp "About" button before the switch opens the longer reason), `ChoiceRow` (one of a few, a radio button to
TalkBack, a blue check), `DropdownRow` (a short choice whose value is drawn in the readable grey, not miuix's lighter one), and
`TextRow`, `NoteRow`, `ValueRow` for what cannot be tapped. Small buttons inside a card (`SmallButton`, `RowButtons`) wrap to the next
line at a large font size instead of cutting words. They are shared in `ui/common` with KDoc because every page here uses them.

**D223. Settings in four groups, Forget last.** The list starts with Set up Engram, then You (What matters to me, Morning brief and
night review), What Engram keeps (Sources, Screenshots, Calls and places), Safety (Backup, Privacy, Lock) and Advanced (Models, Other
apps, Activity log); Forget is alone at the bottom in red, and "Nothing leaves this phone" closes the list. Calls and places, Lock,
Other apps and the Activity log were parts of the Sources and Privacy pages; they are pages of their own now, so each page is short.
`SettingsPage` gains `CALLS_PLACES`, `LOCK`, `LINK` and `ACTIVITY`; a page is saved by name, as before, so a saved stack still opens.
On Other apps, which request's confirmation is open (`asking`, the request's id only) is now kept with `rememberSaveable`
rather than `remember`: after a rotation or the process being recreated the same confirmation comes back, and it still needs the
second tap (Confirm in that dialog) before anything is allowed; a request that is gone by then opens nothing.

**D224. Calm dialogs; the word dialogs stay secure.** Confirmations (forget a source, forget everything, delete the vault, a model's
fingerprint, pause or delete calls and places, merge or forget a person, set up steps) use part 2's `CalmDialog` and
`CalmConfirmDialog` (D210): at the bottom of a phone, in the middle of a wide screen, the same title, the same words. Settings adds
`dialogButtons` (the usual Cancel and confirm, red words when it forgets), `InfoDialog` (a reason with Close) and
`CalmTypedConfirmDialog` (the button works only once the phrase is typed, matched as before: spaces around it and letter case aside).
Part 2's `CalmTextField` gains three optional parameters, `error` (a red line under it, read out, and a red edge), `enabled` and
`words` (the password keyboard of backup words: no suggestions, no learning, no capitals), and its label is drawn in the readable grey
(4.5:1, D201) instead of miuix's lighter one, which measured about 2:1 on its box. The dialogs where backup words are shown or typed
(type your words, the export phrase) and the request of another app keep Material's dialog: miuix's window cannot be made secure or
hardened against overlays, and those must be. Date and time pickers stay Material (miuix has none).

**D225. Long reasons behind "Learn more"; safety lines stay.** Where a page explained itself in a paragraph, the paragraph moved
behind a "Learn more" row or an "About" button beside the switch (AI from Atom's modes, why each source is asked for, using GPS now
and then, the restore's notes on models and calendars), word for word. What a person must see before deciding stays on the page,
short: a source's one-line summary and when it last kept something, "Passive only", that every source starts off after a restore,
that the backup words open a copy of the memory, that nothing is removed until you confirm. Two summaries on Sources that only
repeated the source's name now say what is kept ("Only the pictures you choose with Add", "Recorded only between your two taps"), and
Other apps points to the Activity log by name, since it is no longer below.

**D226. Backup, automatic backup and export as cards.** The backup words sit in one card: what they are, the one warning on a soft blue
callout, the words in a grid of three columns (numbered, monospace), and Copy and "I saved them" side by side (stacked at a large font
size). Automatic backup, export and restore are groups under it, with their status lines and buttons in the cards. The screen stays
secure while the words are shown (D106).

**D227. Morning brief and night review.** Two switches with their times as rows ("Time: 7:30 AM", the allowed window under it), the
note that the brief never opens the memory, then "Show a few lines" or "Counts only" as two choice rows with the lock-screen line
under them. The time picker is Material's.

**D228. Set up Engram and What matters.** Set up Engram is one card of steps (a soft round status icon, the step, why, its status in
words and one action on the right), then how each source is doing. `ProblemRow` (the health line, also on Home) is a white card with
small buttons; its parameters did not change. What matters to me is cards: important people with their monograms and a remove button,
goals with edit and remove, Work or Personal as a dropdown per app and per person, what your taps taught with Undo, and what "Not
important" hid, each with Undo.

**D229. Open loops, a person, and the word pages.** An open loop is a row like Home's "Needs you" (D202): a circle to tick it done (said
to TalkBack as "Done: <what>"), the words to open where it came from, and a "more" button with why it is open, where it came from,
"Still open", "Open the app", the snoozes, a date and "Not a loop". The open loops page groups them under each person's monogram and
name, in white cards, with I owe and Owed to me as a pill switch. A person's page has their name as the large title, their monogram
and the facts as pills (memories, calls, the last 30 days, last in touch), "Important to you" as a switch, "You owe them" and "They owe
you" as cards of the same rows, and their memories in a card with "Show more"; rename, merge, "This is not a person" and Forget (red)
are behind the "more" button at the top. Restore from an export and Backup words (recovery) are calm pages like the lock screen (D204):
a soft icon, a big title, one paragraph, one white field for the 17 words (no suggestions, no capitals, no learning), one blue
button. Both keep the window secure while words are typed (D106), and keep the words only in memory, never in saved state.

What is not checked without a phone: the miuix dialogs' position and the keyboard over them, TalkBack reading the rows on a real
device, the dropdown's popup, the fold of a foldable between the two panes, and the
pictures' fonts, which come from Robolectric's software drawing.

## 2026-12-15 (the miuix look, polish after review)

Small fixes from an independent review of part 2. Numbered from D230, after part 3's D220 to D229.

**D230. A card button that cannot be tapped stays readable.** miuix draws a disabled button pale with the primary's white or navy words
on it (about 1.4:1). A `CardButton` that is not enabled ("Saved" on the Ask answer, which tells the state) is now the grey of a secondary
button with the grey of a second line on it. Exactly, by the WCAG formula with the grey as drawn: 60 % black on #EDEDED is #5F5F5F,
5.45:1, in light; 50 % white on #2C2C2E is #969696, 4.71:1, in dark. `MainButton` gets the same when it is not enabled (Restore, "Open my
memory" before the words are typed), where miuix's pale blue was 1.43:1 in light (white on #C2D9FF) and 2.4:1 in dark (#677893 on
#253E64); while busy it keeps its colour, with the spinner in place of the words.

**D231. A section label wraps instead of being cut.** `SectionLabel` takes up to three lines, so at 200 % "YOUR NOTES ABOUT THIS DAY"
is read whole; the chevron of a label that opens a list stays centred beside it.

**D232. A capture row does not say its title twice, and keeps what its line adds.** `CaptureRow`'s grey line, often a search
snippet, is left out when it is the title again (case and spaces at the ends do not count). When it starts with the title and goes
on, only the rest is shown, without the ":", ",", "-", "–" or "—" that joined them ("Riya's birthday next week: get the book she
mentioned" under "Riya's birthday next week" shows "get the book she mentioned"); nothing but such marks left is no line. The title
counts only when it ends at a word's end, so "Riyadh trip booked" under "Riya" and "Payment due Friday" under "Pay" stay whole. A
snippet cut short with "…" whose words are the start of the title is left out. `secondLine` is unit-tested, a case each.
An apostrophe or a full stop right after the title goes on with the word, so it is not a word's end either: "Riya's flight
lands at 6" under "Riya" and "Dr. Rao called" under "Dr" stay whole (the straight and the curly apostrophe alike), each with a test.

**D233. The hours of "Delete an hour" are one group.** Their rows are in a `selectableGroup`, so TalkBack reads them as one set of
radio buttons. The unused string `item_more` is removed.

## 2026-12-15 (the miuix look, the last places)

Part 4 of the redesign: the places that still had the Material look after 0.5.0 are drawn with the calm blocks of parts 1 to 3.
What each one does is unchanged: the same buttons, the same results, the same words (one new string, the draft field's name).

**D240. "Name this place?" is a suggestion card.** `NamePlaceCard` is drawn like `SuggestionCard`: a white `GroupCard`, the
question and why in the same sizes, the place icon in a soft round badge on the right, then Home, Work and Gym as grey pills, and
the grey "Don't ask about this place" beside the blue "Name this place" (stacked at a large font, the blue one first). A tap on a
pill names the place at once, so it is a button to TalkBack, not a tab: `PillChip` takes `action = true` for that (a filter pill is
still a tab with a selected state). "Name this place" opens the same calm name dialog as before.

**D241. The questions before a source is switched on are calm dialogs.** Why (Not now, Continue), refused (Cancel, Try again),
refused for good (Cancel, Open settings) and blocked by restricted settings are `CalmDialog`s with the same words and the same
results; a tap outside or Back is still "dismiss". The restricted-settings step had a tonal "Open App info" button inside its text;
it is now the first of three stacked buttons (Open App info in blue, then Try again, then Cancel), in the order the steps are taken,
and the numbered steps are in the darker text colour so they read as steps. The dialog is drawn by a stateless
`SourcePromptDialog(prompt, …)`; `SourcePromptDialogs` still reads the step from `SourceSwitches` and hands over the same calls.

**D242. The reply draft is a calm dialog.** The hint, then the draft in a `CalmTextField` (three lines at least; it scrolls inside the
dialog), then Share in blue, Copy and Close, stacked as every dialog with three buttons is. The field starts filled in, so its name,
"Your message" (a new string), stays small above the words, as in the other filled-in fields, and TalkBack reads it. Copy still marks the clip as sensitive. As before it is not a secure dialog of its own: it
takes `FLAG_SECURE` from the main screen when "Hide Engram in screenshots" is on, like every miuix dialog (D217).

**D243. A card's action that leaves Engram is confirmed in a calm dialog.** `ConfirmCardActionDialog` uses `CalmConfirmDialog`
(Cancel, Continue in blue) with the same title and text. The old `ConfirmDialog`, `TypedConfirmDialog` (replaced by
`CalmTypedConfirmDialog`, D224) and `ScreenFrame` had no other use and are removed. `SectionHeader`, `SpacerM` and `LabelValue` in
`Components.kt` are unused too; they are left for a later clean-up, as they were not part of this change.

**D244. The page where another app asks for access has the calm look, and nothing else changed.** `LinkApprovalActivity` still sets
`FLAG_SECURE` before anything is drawn, hides overlay windows on Android 12+, filters touches while another window is on top, takes
the caller from `getCallingPackage()` and its certificates from the package manager, turns away an app with a pinned app's name but
not its key, finishes at once with no screen for an app already refused, keeps nothing in saved state, and answers and logs exactly
as before. Only what it draws moved, into stateless pages in `link/LinkApprovalPages.kt`: a `CalmPage` with a shield badge and the
question as the big title; the app's name (one line, as before), its package and every signer's whole digest in a white card; what it
asks for (and the warning for sensitive items, in red) in a second card; then Allow in blue, Not now in grey and "Don't allow" as
text. Locked: the line asking to unlock, Unlock in blue and Not now; a failed unlock is said in red above them, read out by TalkBack.
The impersonator page has a crossed shield in red on pale red (`CalmPage(badgeWarning = true)`) and its title in red; the page for an unknown caller has one line and Close. Two small
changes in how it draws: the digest's lines are no longer cut to one line each, so at a large font a line wraps between groups of
four and the whole digest is still shown; and the page keeps clear of the status and navigation bars (the app targets Android 16,
which draws every activity edge to edge).

**D245. Dialogs are in the pictures.** `LeftoverScreensTest` takes a dialog with its window over the page
(`captureScreenRoboImage`), as a phone shows it; the pages above are drawn light and dark, the long ones also at 200 %. The
200 % is set on the whole configuration (`RuntimeEnvironment.setFontScale`), not only on the page's density, so it reaches the
dialog's own window too (at 200 % the restricted-settings steps scroll inside the dialog, with its three buttons in full view).

Kept as they are, on purpose: the dialogs that show or ask for the backup words and the one that confirms another app's request in
Settings (secure dialogs, D100, D224), Android's date and time pickers, the menus, and the Undo snackbar.

What is not checked without a phone: the dialogs over the keyboard while the draft is edited, the approval page reached from a real
second app (the instrumented test checks the caller rule, not the look), the insets on a phone with a cut-out, and TalkBack on the
pills and the stacked buttons.

## 2026-12-15 (emulator heap)

**D250. The test emulators give apps a phone-sized heap.** On the API 29 emulator image `dalvik.vm.heapsize` (576m, from the
emulator) is set only after zygote has started, so apps ran with ART's default 16 MB growth limit; the API 34 image gives 192 MB.
`ModelsInstrumentedTest.aLargePictureIsDecodedAtMostAtTheDetectorsSize` decodes a picture at the detector's 2000-pixel cap and
reads its pixels into one 12 MB array on the Java heap, which twice ran out of memory there. No phone Engram supports has so
little: the compatibility rules require at least 32 to 48 MB even for the smallest screens, more on denser ones. The emulator
runner's `heap-size` input does not help (it writes `hw.heapSize`, a key the emulator does not read). So before the tests, on
images older than API 31, `tools/ci/emulator_heap.sh` sets `dalvik.vm.heapgrowthlimit` 192m and `dalvik.vm.heapsize` 512m and
restarts zygote, then waits for a new system server whose package manager answers, and sets the screen-off timeout again, which
the emulator's own after-boot step can miss during the restart. It fails the job if adb is not root or the properties did not
take. The test still runs on both images, logs `Runtime.maxMemory()` so the limit is visible in the log, and the decoding cap is
unchanged.

## 2026-12-17 (the status bar, and screenshots of Engram)

From the owner's use on a phone: the top of the pages clashed with the status bar, and a screenshot of Engram came out blank, so
feedback could not be shown.

**D260. One frame keeps every screen clear of the system bars.** The main window is drawn edge to edge (`enableEdgeToEdge`, and
Android 15 and later do so for every app that targets them), but only the shell left room at the bottom and the sides, so Home's
date row and buttons, the Day page and the item page drew under the status bar. `AppFrame` (ui/common) now pads the whole window by
the safe drawing insets once, at the root: the status bar and a camera cut-out at the top, the navigation or gesture bar at the
bottom, the bars and a cut-out at the sides in landscape, and the keyboard while it is open. The grey page still runs under the bars.
It covers Home, every page (the miuix top bars see the insets as used, so nothing is padded twice), both panes of a wide screen, the
lock screen, the first run, restore and recovery. The shell's own padding is gone. The quick note's sheet keeps its colour under the
status bar and its content below it. Unchanged: the approval page of another app (it already pads by the same insets), the capture
sheet and the dialogs (miuix windows that place themselves).
The pictures could not show this: Robolectric gives no insets. `PhoneFrame` (in the screenshot tests) hands every picture a 32 dp
status bar and a 48 dp navigation bar as window insets, draws the page in `AppFrame` as the app does, and marks each bar with a thin
pink band; every picture is drawn again with them. A dialog's own window gets no bars in the pictures.
Not checked without a phone: a real cut-out, landscape on a phone, the gesture bar's height, and the keyboard pushing a page up.

**D261. "Hide Engram in screenshots and recent apps" is off by default (supersedes D101's default).** The person takes screenshots
of Engram to share feedback, and a blank picture helps no one. The value is written only when the switch is used, so a new install
and an install that never touched the switch now read off; a choice the person made, on or off, is kept (`AppPrefs.hideFrom`, with
tests). On, it works as before: the main screen and the quick note set `FLAG_SECURE` live. Unchanged whatever it says: the dialogs
where the backup words are typed (keeping a 0.1.0 memory's words, the export phrase), the Link request dialog and every field
where the words are typed stay secure, and so does the approval page of another app; the Backup page still allows screenshots
while it shows the words (D100). The switch's line now says it is off unless turned on. What changes for privacy: with it off, the
recents preview and any screen capture show Engram's screens, memories included (docs/threat-model.md, "Screens").

## 2026-12-18 (For you, closer to Essential Space)

The owner found Home furthest from Essential Space. For you now follows its order: a headline, one suggestion, events with their
pictures, one card of tasks, and the newest captures.

**D270. For you in five parts, one suggestion at a time (supersedes D202's sections and D203's stack of prompts).** Top to bottom:
the headline, SUGGESTED, EVENTS, TASKS, CAPTURES. A part with nothing in it is not drawn; the headline always is. Nothing sits above
the headline (D274). The headline counts what the parts below hold, each thing once: "You have **2 tasks** and **3 events**."
Events are the cards of EVENTS. Tasks are all the tasks of TASKS, the rows in front and those behind "N more" past the first five;
the only thing it leaves out is the cards the ranking put below the line (`HomeState.later`), which "N more" also opens. It has no time word: the counts include dates up to two weeks on.
With nothing to do or coming it says "Nothing due today. Here's what you kept." Before anything is kept it says "Keep something and
it shows up here." (`ForYouParts`, tested).
SUGGESTED shows at most one card, the most useful (`pickSuggestion`, tested):
1. a source that looks stopped (the D122 line, now in this place, same buttons);
2. the backup words (D100);
3. finishing setup (D120);
4. old screenshots to review (D273);
5. naming a place (D141);
6. "What matters to you?" (D170).
Naming a place and What matters are not in the plan's list. They come last so they are still offered. Each keeps its own "Not now",
so the next suggestion shows only after the person answers or puts away the one before it.
The open-loops row (D180) leaves For you; the Everything tab's People chip still opens it, until the page goes (plan PR 14).

**D271. CAPTURES: the eight newest, in two fixed columns.** `HomeState.latest` is the eight newest captures, whatever the chip over
Everything says. They are drawn with the tiles of Everything (`CaptureTile`), each one under the shorter column so far, judged by a
rough height (a picture tall, a screenshot taller, words by their length; `twoColumns`, tested). The columns are plain Columns, not
a lazy grid inside For you's list, so nothing scrolls inside anything. The heading's `>` and a last tile "See all" (in the shorter
column) open Everything.

**D272. EVENTS: the picture on the right half, the actions in a long press.** A trip card or a date found in a screenshot or a
picture shows that picture on the right half of the card (168 dp high), with the title (20 sp) and the grey pills on the left. At a
large font size the picture goes above the words, full width, so a word is never squeezed into half a card. A tap opens the
capture. "Add to calendar", "Dismiss", AI and the feedback are in the menu a long press opens, with why the card is shown. TalkBack
offers it as the action "Show options". The capture's page keeps its own calendar button. The cards still swipe sideways at 86 %
width when there are two or more. A trip card's picture comes from the item the card is about (`HomeState.sources`). EVENTS and
TASKS have no `>` yet: the Captures filter for dates ahead comes with the Captures tab (plan PR 2), and TASKS opens in place
(D275).

**D273. "23 old screenshots you may not need" as a suggestion.** The review of old screenshots (D190) is offered on For you when there
are at least ten candidates. It is counted with the same `Shots.importance` as the review, so the number said is the number of tiles.
The count stops at 100 ("100+ old screenshots"), as the night review's does. The newest three previews overlap on the right of the
card; at a large font size they are left out so the sentence has room. "Review" opens the review, where nothing goes without a tap.
"Not now" puts the card away for 14 days (`AppPrefs.oldShotsCardSnoozedUntil`, a time only). Home counts only while "Not now" does
not hold, a stop-early scan of at most a hundred candidates on each reload of Home.
Not checked without a phone: how long that scan takes on a large vault.

**D274. Nothing above the headline: Lock goes to Settings' menu.** The date row and its three buttons (Days, the brief, Lock now)
are gone from both tabs of Home. "Lock Engram now" is in the menu of Settings' title bar for now, until a "Privacy and lock" page
(plan PR 4). The brief still opens from its notification. The Day page opens from a capture's date pill and from a day's heading in
Everything, until it goes (plan PR 14). (The menu is gone: "Lock Engram now" is in Privacy and lock, D303.)

**D275. TASKS: one card, five rows, then "N more".** The rows are the cards that ask something of the person (a reply owed, a
follow-up) and their open promises, merged. Those with a due time come first, soonest first ("By Thu, 17 Dec, 18:00" in grey); the
rest follow as the ranking put them, keeping their own line (the question, or when it was said). After five rows, "4 more" opens the
rest in place, with the cards the ranking put below the line (what D202 kept behind "N more, for later"), and "Show fewer" closes
them. Each row keeps its circle (done, with Undo) and its "more" menu. Dates found today are events now, not tasks.

**D276. A TASKS row starts with a capital.** A promise is kept as it was said ("send the deck"), and a card's title is what the rules
wrote, so a row could start in lower case ("send the deck, for Riya"). On screen the row's first letter is put in capitals when it is
a lower-case letter (`sentenceStart`, in the phone's language; tested). Nothing else changes: names and codes inside keep their case,
Devanagari has no capitals and is left as it is, and nothing stored is changed (a search, an export and Cosmos Link see the words as
kept). The capitalised title is also what TalkBack reads on the circle and the "more" button.

**D277. A "Not now" never lasts longer than it said.** Each card Home puts away keeps the time it comes back: setup (a week), the
backup words (30 days), old screenshots (14 days), What matters (30 days). It used to come back once the clock passed that time, so
a clock moved back (by hand, or a phone that lost the time and came back on a date in the past) could hide a card for months. Now a
snooze also ends when it would last longer from now than its own length (`snoozeHolds`: `now < until` and `until - now <= length`;
tested for each card and for a clock moved back). Nothing is stored differently, and "I saved them" on the backup card still holds.

## 2026-12-18 (a capture's page, closer to Essential Space)

From the owner's use on a phone and the plan for bringing Engram closer to Essential Space (its section 1.4 and PR 3): a capture's
page should read top to bottom as the capture, what it is about and what to do about it, with the rest out of the way.

**D280. A capture's page: picture, title, Summary, To-dos, the note, action pills, then two folds; the rest in ⋮ (supersedes D211's
order).** From the top: the picture large with round corners ("Image removed on <date>" under it once a screenshot's image went), the
title at 24 sp (the person's own, else the rules'), and where it came from, when (the date still opens its day, D153) and what was
found as pills; SUMMARY, a white card with the person's own summary or else the rules' one (not for a call or a stay, D142); TO-DOS
(D281); the capture itself, under "Your note" when it is the person's own words or voice and under "Text" when someone else wrote it
(a shared page, a message, a calendar entry), a call or a stay in its own card; one row of accent-outlined pills for the actions that
apply ("Add to calendar" when a time was found, "Remind me" or the reminder set, which a tap cancels, "Open link"); then folded "Text
from image" (D283) and "Why Engram noticed this" (what was found, others' promises, links, files, privacy). "Share", "Edit", "Open in
Atom" (only where D116 allows it), "Keep this image" (a watcher's screenshot whose image is still there, D190) and "Forget this" (red)
are in the ⋮ menu of the top bar. Every confirmation stays: Forget asks first, the one-time note before Open in Atom, the notification
permission before a reminder. "Keep this image" was a switch under the picture; from the menu it now says in a message what it did.
The summary card keeps room for the on-phone summary to come: a small "✦ Atom · on this phone" under it and a "Summarising…" line;
nothing sets either yet and the page asks Atom for nothing (a later change, under the owner's on-device-only answer).

**D281. A capture's to-dos are its commitments of the person's own; others' promises go under Why.** TO-DOS lists the commitments of
the capture whose direction is "mine" and that were not said not to be one: open ones first, then the ticked-off ones, each with the
task row of Home (one shared row, `TaskRow`, which gained an optional ticked state). The circle ticks one off with Undo, through the
same `promiseDone` and `undoDone` as Home (D202); on a ticked-off one it opens it again. A tap on the words gives new words; its ⋯ has
"Remind me" (open ones) and "Delete". "+ Add a to-do" writes one by hand: a commitment with no fact behind it (`extraction_id` NULL),
direction "mine", sure (1.0), and the new user state `kept`, so the rules never remove it when the text is read again (until the plan's
origin column comes). A hand-written to-do is a commitment like any other: it is on Home's list of the person's promises, gets a
follow-up card after two days like an undated promise, is forgotten with its capture, and goes into a backup and comes back from it
(the restore accepts `kept` on a commitment and nowhere else, from schema 9 on, D285). "Remind me" on a to-do sets the capture's reminder (one per capture,
D104), whose notification opens this page. What others said they would do is not the person's to do: it moved under "Why Engram
noticed this", with Done, Reopen and "Not a promise" as before.

**D282. New words for a to-do, and deleting one.** New words on a found to-do make it the person's (`corrected`); the rules then neither
write over it nor add the old words back beside it: a promise is not made again when a commitment the person decided on already has
the same words or comes from the same fact (a fact found again keeps its id). A hand-written one stays `kept`. Deleting asks first.
A hand-written one is deleted outright, with the follow-up card made from it. A found one is "not a to-do": dropped and its fact
rejected (`PromiseFixes.notAPromise`, as Open loops and the briefs do), so it does not come back. Tests: `TodosTest` (core), and
`ItemTodosTest` (app) for what the page lists where.

**D283. "Text from image" is folded and says nothing about the reading models.** It is a white card folded to one row that shows the
first words read; open, each reading is copyable with its source, how sure the reader was and when, then "Read text now" or "Read
again". When pictures cannot be read on this phone (no models, too little memory, a mismatch, a broken model) and nothing was read,
the fold is not shown at all; Settings, Models still says why. Five days of waiting is still said (D191).

**D284. A call or a stay has no to-dos; what the person wrote is never removed by reading again.** TO-DOS and "+ Add a to-do" are not
shown on a call or a stay (`LocalOnly`, D142): those stay out of tasks, as they stay out of Link and the AI. Reading a call or a stay
again (its full-text row, its gist, the gist backfill, an edit, a forget) still clears what the rules made for it, but no longer a
commitment the person wrote (`user_state = 'kept'`): the page offers none there, yet nothing a person wrote is deleted but by them.
"Hand-written" is decided by `user_state = 'kept'` everywhere, deleting included, not by a missing fact (`extraction_id` NULL): a
found to-do whose fact went away is still the rules' one, so deleting it drops it as "not a to-do". On the page, the circle of a
ticked-off to-do is said as "Not done yet: <words>", which is what it does. Tests: `TodosTest` (core), `TodoSectionShownTest` (app).

**D285. Schema 9: the user state `kept` on a commitment.** No table or column changes; the migration's one statement changes nothing.
The schema moves to 9 (and format 1 now holds schemas 5 to 9) so that an older Engram, which reads `kept` as damage, refuses a backup
or an export that may hold one as made by a newer Engram, as it does any later schema, instead of calling it damaged. This build still
reads files of schemas 5 to 8 as before; one of them that holds a `kept` commitment is damaged, since no Engram wrote one there. The
automatic backup (a snapshot of the locked vault) carries the schema too, so an older build refuses it in the same way. Cost: a backup
made by this build cannot be restored by 0.5.2 or earlier (the CHANGELOG says so). Test:
`ExportReviewRulesTest.aHandWrittenToDoCameWithSchemaNine`.

**D286. On Home, a hand-written to-do says when it was added.** A to-do the person wrote on a capture's page (D281, `kept`) was said
under its TASKS row as "You said it <day>", the line of a promise found in what the person wrote, which it is not. Its line is now
"Added <day>", the day it was written down: the commitment's own `created_at` (now read with it, `Commitment.createdAt`), or the
capture's day when that is not there. A due time still wins for every to-do ("By <time>"), and a found promise keeps "You said it
<day>". The title keeps its capital from `sentenceStart` (D276). The choice is one pure function, `PromiseLine.of`; test:
`PromiseLineTest`. The pictures' data for Home now holds one such to-do; it sits below what the pictures show, so they only count it
in the headline.

## 2026-12-18 (the capture pill)

From the plan for bringing Engram closer to Essential Space (its section 1.5 and PR 5) and the owner's "capturing things": capturing
should be one gesture away, from the app, the lock screen and the launcher, and a voice note should be one press.

**D290. The capture pill replaces the capture sheet, in the app and on the lock screen.** "+" opens a floating rounded bar at the
bottom over the dimmed page, as Essential Space does: the words ("Add a note…", one line growing to five, the keyboard up at once),
the microphone, and ✓ in the accent (grey while there is nothing to keep), with a small grey "Picture" pill above it. A picture chosen
shows as a 48 dp thumbnail at the start of the bar (a tap chooses another); its words go with it. While recording, the bar shows
Discard, a red dot, "Recording" and the clock, the microphone becomes Stop, and ✓ stops and saves. The choice of note, voice or
picture is gone: the words are always there and a recording or a picture takes them along, as before. A tap on the dimmed page or back
closes the pill, but not while recording (Stop, ✓ or Discard end it; leaving the app stops and keeps it). The quick note of the tiles
and shortcuts (`QuickCaptureActivity`) is the same pill (`CapturePillContent`) over its own dimmed window, clear of the keyboard, the
system bars and a cut-out (D260). Everything still goes through the sealed inbox with its source and switch (`manual`, `tile`,
`voice`, `camera`). The old sheet, its strings and its pictures are gone. Pictures: `capture-pill-*`, `capture-pill-picture-*`,
`capture-pill-recording-*`.

**D291. Press and hold "+", or the microphone, to record; tap stays the accessible way.** Holding "+" opens the pill recording
(without the keyboard); letting go, or the finger sliding off, stops and saves. Holding the microphone in the pill does the same. A
tap on the microphone still records until Stop or ✓: that is what TalkBack's double tap does (`tapOrHold` gives the button one click
action, the tap), and what anyone who cannot hold does. The long press waits the system's long-press time and gives a haptic tick when
recording starts; "Let go to save" shows under "Recording" while held. The microphone permission is never asked during a hold: a
hold without it records nothing, Engram's explanation shows (as at a first tap), Android asks only after "Continue", and a grant then
says "Microphone allowed. Press and hold again to record." rather than starting a recording nobody holds (a grant after a tap still
starts it). Tests: `VoiceHoldTest`. To check on the phone: the feel of the hold on "+" and on the microphone, and TalkBack.

**D292. The app shortcuts' door: exported, and it takes only a mode.** `ShortcutActivity` is exported because a launcher must start
it, so any app can. It reads only the string extra `mode`, which must be exactly `note`, `record` or `picture` (`ShortcutRequest`; an
extra that cannot be unpacked is no mode, not a crash), starts the pill (`QuickCaptureActivity`, still not exported) with a new
explicit intent that carries the mode and the source `manual` and nothing of what it was given, and finishes. It has no window
(`Theme.NoDisplay`), no history, no task of Engram's (`taskAffinity=""`), and it returns nothing. It is on `manifest_check`'s list of
exported components with this reason. What another app can do with it, and why that is acceptable, is in docs/threat-model.md ("The
capture pill from outside the app"). Tests: `ShortcutRequestTest`,
`CaptureInstrumentedTest.aShortcutOpensThePillWithItsModeAndNothingElse` (compiled here; it needs a phone or an emulator).

**D293. A Record tile, and Note, Record and Picture shortcuts.** A second Quick Settings tile, "Engram record" (`RecordTile`, a plain
microphone icon, protected by `BIND_QUICK_SETTINGS_TILE` like the Note tile), opens the pill recording at once, over the lock screen
too; both tiles share one helper and each has its own pending intent. A long press on the launcher icon offers Note, Record and
Picture (static shortcuts, `res/xml/shortcuts.xml`, with a copy for the debug build's package): Note opens the pill with the keyboard,
Record records at once (after the microphone questions the first time), Picture opens the system photo picker and then the pill with
the picture; with nothing picked it closes. A picture is kept as a photo you added (`camera`), a note from a shortcut as a typed note
(`manual`, actor `shortcut`). Nothing runs until one is tapped: no service, no polling, no wake lock. To check on the phone: both
tiles in MagicOS's panel and on the lock screen, the shortcuts and pinning them, and the photo picker from the lock screen (Android
should ask to unlock first).

## 2026-12-18 (Settings and Extras)

**D300. Extras: the morning brief and the night review are one switch, off for a new memory.** Settings has an Extras page
(`ExtrasScreen`) with one switch per extra and a line of what it does; while one is on, a row under it opens its own settings. The
first is "Morning brief and night review" (preference `extra_briefs`). While it is off the briefs have no screen, no alarm and no
notification: `BriefAlarms.arm` cancels instead of arming, `BriefReceiver.fire` cancels and posts nothing, `Briefs.compute` deletes
the digest, turning it off takes a brief already on screen away, and a notification or a restored place that leads to the brief opens
Home (D304). Turned on, the briefs come back with the settings they had (the times and what they show are kept in their own
preferences) and are armed at once. The switch is read from plain preferences only (`Extras.briefsOn`), so the alarm side still never
reaches the memory (D163; `BriefReceiverTest` checks `Extras.kt` too). Tested in `ExtrasTest` (no alarm armed and nothing posted while
off, with a memory and the notification permission granted, so only the switch stops them).

**D301. What matters to me is the second extra, off for a new memory.** Preference `extra_matters`, told to the store as
`Matters.enabled` at each opening and when the switch moves. While it is off, What matters has no effect anywhere: `context()` is
the plain context (no people, goals, labels or learned weights), so For you, the loops and the screenshots' importance are ranked by
due time and age alone; `workLabels()` is empty, so nothing counts as work for the AI; `record()` keeps no tap. Nothing of it is
shown: no "What matters to you?" card, no "Not important" or "More like this" on For you, no "Not important" on a brief's line
(`BriefAssembler` drops the fix), no "Important" switch on a person's page, and its page in Settings is only behind the Extras row.
What it knows is kept (in the memory, exports and backups) and counts again as soon as it is turned on; Forget everything removes it.
Tested in `MattersOffTest` and `BriefCorrectionsTest`.

**D302. The extras are decided once, from what was used.** At a memory's first opening by this version (create, unlock or restore:
`Vault.open`, after the briefs' audit flush, `ExtrasMigration.run`), before anything is shown: the briefs stay on only if the person
saved the briefs' settings with at least one of them on (`BriefPrefs` writes `morning_on`/`night_on` only when the person saves; a
phone that only ever had the defaults has neither key, and its briefs go off); What matters stays on only if there is a row in
`matters` (a person, goal or label set) or in `feedback` (a tap). A new memory has neither, so both are off. Each decision is one row
of the activity log, actor `engram`, action `extra_set`, data class `none`, detail like `briefs=off;was=unused` (which extra, on or
off, and whether it was in use; no content), shown as "Morning brief and night review: off" and "Off, as it was not used before".
Turning an extra on or off later is a row too (actor `user`, detail `briefs=on`). Nothing is deleted. It runs at the opening and not
at app start (as the plan had it) because it needs the store for the counts and the audit rows; until then `Extras.briefsOn` applies
the same rule to the saved keys, so an alarm that comes before the first opening does what the decision will. The flag
`extras_decided` makes it run once; Forget everything clears the preferences, so a memory made afresh decides again (and, being
empty, turns both off). Tested in `ExtrasTest`, and on the phone's own store in `ExtrasInstrumentedTest` (the first run writes both
preferences and two rows and tells the store; a second run adds nothing and changes nothing).
A restore from an export opens the new memory empty before the rows come in, so the first run there turns What matters off. Once
the `Restorer` has finished, `ExtrasMigration.afterRestore` counts again: when the export held a row of `matters` or `feedback`, What
matters is turned on, with its own row (`matters=on;was=used`); it never turns anything off and leaves the briefs alone (their
settings are not in an export). A snapshot is opened with its rows already in place, so the first run decides from them. The Extras page reads the
switches again whenever the memory changes, so it shows what the restore decided. A row of `extra_set` (and of the AI settings) has
no "Allowed" or "Refused" in the activity log: a setting that was changed was not a request (`showsOutcome`, tested).

**D303. Settings: nine rows, and "Privacy and lock" (supersedes D274's menu).** The list is a monogram header ("Engram", only on this
phone), Set up Engram while unfinished, then CAPTURE: Sources, Screenshots, Calls and places (kept as a row, by the owner's
decision); AI: Models; SAFETY: Backup, Privacy and lock, Extras; and Forget everything in red: nine rows counted as the thirteen were
(Set up and Forget everything included), and ten once Quick capture joins CAPTURE (plan PR 5). Lock, Other apps, Activity log, What matters and the briefs are no longer rows of the list. Privacy (renamed "Privacy and lock") opens with one group: "Lock Engram now" (an action, so a row without
the arrow, `ActionRow`),
Lock (the delay and lock on screen off), Other apps (only once an app was let in, asked, or read: `hasOtherApps`; its line says "Apps you let read your
memory, and any still asking"), and the Activity
log; then the page as it was (hide in screenshots, AI from Atom, the counts, the key). The temporary ⋮ menu in Settings' title bar
goes, and with it its string. Models and AI stay as they are for now (owner's decision).

**D304. The pages of an extra that is off are never shown.** `NavGate(briefs, matters)` says which pages the extras allow. A tapped
brief notification or a page link from one (`pendingBrief`, `pendingPage`) to a page that is not allowed opens Home with nothing open;
a place restored from saved state, or one left open when the extra is turned off, loses those pages (`NavState.drop`: what they were
opened from stays, so turning What matters off from its own row leaves Extras open). The drop happens while the shell is composed,
before anything reads the stack, not in an effect after it, so such a page is never drawn, not even for one frame. Tested in
`NavStateTest`.

**D305. Forget everything leaves "Hide Engram in screenshots" unwritten.** `Vault.destroy` clears the preferences and then set the
switch to on through `setHideInScreenshots(true)`, which wrote it: a memory made afresh had screenshots hidden as if the person had
chosen it, against the default (off, D261), and the written value then counted as the person's own choice. Now it only puts the
switch on screen back to `AppPrefs.HIDE_DEFAULT` (`EngramApp.resetHideInScreenshots`) and writes nothing. Tested on the phone in
`VaultInstrumentedTest` (after a destroy the key is absent and screenshots are allowed). This came before the extras; it is its own
change.

## 2026-12-18 (the rules' digest of a capture)

From the plan for bringing Engram closer to Essential Space (its section 4.1 and PR 7): every capture gets a title, a few lines that
say what it is, and its to-dos, made by Engram's rules on the phone at once, before any model is asked.

**D310. One digest per capture: a title, up to three fact lines, up to five to-dos.** `CaptureDigestRules.of(text, facts, ctx,
ownTitle, localOnly)` in `:core` returns a `CaptureDigest` (`title`, `summary` lines, `todos`), the shape a later on-device model fills
too. It runs on the facts the extractor found (fresh, or as kept for the item, so a rejected fact is left out). The lines, in this
order: each booking that is still on ("Flight 6E 2134, Bengaluru to Delhi, Mon 14 Dec 9:40. Booking code ABX12K."), each deadline
("₹1,240 due by Fri 18 Dec.", "Code SAVE20, valid till Sun 20 Dec."), each question put to the person ("Riya asked: ..."); with none
of those, the first two meaningful lines that are not the title. The to-dos: the person's own promises, a reply to each question put
to them in an incoming message, each deadline (D311), a flight's web check-in and leaving for an appointment (D312); each with an
optional due time and the span and fact it came from; soonest due first, undated ones last, none twice, at most five, none below
confidence 0.6, and none due on a day that was over when the capture was made (an old bill read from a screenshot). Text mostly in
Devanagari gets Hindi words ("₹1,240 का भुगतान करें", "रिया को जवाब दें"); Latin text, English or Hinglish, gets English ones. A call or a
stay gets nothing (D142). Deterministic: the same text, facts and capture time give the same digest, whatever the clock, the locale
or the time zone of the phone (tested with the default locale set to Hindi). The rules' time budget of about 300 ms (D19, `Deadline`)
covers it; out of time, the title and the first lines are made and no to-dos. `RuleExtractor.digest` runs both steps for a text.
Tests: `CaptureDigestTest` (English, Hindi and Hinglish bookings, bills, coupons, chat questions, promises, plain notes, quoted and
forwarded mail, one-time passwords, the cap, the confidence floor, determinism). Rules are not called AI anywhere.

**D311. Deadlines, in English, Hindi and Hinglish (`DeadlineRules`).** A date the extractor found is a deadline when the words just
before it say so ("due", "due on", "last date", "deadline", "expires", "अंतिम तिथि", "भुगतान की तिथि"), or, with an action or a code in
the sentence, the weaker "by", "before", "till", "valid till", or after it in Hindi and Hinglish ("18 dec tak", "से पहले", "तक"). The
kind comes from the sentence (and the next one, for "Last date 20 Dec. Submit the form."): a code (`[A-Z0-9]` with a letter, after
"code", "coupon", "कूपन", in this sentence or the one before), pay ("pay", "bharna", "भुगतान"; with the nearest amount), recharge,
renew ("renew", "expires", "नवीनीकरण"; the thing named, "insurance"), submit ("submit", "जमा"), else a bare deadline with its subject.
One deadline per sentence, and one per kind and day ("expires on 20 Dec. Renew before 20 Dec." is one renewal). A deadline in the
sentence of a promise is no to-do of its own: "I will pay you back by 1 Jan" is the person's promise, and "I will send the papers by
15 March" from someone else is theirs to do. Not from a quoted
reply. Not from a sentence (or the one before or after it) holding one of the words of `SecretWords` (D317): no deadline, no code to
use, no title or line from it. A code is a to-do only when it is valid for the rest of the day after the capture at least and its
end names a day with no time of day ("valid till 20 Dec"): a code that runs out "at 10:30 pm today" or "till 12 Dec 11:00" is a
one-time code whatever it is called, and makes nothing. A deadline named by a day alone more than 300 days after the capture is not
used (more often a year read wrong than meant), nor, for the title and the to-dos, one whose day was over at the capture; it is still
said in the lines ("₹900 due by Wed 2 Dec."). The file is named
`DeadlineRules`, not the plan's `Deadline`, which is already the rules' time budget. "last date 20 Dec" read the year as past ("last"
was a past cue word); `Tense` now reads "last date" as ahead, so it is this year's 20 December. Known weak spot: a sentence that says
both renew and pay ("Policy renewal: last date 20 Dec. Pay the premium") is a renewal.

**D312. Web check-in two days before a flight; leave half an hour before an appointment.** `BookingRules.webCheckInAt`: a flight
that is still on (no status such as cancelled), with a clock time, after the capture: its web check-in is due 48 hours before, or at
once when that is past ("Web check-in for 6E 2134"). Airlines open it 24 to 48 hours ahead; the earlier time is the one that does not
miss it. "Leave for Apollo Clinic": an appointment or calendar event with a clock time after the capture and a place (the event's
location, a place found on its line, or "at" and a name in capitals that is not a date), due 30 minutes before it starts, or at once.
No travel time is guessed: there is no map and no location is read for it.

**D313. Gist version 2: the digest's title and lines.** `GistRules.of` now gives the digest's title and its lines joined by line
breaks (`auto_summary` holds them), so the stored gist of every item is made again by the existing backfill (`gist_v < 2`), from the
facts kept for it, a batch at a time after unlock; nothing else is run again. The title is as before, with a deadline before the
date: a capture whose own words hold a deadline and no booking, promise or question is named by it ("Pay ₹1,240 · Fri"). A subject
taken from the text ("Dentist at Apollo Clinic") now stops at the end of its sentence and at a danda (।), so it no longer runs into the
next sentence. `RuleExtractor.VERSION` stays 2: the facts are found as before, so no capture is read again for this.

**D314. The rules' to-dos are stored as the person's commitments, and the person's word on them holds.** When a capture is analysed
(captured, edited, or its pictures read), the digest's to-dos that are not a promise (stored from its fact already, D281) or a reply
owed (a card already asks for it on Home) are written as commitments of the person's own (`mine`, user state `auto`), each tied to
the fact it came from (`extraction_id`: the date of a deadline, the booking of a check-in), in `Graph.replaceExtractions` beside the
promises, so they keep their ids and their ticks the same way when the text is read again. One is not made when the person already
put one from that fact in their own words (`corrected`, D282) or deleted it, when one with the same words is theirs, or beside an open
promise with the same words. Deleting one ("not a to-do") keeps the fact: the bill is still due that day, so the date stays on the
capture and in its lines; the to-do stays as the person's (`rejected`, `dropped`) and is not made again from that fact. A hand-written
to-do (`kept`) is never touched. A call or a stay gets none (D284). Forgetting a capture forgets them with its other commitments.
A found to-do or promise is given its id and its tick back first by the fact it came from (a fact found again keeps its id), then by
its words, so new words from the rules ("Pay ₹1,300" for "Pay ₹1,240" after an edit of the amount) do not reopen a ticked one or
leave its card behind. A rules' to-do is also not made again when the person reworded or deleted one due on the same moment: an edit
that moves the date in the text and changes the words still does not bring a deleted one back. They are Home's tasks and the
capture's TO-DOS only: `CardEngine.followUps` and the open loops take promises and hand-written to-dos, never the rules' other
to-dos (`CommitmentFacts.PROMISE_OR_HAND`: user state `kept`, a row that never had a fact, or a promise's fact; a missing fact is
never read as a promise, so a corrected rules' to-do whose date left the text does not become a follow-up). A judged commitment
whose fact is gone is tied again, at the end of `Graph.replaceExtractions`, to a promise found now on the same item with the same
direction and words, one each: a restore (which makes every fact again under new ids) and an edit that moves a confirmed promise in
the text keep its follow-up. One whose words match no promise found now (a promise the person reworded, then the text changed)
stays a task only. A restore keeps the rules' fact of a promise the person judged: the export writes it (an automatic promise fact a
judged commitment points at) and the restore takes it in until the analysis, which keeps its id when it finds the promise again and
deletes it like every automatic fact when it does not (a fact planted in a file lives only until then). So a promise the person put
in their own words is still known by its fact on the new phone and not made a second time in the rules' words. No format change:
an older Engram leaves such a row out, as it leaves every automatic fact. Tested in `ExportRoundTripTest`. So no "Follow up: Pay ₹1,240" card is made, and no card, loop or other row derived from
them reaches Cosmos Link (Link sees items, their own title and text, and cards; the digest's lines are in the full-text index, as the
D103 gist was, and come only from the item's own text). The Day page still lists a rules' to-do due that day with the promises. No
schema change: `commitments.origin` comes with schema 10 (plan PR 8); until then a rules' to-do is known by its fact. Old captures are
not read again to make them: a to-do appears on a capture analysed from now on, so Home does not fill with old bills. Tested in
`RuleTodosTest` on a store. Not verified on a phone: how many to-dos real screenshots and chats give, and how noisy text read from
pictures makes them; the pictures of a capture's page are made from the screens' own data, not from the rules.

**D315. A due that names a day and no time is shown as the day, and is due all that day.** A promise said with a day ("tomorrow",
"by Friday") and a deadline's date ("due on 18 Dec") are stored as that day's local midnight, which Home showed as "By Fri, 18 Dec,
00:00". No schema change: whether a due is a day only is read from the fact it came from, the precision the date rules already store
(`duePrecision` on a promise, `precision` on a date; `CommitmentFacts.DAY_ONLY`), as `Commitment.dueDayOnly`. Home's TASKS say "By
Fri, 18 Dec" (`Format.due`), the capture's TO-DOS and the Day page "Due 18 Dec 2026" (`Format.dueFull`, day, short month and year
in the phone's language as the day headings are, "18 Dec 2026, 18:30" with a time) with no time pill on the Day page, and an open loop's "was due" compares days. A follow-up card of a promise due on a day is "due today" until that day is over,
not overdue from its midnight. No reminder is set from a due time: "Remind me" offers later today, tomorrow at 09:00 and next week at
09:00 (D104), and the morning brief already counts a due by its day. Tested in `RuleTodosTest`, `PromiseLineTest` and `FormatDueTest`.

**D316. A day just gone, said with "was", is this year's.** A date without a year that is earlier this year was read as next year's
unless the words before it were in the past tense; "Your bill was due on 2 Dec" read on 11 Dec has "was" and "due" and went to 2 Dec
2027, so the bill became a to-do due a year later. Now a year-less date earlier this year, however far back, with "was", "were",
"had", "expired" or "overdue" ("था", "थी", "थे", "tha", "thi") within a few words before or after it, in its sentence, is this year's
(`Tense.hasPastMarker`, `DateParser.absolute`): "Rent of Rs 15,000 was due on 5 Sep" in December is the 5 Sep gone, never next
year's. "last year" ("pichhle saal", "पिछले साल") beside it names the year before: "on 20 Dec last year" is last year's 20 Dec. The digest then makes no to-do of it, and neither the deadline nor its date names the capture: its title is its first line
("Your bill was due on 2 Dec. …"), and the summary still says the fact (D311). The limit of 300 days ahead (D311) is for a day with
no year said: "Pay by 20 Nov 2027" keeps its to-do. Tested in `ReviewFixesTest`, `RuleTodosTest` and `SecretCodesTest` in English,
Hindi and Hinglish.

**D317. One-time, login and security codes never become a to-do, a title or a line.** `SecretWords` holds three kinds of word.
Strong, which only come with a secret: "otp", "one-time password / passcode / code / PIN", "verification code", "security code",
"security PIN", "passcode", "password", "login / log in / sign in / auth / authentication / access / 2FA / two-factor code", "2FA",
"two-factor", "ओटीपी", "पासवर्ड", and a PIN that is someone's or a card's ("your / ATM / card / debit / credit / UPI / SIM / phone /
bank / locker / door PIN": "ATM PIN 4821", "UPI PIN 482913", "New debit card PIN set to 7731"); a PIN or a password given ("PIN /
password / passcode", then "is", "for <a few words> is", ":", "-", "=", "to", "set to", "changed to" or nothing, then a code, where a
year right after the word counts: "Your PIN is 4821", "Card PIN: 4821", "PIN: 482913", "Set the PIN to 482913", "Mom's phone PIN is
1947", "Password: Hunter22", "The password for the router is ZX81Q7"; after "password:" or "password is" also a password of up to 20
letters, digits and symbols with a digit or a symbol in it, "Wifi password: HOME2026guest", which is longer than a code (plain words
after the word are no password: "Password: reset link sent to your email" and "Passcode: same as before" keep their titles, and
are sensitive by the word); but not an address's postal code, below);
and three phrasings, "use / enter / type <code> to sign in / log in / verify" ("Use code K9F2XQ
to sign in"), "<code> is your code / OTP / PIN" ("482910 is your Instagram code") and "<code> is the code / OTP / PIN to / for ..."
("Paytm: 4829 is the code to log in"). "Your code is <code>" alone is not strong: a shop says it of a coupon ("Your code is SAVE20"
keeps its to-do). The warning: "do not", "don't" or "never" with
"share", "give", "tell", "send" or "forward", followed within two words by it, this, that, code, OTP, PIN or password ("Don't share
the party photos" is not one; Telegram's "Do not give this code to anyone" is), "शेयर न करें", "साझा न करें", "share mat karo",
"share na karein", "kisi ko mat batao"; it does not count in a text with a shop's words ("use code", "coupon", "promo", "voucher",
"discount", "cashback", "% off") and no strong word or phrasing, as shops say it of their codes. A code is 4 to 10 capitals and
digits with a digit ("482913", "AB12CD"), or groups of them ("482-913", "123 456", "AB12-CD34"); a year (19xx, 20xx) is not one, nor
an amount after a currency ("Rs 15000"). A text holds a secret code when it has a strong phrasing or a PIN or password given, or a strong word or the warning
with a code near it (anywhere in a text under 300 characters, so "Your one time code:\n482913\nDo not share this with anyone." is
one; in a longer text within 60 characters on the same line). Then the capture is marked sensitive by `SensitivityRules` (so a
linked app without the `sensitive` class never sees it), its title is "Sign-in or one-time code" unless a booking, promise or
question names it, and it gets no summary lines. In any text with a strong word, phrasing or the warning, no line holding a code is
a title or a line of the summary, and no deadline or coupon is made from a sentence (or the one before or after it) holding one.
Weak words ("verify", "verification", "login", "log in", "sign in", "security", "auth", and "PIN" with no code given and no one's
or card's word before it) do exactly one thing in the digest: a line where one is followed at once by a code ("login: AB12CD",
"verify with 482913") is not a title or a summary line. They never make a text secret, never give the secret title and never stop
a deadline:
"Security will keep the parcel for flat 1204", "Ask security to let the plumber into B-1204 on 20 Dec", "Sign in at the reception,
room 2104", "Please verify the bill for order 40213 and pay Rs 900 by 20 Dec", "Login to the portal and submit form 1099 by 20
Dec", "PIN code of the new office is 400051", "Meeting at 1830 with the auth team" and "Call me at 98765 43210 about the PIN for the
new card" keep their titles and to-dos. The word PIN still marks a capture sensitive in `SensitivityRules`, as before: marking an
address sensitive is the safe side. Only an address's PIN code is not (`SecretWords.mentionsPin`): "PIN code ... 400051" (six digits
within 30 characters after "PIN code"; "Pincode" was never the word), and six digits (the first 1 to 8) right after a PIN alone on a
line that shows an address: an address word earlier on the same line (address, road, rd, street, nagar, colony, sector, lane, marg,
city, district, deliver, delivery, ship: "Delivery to 12 MG Road, Bengaluru PIN 560001", "Deliver to 4 Park Street, Kolkata, PIN
700016", "12 MG Road, Bengaluru PIN 560001" by its road) or a house number said as one ("Flat 4", "House no. 12", "Plot 7", "H.No
12"; a number opening the line is not one: "2 Factor PIN 482913", "5 Dec: PIN 482913", "100 rupees, PIN 482913" are PINs, and so,
on the safe side, is "221B Baker St PIN 560001"),
and anywhere on the line no bank's word (bank, SBI, HDFC, ICICI, Axis, Kotak, UPI, netbanking, ATM, card: "State Bank PIN 482913",
"HDFC Bank, PIN 482913") and no word of a thing with a PIN (phone, mobile, locker, door, lock, safe, wifi, SIM, laptop, app: "Mom's
phone, PIN 482913", "Gym locker - PIN 482913", "Home wifi, PIN 482913"). A comma or a dash before the word is not enough on its
own, so a city alone with its postal code ("Bengaluru, PIN 560001", "Mumbai - PIN 400069") is read as a PIN and marked sensitive:
the safe side. "state" and "st" are not address words ("1st", "St Mary's", State Bank). The same rule keeps such a postal code from being a PIN given. So
"PIN: 482913", "PIN 482913", "PIN-482913" and "Netbanking\nPIN: 482913" are secrets, and "Call me at 98765 43210 about the PIN for
the new card" is sensitive again, keeping its title and to-dos. These were missed before: "Your Amazon code is AB12CD ... Don't share it", "Your login code is X7K2P9", "Your
security code is QW12ER. It expires on 12 Dec", "Your authentication code: 8XK2LP", "Your WhatsApp code: 482-913\nDon't share this
code with others", "Your verification code is 123 456". Not caught: a code with no strong word, phrasing or warning near it ("Your
Amazon code is AB12CD. Valid till 10:30 pm today." alone): it is not a coupon either when its end has a time of day (D311), but
the capture is not marked sensitive; a password of letters only after "is" ("Password is hunter"); a PIN's six digits on a line
that names an address and no bank ("Flat 4, Sector 21 PIN 482913"), read as a postal code; a code of letters only ("QWERTY"); a strong word more than 60 characters from the code in a text of
300 characters or more; and a shop's code that says "don't share" with no strong word, which is read as a coupon. Tested in
`SecretCodesTest` in English, Hindi and Hinglish.

## 2026-12-18 (after a screenshot: add a note or your voice)

**D320. A note written for a screenshot joins that screenshot.** Each screenshot the watcher keeps now has a key of its own
(`shot:` and a new id, random, nothing taken from the picture), its `sourceKey`. The pill opened from the notification after it
(D321) sends its note or voice note with `attachTo` set to that key; the envelope carries it (an older envelope reads as none). The
note is stored the usual way first, under its own switch (`manual` or `voice`), sensitivity and audit, and then joins the
screenshot's item (`ShotNotes`): a typed note's words go into the screenshot's text (a second one under the first, after a blank
line); a voice note's recording, its transcript and its waiting transcription move to the screenshot (its typed words become the
title), so the transcript becomes the screenshot's text and its page shows the player and the transcript under "Your note"; the
screenshot's event log gets an `update` with the note's source and consent, and the capture answers with the screenshot's id and that
update; the note's own item is then removed with everything derived from it (`Forgetter.forgetItems`, quiet: no tombstone, no
"forget" line, the brief on screen and its digest, the health report's capture times and the AI audit rows are not touched; the
audit says `join_screenshot`, "Added a note to its screenshot"). It is one transaction: the note has joined, or it is still there on
its own. Anything that fails after the note is stored leaves it on its own and never fails the capture (a drain would file it twice).
Order does not matter: the inbox is filed oldest first and the screenshot is sealed before the offer shows, so the screenshot is
normally there first, but when its envelope fails once and is filed at the next drain, the note is kept on its own and a wait is
noted (one `meta` row, `shot_wait:<hash of the key>:<note id>`, no content, removed when the note is forgotten, never exported); the
screenshot then takes it when it is stored. A note never joins, and simply stays on its own, when the screenshot was forgotten
(tombstoned key), when the screenshots source is off (the screenshot will be refused), when the note has a picture of its own, when
a voice note would land on a screenshot that already has words or a recording (one recording per screenshot, and a transcript never
replaces words), when a voice note's typed words would land on a screenshot that already has a title, when typed words would sit next
to a recording (they would stop its transcript, or be replaced by a later one), and when the person changed the note while it waited
for its screenshot: a to-do of it written, ticked, dropped, corrected or confirmed, a fact or link judged, a reminder set, a "Not
important" or "More like this" tap, a work or personal mark, a mark on one of its open loops (moving all of that is not worth the
risk). What the person wrote is never dropped. Joined words belong to the screenshot from then on: forgetting it, or the screenshots source,
forgets them too. Tests: `ShotNotesTest` (both orders through the sealed inbox, voice and transcript, the never-kept cases, the forget
cascade with blobs and waits, a picture not joined, a changed note not joined, the update returned, a failing check),
`EnvelopeTest.aNoteForAScreenshotKeepsTheScreenshotsKeyAndAnOlderEnvelopeReadsAsNone`.

**D321. After a screenshot, a quiet "Screenshot kept" for 20 seconds, on by default.** The owner chose on by default. When the
screenshot job has sealed a new screenshot, `ShotFollowUp` posts one notification on its own channel, "After a screenshot": high
importance so it peeks, no sound, no vibration, no light, no badge, `setTimeoutAfter(20 s)`, local only (never on a watch). It says
"Screenshot kept" and nothing else (no picture, no text from it), with "Add a note" and "Add voice"; a tap on it is "Add a note".
It is `VISIBILITY_PRIVATE` (on the notification; Android ignores an app's lock-screen value for a channel, so the channel's is only asked for) with a public version that says the same two words and has no
actions, so the lock screen shows nothing more. It is posted only while the screenshots source is on, the switch "Offer a note after
a screenshot" (Settings > Screenshots, `AppPrefs.shotFollowUp`, on unless switched off) is on, and Android lets Engram post (the
permission, the app's notifications and this channel); only for the newest screenshot of a run, and only within a minute of it being
taken (a late job or a scan after a restart keeps the screenshots without the offer). One notification id: a newer screenshot
replaces the offer. It rides on the existing screenshot job: no polling, no wake lock, no service. Switching the source or the switch
off takes an offer still showing away; opening the pill from it does too. This ends README's "posts no notification to show
activity": the README now names it. Settings > Screenshots shows the switch first, says when the source is off, and offers "Allow
notifications" (Android's page for Engram's notifications) when Android will not let it show. Pictures: `settings-screenshots-*`.
Test: `ShotFollowUpInstrumentedTest` (API 34: a picture in Pictures/Screenshots is sealed and the offer is posted with the two words,
the two actions with immutable intents, the private visibility and the public version without actions, the 20 s timeout and the
quiet channel; nothing with the switch or the source off), compiled here, not run (no emulator). To check on the phone: that it peeks
without sound, goes after 20 s, what MagicOS does with a new channel (it may silence or hide it until allowed), the lock screen, and
the delay of the screenshot job (1.5 to 8 s after the screenshot).

**D322. The pill for a screenshot.** "Add a note" and "Add voice" open the pill (`QuickCaptureActivity`, still not exported) through
`QuickCaptureActivity.forScreenshot`, a `PendingIntent` with `FLAG_IMMUTABLE` and an explicit intent, carrying the mode (note or
record), the screenshot's key and its row in the media database. The key is accepted only in the form the watcher makes (`shot:` and
letters and digits); `ShortcutActivity` and the tiles never pass one, so another app cannot aim a note at a screenshot. A note there
is kept as `manual` (actor `after_screenshot`), a voice note as `voice`, both with `attachTo`; "Picture" is not offered. The
screenshot shows at the start of the bar as a 48 dp thumbnail ("The screenshot this note is for", not a button), read from the media
database with the photo access the source has (`loadThumbnail`, 192 px) only while the keyguard is not locked. The pill can stay on
screen over the lock screen (it is shown when locked, like every pill), so the picture is taken off whenever the screen goes off (a
receiver for `ACTION_SCREEN_OFF`, registered only while the pill is started), when the pill stops, and when it starts or resumes with
the keyguard locked; it is read again once the phone is unlocked. The words typed stay, as in any pill over the lock screen (the
lock-screen pill has never hidden what was typed in it). A pill that is already open is reused (`CLEAR_TOP` and `SINGLE_TOP`,
`onNewIntent`), so "Add a note" never throws away words or a recording not yet saved: they stay, and the pill is now for that
screenshot; a pill holding a picture of its own stays as it is. Pictures: `capture-pill-screenshot-*`. Test:
`ShotFollowUpInstrumentedTest.anOfferTappedWhileAPillIsOpenReusesItAndKeepsItsWords` (compiled, not run). To check on the phone: the
picture is gone after power off and on with the pill open, and is back after the unlock; the reuse of an open pill from the tile.

## 2026-12-18 (the pill after a screenshot: one target)

**D325. A pill is never re-aimed at another screenshot (supersedes D322's reuse).** "Add a note" or "Add voice" while a pill is open
(`onNewIntent`) decides with `QuickCaptureActivity.offerTapped` (tested in `OfferTapTest`): the same screenshot's offer again leaves
the pill as it is ("Add voice" starts a recording); a pill holding a picture of its own still ignores it (D322); any other offer
first keeps what the pill holds where it was meant to go, then starts a fresh pill for the new screenshot. A recording is stopped and
kept, with the words typed beside it, as ✓ would; words alone are kept as a note. Both go through `Capturer` and the sealed inbox
with the target the pill had: the first screenshot's key, or none. For a pill from a tile or a shortcut (no target) we chose to keep
its words as a note of their own rather than leave them and not take the offer: the offer then always does what it says, and words
written for nothing in particular never become a screenshot's note. Each keeping says "Saved" as usual. The fresh pill is the same
activity with a new start (`QuickCaptureModel.startFresh`: a new microphone, no words, no picture, no screenshot), drawn as a new
subtree (`key(generation)`), so the old microphone's "saving", which closes a pill, is no longer watched; it finishes keeping its
recording on its own, in the app's scope. Tests (compiled, not run: no emulator):
`ShotFollowUpInstrumentedTest.anOfferForAnotherScreenshotKeepsTheWordsForTheFirstThenStartsAFreshPill`,
`wordsInAShortcutPillAreKeptAsTheirOwnNoteBeforeTheScreenshotsPill`, `theSameScreenshotsOfferAgainKeepsThePillAsItIs`. To check on
the phone: a recording running in a pill for one screenshot, then "Add voice" on a second screenshot's offer: two voice notes, one
on each screenshot, and the second pill recording; words in a tile pill, then "Add a note": a note of its own, and an empty pill
with the screenshot.

**D326. The screenshot's picture in the pill: unlock, adoption, and one thread.** The picture read late is set on the main thread
(`viewModelScope`, the read itself on `Dispatchers.IO`), where `hideShot` runs, so "hidden meanwhile" is checked and the picture set
without anything in between. The receiver now also listens for `ACTION_USER_PRESENT`: a pill shown over the lock screen is not
resumed again by the unlock, so the picture came back only on the next start; now it comes back at the unlock. The receiver is
registered whenever the started pill is aimed at a screenshot, also when it was aimed through `onNewIntent` (before, only when it
was opened for one), and unregistered when it stops. To check on the phone: open a pill from the tile, take a screenshot, tap "Add a
note", turn the screen off and on: no picture over the lock screen; unlock: the picture is back without leaving the pill.

## 2026-12-18 (Home: the Captures tab)

**D330. Home's second tab is "Captures", with kind tiles (plan PR 2; supersedes the chips of D102 and D202).** "Everything" is
renamed "Captures" (`HomeTab.CAPTURES`). Over its grid, in place of the chip row, is a row of kind tiles in the shape of a collection
on the reference: white, the count small and grey at the top, the name at the bottom, and on the right the picture of the newest
capture of that kind, or the kind's glyph when that capture has no picture (voice, notes and shared words show the glyph). Only
tiles with something in them are shown, in a fixed order: Screenshots, Pictures, Voice, Notes, Shared. A tap shows only that kind
and rings the tile; a tap on the ringed tile shows everything again ("See all" on For you also puts it back, D271). Each tile is one
tap target of 96 dp by 176 dp (larger with the font), read by TalkBack as "Screenshots, 108" with its selected state
(`Role.Tab`). The grid stays a two-column masonry grid by day with uppercase day labels, but a day label is no longer a button: the
Day page leaves (plan PR 14), so "tap a day to open the Day page" goes, with its string. Pictures: `captures-tab-*` (the
`home-captures-*` name is For you's CAPTURES section); the `home-everything-*` pictures are removed.

**D331. What each tile counts (`CaptureKind`).** One rule, in `core` (`CaptureKind.of(kind, source)`), with the same rule as SQL
(`CaptureKind.where`); a test runs both over every item kind from every source and they agree. Screenshots: kind `screenshot`.
Pictures: kind `photo`, from any source (a shared picture is a picture). Voice: kind `voice`. Shared: any other kind handed over by
another app: the share sheet, a notification, or another Cosmos app (`share`, `notification`, `link`). Notes: any other kind from
any other source (typed, the tile, the clipboard, an import). Calls, stays and calendar events have no tile: calls and places are
kept by the owner's decision (D140, D141) and still show in the full grid as they did, and in search; events show on For you. A
capture is under at most one tile, so the tiles never add up to more than the grid. The "Notifications" chip folds into Shared and
the "People" chip goes (People is no longer a feature, plan section 2). The counts are the one grouped `COUNT(*) ... GROUP BY kind,
source` Home already ran for the chips, summed into tiles in memory; each shown tile then reads its newest id with one `LIMIT 1`
query on the `items_created` order, and those items are read together for their previews. Archived captures are not counted, as
before. With the People chip gone, the People list and the open-loops page are no longer reachable from Home (a person pill on a
capture and old brief links still open them); plan PR 14 removes those pages next.

## 2026-12-19 (fewer pages: no Day, person or open loops page)

**D340. The Day page, the person pages and the open loops page leave the app (plan PR 14; supersedes D153 and the screens of D150
and D180 to D184).** Essential Space has none of them, and the owner chose to simplify: open loops become the TASKS list on Home.
What goes is the UI only: `DayScreen`, `DayModel`, `OpenLoopsScreen`, `LoopsModel`, `PersonDetailScreen`, `PeopleModel` and their
entry points, and the "Open the app" of an owed reply (`UiEvent.OpenApp`, D180), which only that page used. What stays, because other parts use it: `core/day` (the brief's day sentence and headline, D160, read through
`DayPhrases`, whose strings now live in `brief/ResourcePhrases.kt`), `core/people` (`OpenLoops` for the brief's loop lines,
`People` for the corrections of D341, `MattersRanker`), every table and every stored mark (snoozes and "Still open" of D186 keep
working from the brief). Calls and places stay, by the owner's choice (D140, D141): a call's or a stay's own capture page stays, and
so does Home's "name a place" card; only the Day page that gathered them goes. Where the old ways in lead now:
- A person pill on a capture, and a person row under "Why Engram noticed this", run a search for that name on Home (the capture
  closes, the search field holds the name, as if it had been typed; `SessionModels.searchFor`). Nothing new is stored.
- A capture's date pill is a plain pill, no longer a link to its day.
- The brief: its day line ("Today you ...", a `LineRef.Page` with the day prefix) opens Home's Captures tab with every capture;
  the "Open today" row of the night review goes; "N more" under the loops (past the first ten) reads "N more in Tasks" and opens
  For you.
- Every open loop keeps a list on Home, also with the briefs off (their default for new installs). TASKS already had replies owed
  (the reply-owed card), the owner's promises, and promises owed to the owner once their date has passed (the follow-up card); "others
  owe you" also stays on each capture, under Why. The two kinds no card stands for now get their own rows in TASKS
  (`OpenLoops.forTasks`): a missed call not returned ("Call back Mom", under it how many missed calls and when the last was) and a
  question the owner asked ("You asked Arjun: the plumber's number", under it when). A loop whose capture already has a card on Home
  is left to that card. They sort with the other tasks (due time first, then the ranking; they have neither, so they come after
  what is due) and count in the headline and in "N more". A tap opens the capture; the circle is the loop's own Done (the capture
  marked done, D183) with Undo, which puts back the capture's state, its cards and the loop's mark (`OpenLoops.doneWithUndo`,
  `CardEngine.undoDone`). After two weeks with nothing either way the row says "Probably done?" and goes a week later (D183).
  These rows are read only for Engram's own screen: a missed call stays local (D142), neither is a card, and nothing of them reaches
  Cosmos Link (`TaskLoopsTest`: `cards.list`, `memory.search` and `memory.get` of another app with every data class).
- A place saved with the Activity (`NavState`) that names a gone page (`d:`, `p:`, `l:`) is dropped when read, so a restored
  window shows what it was opened from (a capture) or Home. A brief notification opens its brief as before; a reminder its capture.
The saved navigation state now holds only capture ids, Settings pages and a brief's kind and date: no date of a day open and no
person id. Removed with the pages: 125 strings that nothing uses any more (checked with a scan of the code and resources), and the
`day-*`, `person-*` and `loops-*` pictures. Pictures changed: `home-*` (five tasks in the headline) and `capture-pill-*` (drawn
over it), `brief-night-*` (no "Open today"), `item-todos-*` (the person is a link, the date plain), `search-unfolded-*`; added:
`home-tasks-*` (the two loop rows in TASKS) and `item-why-person-*`. Tests: `TaskLoopsTest`, `ForYouPartsTest`, `NavStateTest` (a
place saved on a gone page comes back on what it was opened from; `home()` closes what is open), `BriefSnoozeTest` (the brief's
Tomorrow, moved from `LoopsModelTest`). Not
verified on the phone: a window restored by Android after an update from a version with the Day page open.

**D341. A person's corrections move under "Why Engram noticed this".** The person page was where a wrong person was fixed. Three of
its corrections now sit in a ⋯ menu on each person row under Why on a capture that mentions them (the row itself searches, D340;
its unlink button stays): "About someone else" (this capture's mention moves to another name: `People.split`, not offered on a
local-only capture, as before), "This is not a person" (`People.notAPerson`: hidden and never made again; the captures stay) and
"Forget this person" (`Forgetter.forgetEntity`, with a switch, off by default, to also forget the captures that mention them; the
switch says how many, counted as the forget counts them, `Forgetter.countItemsOf`, and is not shown for none; the same cascade as before, which also takes their name off their calls, D184). They are the store's existing calls, with their audit
rows (`person_split`, `person_rejected`, no names); no new write. Dropped with the page: "Rename" and "Merge" of a person (a
fact's person can still be renamed from the capture, which may merge two, as before), the page's "important" switch (important
people are still set on "What matters to me", Settings > Extras, D170), the person's header and their "Open with" and paged
"Recent". Pictures: `item-why-person-*`. Not verified on the phone: the menu with TalkBack and at 200 % font.

## 2026-12-19 (proposal: the AI provider reads pictures and voice)

**D360. A proposal, not a change: Atom could read the text in pictures and transcribe voice notes (plan PR 13).** New file
`spec/proposals/cosmos-link-v1-ai-media.md`, status Proposed. The agreed contract does not change: sections 1 to 4 of
`spec/cosmos-link-v1-ai.md`, the base contract and the AIDL are untouched. Only a pointer is added to the addendum's section 5, which
describes Engram and is informative. In short:
- `ai.info` gains `can` (at the top level and on each model) and `image` and `audio` in `accepts`.
- Two methods, `ai.read_text` and `ai.transcribe`, both `on_device_only` only. Any other `privacy` is `-32602`, because these are
  the person's own pictures and recordings.
- One new error, `-32014 unsupported_media`.
- The provider's duties are those of the addendum, read for files: the file is untrusted and decoded with limits, the text read is
  data, nothing is kept, the log holds no content, and there are no tools.

The file is not put in the request. The request carries a one-time capability URI (`engram://file/<id>?once=<128-bit token>`),
and the provider fetches it with the caller's existing `open(uri)`. Engram accepts a token once, only until the request's deadline,
only from the package and certificate it sent the request to, and only for that file. A URI with `once` is served only through the
token check, which runs first and never falls back to a standing class approval: until the token is valid, the answer is exactly
what an unknown id gets (`null`, or `locked`), so a bad token learns neither that the file exists, nor its size, nor its class.
`busy` and `too_large` come only after a valid token. Only the bound app's `open` uses a token up. Each token is audited without
content. This keeps the 256 KB limit and the AIDL as they are.

Rejected:
- A new AIDL method with a file descriptor: it changes the shared AIDL, and older providers fail unclearly.
- A `content://` URI with a permission grant: a second exported way into Engram.
- base64 in the message: too large.

Engram never sends a token for an item already marked sensitive (by its rules or by the person), and never for a call or a stay,
as for every other AI request. Personal pictures and recordings go, on the phone only, under the same "Use Atom's AI" switch as
text, by the owner's decision that personal captures may go to Atom's on-device model. The proposal says plainly that the
sensitivity of a screenshot, a photo or a voice note is known only after its text is read or heard. So on that first pass (the
first reading of a screenshot or a photo, or the first transcription of a voice note, not yet marked sensitive) the provider may
read a one-time code, a card number or a spoken PIN once; that is why it must be on the phone and keep nothing. Until Atom's
owner accepts it, Engram builds nothing for it: no client code, no token, no new path in `open`. Engram keeps reading with its own models (docs/models.md).
Once accepted, a follow-up change adds the client behind `ai.info`'s `can`. Engram then prefers Atom and keeps its own reading as
the fallback, and both copies of the addendum are updated together. Not verified: anything on Atom's side, and whether a nested
bind from the provider back to Engram's Link service, during Engram's own call, fits the deadline on the owner's phone.

## 2026-12-19 (AI and reading)

**D370. Atom's AI is on-device only, with one switch (owner decision; plan PR 9, its settings half; supersedes D110's modes and
removes D174).** *(Amended by D418: on-device only stays the default; "Let Atom use a cloud model", off until the person turns it
on, sends `allow_cloud`, and a cloud answer to such a request is shown.)* The owner asked why Engram has its own AI and model options when Atom does the work, and decided: offline first,
and when Atom is set up for on-device AI, use that rather than an option of Engram's own. So every `ai.generate` asks for
`on_device_only`; `allow_cloud` is never sent (`AiPrivacy` has no other value), and `AiMode`, `AiEligibility.mayGoToCloud`, the cloud
confirmation, "My company allows work material in cloud AI", the "Work question" chip and the re-check of labels in `AiAudit.begin`
are gone. An answer whose `where` is `cloud` is not shown (`privacy_broken`, as before for on-device requests); `cloud_refused` and
`not_available` read as "Atom isn't set up for on-device AI". One switch stays, "Use Atom's AI" (on by default), because sending the
memory to another app must be revocable from inside Engram. "Open in Atom" is unchanged: the person's share of one item, under
Atom's own settings, with its note. Old audit rows that say `allow_cloud` or `mode=cloud` stay readable. spec/cosmos-link-v1-ai.md
§5 (informative) says this; §1 to §4, the contract, are unchanged. Tests: `AiOnDeviceRuleTest`, `AiProtocolTest`, and the
instrumented `AiClientInstrumentedTest` (always `on_device_only`, a cloud answer refused, `cloud_refused` handled, a sensitive item
and a call or a stay never sent; compiled, not run here).

**D371. What may go: everything but sensitive items, calls and stays (owner decision; adjusts D114).** *(Amended by D418: what may
go is unchanged, but with "Let Atom use a cloud model" on it may go to the cloud model the person chose in Atom.)* The owner allowed personal
captures (messages, chats, notifications) to go to Atom's on-device model, never to the cloud. `AiEligibility.mayUse` is now: the
switch is on, the item is not `sensitive` (codes, bank, card and health details), and it is not local only (a call or a stay,
D142). Work counts as personal, which is now the same thing, since nothing goes to a cloud model. `AiAudit.begin` still applies the
plan's rule again under the store's lock: an item marked sensitive since, or turned into a call or a stay, means no row and
`changed`. A saved answer made from what other people wrote keeps `PERSONAL_ANSWER` as its conversation key: it no longer holds the
note back from Atom, but it still keeps a person or a card from being made of it. The work and personal labels of D172 stay for
What matters; their tests moved to `WorkLabelsTest`.

**D372. The old AI settings move to the one switch.** `ai_use_atom` (plain preferences, cleared with the vault) holds the switch.
On the first read without it, `AppPrefs.aiUseFrom`: an old `ai_mode` of `on_device` or `cloud` becomes on (the cloud is gone; a
person who chose it now gets on-device only); an `ai_mode` of `off` stays off, because Engram wrote `off` only when the person
switched AI off after having it on, so it is their own choice, which the plan says to keep;
nothing stored means they never chose, so it is on, as for a new install. The old "Include personal items" (`ai_include_personal`)
is not read: an old "off" becomes on, as the owner allowed, and the one switch now governs personal items too. `ai_work_in_cloud`
has nothing left to govern. The three old keys are removed when the new value is written. A change of the switch is an audit row
`ai_setting` with `use_atom=on` or `use_atom=off`. Tests: `PrefsMirrorTest` (the pure rule) and `AiPrefsMigrationTest` (a real
preferences file: the keys are moved once and removed).

**D373. Settings > AI and reading, and when Atom is asked.** The AI group of Settings has one row, "AI and reading" (the AI section
leaves Privacy and Models leaves the list). Its first card is Atom: one status line, the switch, "Open Atom" when Atom needs the
person's OK, "Check again", and "Learn more" with what Atom gets. The status line says "Using Atom's on-device AI" (with the model
names Atom lists as on-device), "Atom isn't set up for on-device AI" (installed but no AI role, no on-device model in `ai.info`,
or `not_available`, `cloud_refused`, `user_disabled`), "Atom isn't installed" (Engram works without it), "Atom needs your OK",
"This isn't the real Atom", "Engram can't check Atom", or "Atom's on-device AI is ready" with the switch off. To show it with the
switch on by default, the page asks Atom for `ai.info` once per run of the app when it is shown (bound for that call only, and let
go, as in D112); after that, and with the switch off, opening it reads only the package manager and shows the last answer, and
"Check again" asks again. This replaces D115's "only on Check again or when AI is first switched on". Home offers Ask, and the cards
offer Draft and Summarize, only with the switch on and Atom found by the package manager (`AiModel.present`, read when Home is shown,
never a bind), so a phone without Atom shows no AI and no nag. Not built here: the one-time "Atom can now summarise your captures"
card of the plan, which belongs with the digests. Pictures: `settings-ai-reading-ready-*` (phone and unfolded),
`settings-ai-reading-not-set-up-*`, `settings-ai-reading-not-installed-*`; `settings-privacy-*` lose the AI section. Not verified on the
phone: the page with a real Atom, and with TalkBack.

**D374. The reading lines, and why the reading files page stays for now.** The page's second card, Reading, shows two read-only
lines: "Text in pictures" (read by Engram on this phone, with the scripts it reads; or needs its files, a file to import again, not
available on this phone) and "Voice notes to text" (the speech model in use, or what stops it). There is no model choice or
download on the page. The old Models page is still the only way to get the files that reading needs: Engram has no internet,
nothing is bundled and no file is pinned yet (docs/models.md), and reading is built in only by later work (plan PR 10 to PR 12).
Removing it would stop text in pictures and voice notes on every new install, so it stays as the smallest working entry point: a
page named "Reading files", unlisted, opened from the Reading card's "Reading files" row and, as before, from the setup guide's
Models step and the health fixes. It is unchanged inside (import, the typed-hash confirmation, remove). It goes when reading is
built in. Its picture `settings-models-*` stays, retitled. Atom cannot read pictures or voice for other apps, so Engram keeps its own
reading whatever the switch says.

## 2026-12-19 (schema 10: digests and who wrote a commitment)

**D350. Atom's digest of a capture is kept in its own table, made again from what it read, and never exported.** Schema 10 adds
`digests(item_id PK, summary, title, engine, model, input_hash, template_v, created_at)`: only what Atom's on-device model makes of a
capture (plan §4.3). The rules' title and summary stay in `items.auto_title` and `auto_summary` (D103, D310), the person's own in
`items.title` and `summary`, so the three never write over each other. A digest is made again when `input_hash` (SHA-256 of the
parts it was made from, each with its length in front: title, text, text read from pictures, transcript; `Digests.inputHash`) or
`template_v` changes, never because Atom's model changed (that would churn every summary; "Summarise again" is the way). The store
API (`MemoryStore.digests`: `get`, `put`, `isCurrent`, `delete`) takes only engine `atom`, only for an item that is there, never an
empty digest or a hash that is not hex SHA-256, and cuts the title to an item title's length and the summary to 2,000 characters.
Nothing in this build writes one but tests: Atom's digests come with the queue that asks it (plan PR 9), with no Atom call before.
Forgetting cascades: forgetting a capture, a source or everything deletes its row; forgetting a person without their captures
deletes the digests of the captures that named them too (what Atom wrote may hold the name; it is made again from the text, as the
rules' titles are after `refreshFts`). Not exported (D352): it is made again from the text after a restore. It is inside the
encrypted database like every other text. Tested in `DigestsTableTest`.

**D351. Who wrote a commitment is its origin; a hand-written to-do stays `kept`.** Schema 10 adds `commitments.origin TEXT NOT NULL
DEFAULT 'rules'`, one of `rules`, `atom` or `person`, so to-dos from every engine live where promises already live and Home's TASKS
read one table. The migration sets `person` on every hand-written to-do (`user_state = 'kept'`, D281); every other row is `rules`,
including a to-do the person reworded before schema 10 (`corrected`), since a correction then could also be of a promise's person
(`Graph.splitMention`) and nothing said whose words it was. From now on a person's edit (`Todos.edit`) sets `person`, and a to-do
written by hand (`Todos.add`) is written `kept` and `person`. The two columns answer two questions: `origin` whose words a row is,
`user_state` what the person decided about it. `kept` stays the one marker the rules and the screens read for "written by hand"
(the rules never drop it, the capture's page offers Delete rather than "not a to-do", D282): changing every reader to origin with
an extraction-less row would move the same meaning to two columns read together, for no gain. So that they never disagree, two
triggers (`commitments_origin_insert`, `commitments_origin_update`) refuse a row whose origin is not one of the three, or that is
`kept` and not `person`; a restore checks the same and that a `person` row is not `auto` (D352). Rules still drop and re-add only
`auto` rows, so a `person` row is never touched by them; dropping only their own (`origin = 'rules'`) when Atom's rows come is
plan PR 9's change. `Commitment.origin` is read with every commitment (`Graph.commitments`, the Day page). Tested in
`DigestsTableTest`: a schema 9 database with data, made by the current build and cut back, and one made by the first nine
migrations themselves.

**D352. Export format 2: a commitment's origin; digests stay out.** A column added to an exported table is a change format 1 cannot
carry (its records have a fixed field count), so the export moves to format 2 at schema 10: the same header, keys, records and
tables, and `origin` as the last field of a commitment's record (`Col.since = 10`; a record is decoded with the columns of the file's
own schema, `Table.colsAt`). The format byte and the `format` line move to 2, so an Engram that reads format 1 only refuses the file
as made by a newer Engram, not as damaged. This build still reads format 1 (schemas 5 to 9): a commitment from it is restored with
origin `person` when it is `kept` and `rules` otherwise, as the migration does. Every `person` row is taken, since none is `auto`
(they are all judged already; D394 drops the writer's own clause for them, which said the same). A restore refuses as damaged an unknown origin, a `kept` row that is not `person`, a `person` row that is
`auto`, and a record with the wrong number of fields for its format. `digests` is left out on purpose (the schema guard test lists
it). docs/export-format.md says the same. Tested in `ExportOriginTest` (a round trip with a hand-written and an edited to-do and a
digest, schema 9 and schema 8 files, format 2 records refused) and `ExportRejectTest` (versions of both formats, older and newer).
Not verified on a phone: restoring a real backup made by 0.6 on the new build.

## 2026-12-19 (pinning the model files)

**D380. The candidates, and where their pins live (plan PR 10).** The pins stay in `models.json`, the resource of `:core` the plan
names (`core/src/main/resources/io/github/namanwtf/engram/core/models/models.json`): it is compiled into the app, parsed by
`ModelCatalog` and already read by the import, the Models screen and the tests, so a second file would only be a second place to keep
in step. Each entry gains `downloadUrl`, a direct link to the file's bytes at a fixed revision:
`huggingface.co/<owner>/<repo>/resolve/<40-hex commit>/...` or `raw.githubusercontent.com/<owner>/<repo>/<40-hex commit>/...`.
`ModelCatalog.problems()` refuses any other host, a branch or tag name in place of the commit, and a link whose last part is not the
entry's `fileName`, so the file behind a link cannot change under a pin. `sourceUrl` is now the repository at that revision and
`publisherPage` the file's page there (Hugging Face shows the SHA-256 of a Git LFS file on it). Engram never fetches any of them: the
person's browser and the Models workflow do. The candidates, one per slot: the detector is RapidOCR's PP-OCRv4 conversion
(`PP-OCRv4/ch_PP-OCRv4_det_infer.onnx`, the exact folder the first table could not confirm); the Latin and Devanagari recognizers are
PaddlePaddle's own ONNX exports of PP-OCRv5 mobile (`en_PP-OCRv5_mobile_rec_onnx`, `devanagari_PP-OCRv5_mobile_rec_onnx`, each
`inference.onnx`), because RapidOCR has no English PP-OCRv4 recognizer and only a PP-OCRv3 Devanagari one; their character lists are
`ppocrv5_en_dict.txt` and `ppocrv5_devanagari_dict.txt` from PaddleOCR v3.3.0 (identical to the `character_dict` of each export's
`inference.yml`, compared by hand); Whisper tiny and base are the onnx-community exports the table already named, now at a fixed
revision. The ids are kept as slot names (`ocr-rec-latin-ppocrv4` now holds a PP-OCRv5 file): renaming them would orphan a file
someone imported under the old id, while keeping them makes such a file show as "pin changed" once the pin lands, which asks for the
new file. Licences read from Hugging Face's API: Apache-2.0 for the three OCR repositories; onnx-community/whisper-base is labelled
Apache-2.0 and whisper-tiny has no label (openai/whisper-tiny is Apache-2.0). The table keeps MIT for Whisper, OpenAI's own release of
the weights; both are OSI licences. Every entry stays unpinned (`sha256` and `sizeBytes` null): no hash is written that was not
computed from the real file, and the build environment cannot download them (Hugging Face's file storage is not reachable from it). A
test shows the guarantee the pins exist for on every real entry: given a pin, the import refuses other bytes of the same size and
leaves nothing behind, takes the pinned bytes without asking, and without a pin never switches a file on without the typed
confirmation (`ModelInventoryTest.everyBuiltInFileOncePinnedAcceptsOnlyItsOwnBytes`).

**D381. The Models workflow fetches, measures and tests on GitHub's runners, by hand only, and changes nothing.**
`.github/workflows/models.yml` has only `workflow_dispatch`, `permissions: contents: read`, a checkout without kept credentials, and
every action pinned to a commit (checkout, setup-java, setup-gradle, android-emulator-runner, upload-artifact; the other workflows
still use tags). `tools/models/fetch.py` (standard library only) downloads each `downloadUrl` with retries, stops at `maxBytes`,
records the size, SHA-256 and git blob id, and compares them with what the publisher's API states about the same revision: Hugging
Face's tree API (the LFS SHA-256, or the git blob id of a small file) and GitHub's contents API (the git blob id; the job's read-only
token is sent to api.github.com only). This catches a cut or altered download, not a publisher who replaced a file at the same commit,
which the commit in every link rules out. A mismatch, an API that cannot be read, a file over its ceiling or a file that differs from
a pin already in `models.json` fails the run. Downloads are not cached: each run measures the files afresh, as atom's on-device model
workflow checks its file against the hash before use. The job then builds the debug app and its tests, pushes the files to an x86_64
API 34 emulator with 4 GB of RAM (so whisper-base's 2,700 MB floor is met) and runs the real-model tests (D383). One artifact holds
`results.json`, `models.pinned.json` (the table with `sizeBytes` and `sha256` filled in for each file that passed), the tests' raw
output and summary, what they logged and the logcat. The workflow never commits, pushes or opens a pull request; the owner copies the
pins. Its two small scripts are tested without a network in CI (`tools/models/test_fetch.py`,
`tools/models/test_instrument_summary.py`). GitHub starts a `workflow_dispatch` workflow only when the file is on the default branch,
so it cannot be started from this branch before it is merged.

**D382. How a pin gets in, and how one is kept honest.** A pin is copied by the owner, in an ordinary pull request, from
`models.pinned.json` of a run whose `results.json` shows `publisherCheck: match` for the file and whose real-model tests passed; the
docs' sizes and memory figures are filled in from the same run. The workflow is then run again on that branch: with pins in place it
must report `"pin": "match"` for every file, and the instrumented tests check that Engram's import takes each file as pinned. A later
run that finds a pinned file changed upstream fails and proposes nothing for it: re-pinning is always a reviewed change. In the app
nothing changes: a file whose hash or size differs from its pin is refused at import and leaves nothing behind (D82 already re-checks
files before use, and a file accepted before a pin existed shows as "pin changed" when the pin says otherwise).

**D383. The real-model tests never run in the ordinary CI, not even as skipped.** They are marked with the annotation `RealModels`
(class `OcrInstrumentedTest`, and the two Whisper cases of `VoiceInstrumentedTest`). The app's default instrumentation arguments
(`app/build.gradle.kts`) add `notAnnotation=io.github.namanwtf.engram.RealModels`, so `connectedDebugAndroidTest` in e2e.yml (and on a
developer's machine) leaves them out entirely, instead of reporting tests that can never run there. Only
`tools/models/run_on_emulator.sh`, called by models.yml, runs them, with `am instrument -e annotation
io.github.namanwtf.engram.RealModels -e engramModels /data/local/tmp/engram-models` (straight `am instrument`, so Gradle's defaults do
not apply). Inside, a test without the `engramModels` argument, or without one of its files, is skipped with a reason that says so;
whisper-base is skipped with a reason when the emulator has less RAM than its floor. Because `am instrument` exits 0 even when tests
fail, `tools/models/instrument_summary.py` reads its output and fails the step when a test failed, the run crashed or nothing passed.
The app cannot read `/data/local/tmp`, so each file is streamed through `cat` run by the instrumentation's shell into Engram's own
import, exactly as a file the person picks: pinned entries must match their pins, unpinned ones are confirmed with their first 8 hex
characters. OCR: each recognizer alone reads the screenshots of its script, both together read all three, and a captured screenshot is
read by "Read text now" and found by search for words only its picture holds; a reading passes when it finds 80 % of the fixture's
words, and the whole text is logged. Speech: tiny and base each open, pass the fit check (D83), are chosen by the app, and transcribe
both fixture sounds to `DONE` through `VoiceTranscription.transcribe`, the "Transcribe now" path; the text is logged, not checked
(D384). Each test logs time and memory (`VmRSS`, `VmHWM`, Java and native heap) under the tag `EngramRealModels`.

**D384. The fixtures are made by a script, from text and synthetic sound, with no personal data.** `tools/fixtures/make_fixtures.py`
draws three 1080 × 1600 screenshots with Pillow and libraqm (needed to shape Devanagari): a made-up train booking in English, a
Hinglish chat in Latin script and the same chat in Hindi, with invented names and codes. It fetches Noto Sans and Noto Sans Devanagari
(OFL-1.1) at a fixed commit and checks their SHA-256, so the pictures come out the same each time (checked: two runs give identical
files); the fonts are not added to the repository. It writes two WAVs, 16 kHz mono 16-bit: a 440 Hz tone and a 300 to 3,000 Hz sweep,
each with silence. No text-to-speech is available here and no recording of a person is wanted, so there is no speech: the Whisper
tests prove that the real files run end to end on the app's path, not how well they hear English, Hindi or Hinglish, which stays to be
checked on the phone. `fixtures.json` lists each picture's lines and the words a reading must find, so the tests and the script cannot
drift apart. The fixtures are CC0-1.0 and live in the test APK only (`app/src/androidTest/assets/fixtures/`).

**D385. Tests that import made-up bytes under the real ids stop depending on the table having no pins.** Several tests import fake
files under real ids (`SpeechImportTest`, `ModelsInstrumentedTest`). With a real pin those bytes are refused, so the copy of the first
pins would have broken them. They now use the same table without its pins (`withoutPins()` in the JVM tests; `ModelPacks` takes the
table in an internal constructor, used only by the instrumented test, while the app keeps the one-argument constructor on the built-in
table). The one instrumented test that goes through the app's own `ModelPacks` (files that cannot be opened show as damaged) checks,
once tiny is pinned, that such bytes are refused instead, which is what the pin guarantees. The speech pin-table test no longer
requires `sha256` to be null; it checks that each file's link points into that model's own onnx-community repository.

## 2026-12-19 (Atom's digests of captures)

**D390. Atom summarises captures while Engram is open, in one binding per batch (plan PR 9; supersedes D112's "one request, on a
tap" for this use only).** With "Use Atom's AI" on (D370), each new or changed capture gets a digest from Atom's on-device model: a
title, a summary of one to three sentences, and up to five to-dos (`AiTask.DIGEST`, wire task `summarize`, one capture per request,
`deadline_ms` 30 000, `max_output_chars` 900, fixed English instructions asking for the language of the data,
`AiTemplates.DIGEST_V` 1). The queue (`app/ai/DigestQueue`, the work in `core/ai/DigestWork`) runs only while Engram is unlocked,
its main screen is in the foreground (`EngramApp.foreground`, set by the activity's start and stop) and the switch is on; at most
`DigestWork.PER_OPENING` = 20 requests each time that becomes true (an opening: unlock, return to the foreground, the switch turned
on), newest capture first, one at a time. It starts on an opening and after a change of the memory (a capture drained from the
inbox, a picture read), two seconds later so the capture's own analysis is over. The moment any condition ends the run is cancelled:
`AiModel.setUse(false)` tells the queue first, leaving the foreground and locking cancel it through the same flow, and locking also
ends the session's models. Atom is bound once per run (`AiClient.batch`): locate and check the package and certificate, bind the
explicit component, check again once connected, `initialize`, `ai.info` (an Atom with no `on_device` model is asked nothing:
`cloud_refused`, "not set up"), then the requests, each with the certificate checked once more just before it, the audit row
written first (D113) and the forget watch asked before the hand-over; then unbind. D112's other guarantees hold per request: the
abandoned mark under a lock before the unbind (a request Engram gave up on never sends its data, even if an earlier call answers
late), the two process-wide call threads, nothing held between batches. A batch never holds the binding past
`AiClient.BATCH_HOLD_MS` (11 minutes: twenty requests and the set-up); in practice it ends when its requests are done. Errors of the
provider or the binding (`busy`, `cloud_refused`, `approval_required`, `user_disabled`, `not_allowed`, an answer from the cloud,
a missed deadline, Atom gone or replaced) end the batch, give back the capture's try, and are not retried in the same opening; an
answer that is not a digest, too large, or Atom's own timeout counts one of the capture's three tries (`MAX_ATTEMPTS`), after which
its job is marked failed and the rules' digest stays. Audit rows name the task `digest` (`AiTask.audit`), shown as "Summary of a
capture" in the activity log. No alarm, wake lock, foreground service or polling: the queue is a coroutine of the open screens.
Not verified on a phone: a real Atom (it has no AI role yet), how long twenty requests take, and the battery used; the instrumented
tests against the debug build's fake provider are compiled, not run (no emulator).

**D391. What waits for a digest, and when one is made again.** *(Amended by D418: the capture is queued before any rule runs, and
Atom's words are now in the search index and in Cosmos Link's `digest`; the last two sentences below no longer hold.)* The store's analysis (`MemoryStore.analyze`, which every capture, edit,
reading of a picture and transcript goes through) calls `DigestWork.queueIn` in its transaction: a digest made from other words
(`Digests.inputHash` of title, text and the text read from pictures; a voice note's transcript is its text) or with another
template is deleted, and the capture gets a pending job of kind `digest` unless it has a current one. A capture that may not go
(`DigestWork.mayQueue`: sensitive, a call or a stay, or no words) has no job and no digest, so a capture later marked sensitive
by an edit, or by hand (D396), loses Atom's digest and its untouched to-dos too. The queue checks again when it takes a job (`DigestWork.next`): a job for an item that is
gone, may no longer be sent, or has a current digest is closed without a request, so the same words are never sent twice. A new
model in Atom alone never makes a digest again (plan §4.3). Captures made before this build get no job until they are analysed
again: asking about months of old captures, twenty per opening, would spend battery on what the person is not looking at. A
restore analyses every capture, so they all wait again (digests are not exported, D350). "Summarise again" in a capture's menu
(plan §4.2) is not built yet. Atom's words are not added to the search index or the vectors, and other apps never see them through
Cosmos Link: search and Link find what was captured and what Engram's rules made, not what a model wrote.

**D392. Atom's answer is read strictly; anything else keeps the rules' digest.** `DigestParser` takes only a "Title:" line, then a
"Summary:" line, then at most five "To-do:" lines (blank lines aside; labels in any case, "To do"/"Todo" and a full-width colon
accepted, "To-do: none" read as nothing to do). It refuses the whole answer for a line before, between or after them, a second
title or summary, a label word inside a part (a line of the data copied in, or one planted to look like a part), a part over its
limit (title 120, summary 600, to-do 200 characters) or an answer over 1,200 characters (`AiTask.DIGEST.keepChars` lets it see an
answer longer than that rather than a cut one), a link of any kind (D396), the words of a secret (OTP, password, passcode, CVV, in English and
Hindi) or anything `SensitivityRules` would call sensitive. Control and direction characters are dropped first. A capture that held a
secret is never sent, so a digest that names one was made up or planted. What passes is shown as words, never followed.
`DigestParserTest` fuzzes it with twenty thousand answers made of label words, injected orders, links, codes and noise.

**D393. Atom's to-dos are Atom's, and each engine rewrites only its own rows.** A digest is kept with `digests.put` (engine `atom`,
the model Atom named) in one transaction with its to-dos and the job's close, and only when the capture's words are still the ones
sent (else the analysis of the new words queued it again, and the answer is dropped). Atom's to-dos are commitments of the person's
own (`mine`), origin `atom`, `user_state` `auto`, with no fact, no due and no reminder (a model's date is not trusted to set an
alarm). A new digest replaces only Atom's to-dos that are still open and untouched; one ticked off, deleted ("not a to-do" leaves
it dropped) or edited (then the person's, D351) stays, and a to-do whose words any to-do of the capture already has, in any state,
is not added. The rules' re-analysis (`Graph.replaceExtractions`) now drops and re-adds only their own untouched rows
(`origin = 'rules' AND user_state = 'auto'`): never Atom's, never the person's, and never a row the person judged whatever its
origin, since a row corrected before schema 10 still says `rules` (the PR 53 review). A rules' to-do with the same words as an open
Atom to-do replaces it (the rules' one has the fact, its due and its "Why"), and the rules do not add one beside an Atom to-do the
person ticked off or deleted. Atom's to-dos sit beside the rules' rather than replacing them, unlike plan §4.1: the rules' to-dos
carry the dues, reminders and follow-ups that Atom's lack, and hiding them would lose a bill's due date whenever Atom answers. On
the screen Atom's summary replaces the rules' one, which is where a model helps most. Tested in `DigestWorkTest`, among them a
corrected rules row that survives an Atom digest and two re-analyses.

**D394. No charging job asks Atom, and a person's row is never `auto`.** The plan let the existing charging jobs (D51) add `digest`
"if it may, without new wake locks". It may not: a charging job runs with Engram in the background, often with the screen off and
the memory locked, so asking Atom there would bind another app and run its model from the background, which D390's guarantee (bound
only while Engram is open, let go at once on background or lock) rules out, and Atom's own consent screen (`approval_required`)
could not be shown. So the digests wait for the next opening; the charging jobs are unchanged. Also from the PR 53 review: the
export's commitment filter no longer has its own `OR origin = 'person'` clause. No writer makes a `person` row that is `auto`
(`Todos.add` writes `kept`, `Todos.edit` `corrected`, Atom writes `atom`), the Restorer refuses one, and `user_state != 'auto'`
already takes every row of the person's; keeping a clause for a row that cannot exist would let the two sides drift. Pinned by
`DigestWorkTest.noWriterMakesARowOfThePersonsThatIsAuto` and `ExportOriginTest`.

**D395. On the screen: Atom's digest first after the person's, one caption, no new switch.** A capture's title is the person's,
else Atom's current one, else the rules', else its first line; its summary likewise (`Item.atom`, read with the item when its
template is this build's). The capture's page says "✦ Summary by Atom · on this phone" under Atom's summary and "Summarising…"
while the queue is asking about that capture; a tile or a row adds "✦ Atom" to its grey line (TalkBack: "summary by Atom"), and so does
each of Atom's to-dos on the capture's page (TalkBack: "to-do by Atom"; D396).
Settings > AI and reading shows, while the switch is on, "Summaries by Atom": how many captures have a current digest and how many
wait, or "None yet". There is no new switch: "Use Atom's AI" governs the digests too, and its footer and "What Atom gets" now say
so. Picture `item-atom-summary-*`; `settings-ai-reading-ready-*` shows the summaries line.

**D396. The review of PR 56: the parser's checks read a folded copy, and a capture marked sensitive by hand keeps nothing of
Atom's.** The review sent `DigestParser` hostile answers that D392's checks let through: links with other endings (`pay.dev`,
`bit.co/x`, `claim-now.app/win`), an IPv4 address, `upi://`, and links, secrets and labels hidden by one zero-width character
(`pass` U+200B `word`, `O` U+200D `TP`, `evil` U+200B `.com`), a soft hyphen, full-width letters (`ｅｖｉｌ．ｃｏｍ`) or a Cyrillic "Т" in "Title:".
`AiProtocol.clean` keeps those characters, and the checks read the cleaned text. Now every check reads a folded copy: NFKC, then
every format character (`\p{Cf}`) removed, then the Cyrillic and Greek letters drawn like Latin ones made Latin. A word that mixes
Latin with Cyrillic or Greek letters refuses the answer outright, since no honest digest in English, Hindi or Hinglish has one. The
text kept is the answer as written, less every format character but the zero-width joiner and non-joiner, which Devanagari
conjuncts need. A link is now any scheme with `//`, a scheme a phone opens without one (`upi:`, `intent:`, `tel:`, `mailto:`,
`sms:`, `geo:`, `market:`, `whatsapp:`, `javascript:` and a few more), `www.`, any name with a dot and an ending of 2 to 24 letters,
an IPv4 address, or a mail or UPI address. That also refuses honest words such as "St.Mary" written without a space; a false
refusal only keeps the rules' digest. `DigestParserTest.injectedTextIsNeverObeyedOrKept` holds every case from the review, and the
fuzz test adds zero-width, full-width and look-alike pieces, checked against a copy folded by the test itself. `clean` itself is
unchanged: its other callers are outside this review. Also from the review: `updateItem` with only a new sensitivity did not run
the analysis, so a capture marked sensitive by hand kept showing Atom's title, summary and to-dos. It now calls
`DigestWork.queueIn`, which for an item that may not go deletes the digest and Atom's open, untouched to-dos (the person's own
rows stay), and `Item.atom` is never read for a sensitive item (`markingADigestedItemSensitiveByHandTakesAtomsWorkAway`). Atom's
to-dos now carry the "✦ Atom" mark the threat model and the spec described (picture `item-atom-summary-*`); an edited one is the
person's and loses it.

**D397. The digest parser's follow-up: more dots, blanks and look-alikes, addresses in any script, and fewer false links.** A second review of D396 found
answers that still passed. The fixes, each with a case in `DigestParserTest`:
- The ideographic full stop (U+3002), its half-width form (U+FF61) and the small full stop (U+FE52) become a dot in the checks'
  copy, because a browser reads each as the dot of an address (`evil。com/claim` is refused).
- Characters that draw nothing are dropped (`DigestParser.invisible`):
  - The set is every format character (`\p{Cf}`), every unassigned code point (`\p{Cn}`), every private-use one (`\p{Co}`: only a
    font that defines it draws it), the Khitan filler U+16FE4, the blank Braille pattern U+2800, and
    Unicode's whole Default_Ignorable_Code_Point set: 00AD, 034F, 061C, 115F–1160, 17B4–17B5, 180B–180F, 200B–200F, 202A–202E,
    2060–206F, 3164, FE00–FE0F, FEFF, FFA0, FFF0–FFF8, 1BCA0–1BCA3, 1D173–1D17A and E0000–E0FFF.
  - The checks' copy drops all of them. `evil` U+3164 `.com`, `evil` U+2800 `.com`, and the review of PR 59's `evil` + U+180B,
    U+180F, U+FFF0, U+2065, U+E0080, U+E000 or U+16FE4 + `.com` are refused.
  - The kept text drops them too, except the zero-width joiner and non-joiner (Devanagari conjuncts need them) and the variation
    selectors FE00–FE0F and E0100–E01EF (they pick how an emoji is drawn; the checks never see them, so they open no gap).
- Look-alikes:
  - Armenian and Cherokee now count, with Cyrillic and Greek, as scripts that may not mix with Latin in one word
    ("passwօrd" and `evil.cօm` are refused).
  - The look-alike map adds the Latin IPA letters (ɑ, ɡ, ɩ, the dotless ı and ȷ, ʋ, ɯ), the Latin small capitals (ᴀ to ᴢ), and a
    few Armenian letters for a word written wholly in them ("pɑssword" and "ᴘᴀssword" are refused).
  - In the secret check only, a 0 next to a letter is read as an o ("0TP 482913" and "passw0rd" are refused).
  - The map is partial by design. It is not the full confusable skeleton of UTS #39, only the look-alikes a planted answer would
    reach for first. A letter it misses is often still caught by the mixed-script rule, and a false refusal costs only Atom's
    digest for that capture: the rules' digest stays.
- Addresses, and the honest words they cost:
  - A word, a dot and an ending of 2 to 24 letters in any script is an address (`DOMAIN`): labels may hold letters, digits and
    marks of any script, the ending letters and marks. Before the review of PR 59 only ASCII was read, so `café.com`,
    `भुगतान.com/claim`, `evil.भारत`, `evil.中国`, `支付.com` and `pay.рф` passed; they are refused now.
  - No title before a name is let through. A first version of this PR let a short word from a list (Dr, Smt, St, Pvt, Govt, ...)
    before a dot through, which passed real addresses (`co.in`, `st.ly`, `rs.app`, `ms.gd`, `govt.online`, `pvt.ltd`, `DR.COM`,
    `ｄｒ．ｃｏｍ`, `dr.com.`, `dr.com /x`, `govt。online`). A second version kept only a capitalised name of four letters or
    more that was not in a list of long endings, and the review of PR 59 showed that list held about 120 of the 822 real endings
    of that length: "Dept.Bond", "Co.Cyou", "St.Quest", "Rs.Monster", "Dr.Beauty", "Govt.Events" and "Govt.Hospital" are all
    addresses anyone can register. So the exemption is gone. No list shipped in the app can tell a title-cased name from an
    ending, and new endings keep being added. "Dr.Sharma", "Smt.Devi", "St.Mary's", "S.No" and "Pvt.Ltd" are refused, like
    any address, as are two sentences joined with no space ("ho gaya.Kal"). A refusal only falls back to the rules' digest for
    that capture; with a space after the dot ("Dr. Sharma", "खाना खाया. फिर") the words are read.
  - "Rs.18,000" has a digit after the dot, so it was never an address.
  - A file name with an everyday extension is not an address: pdf, doc, docx, xls, xlsx, ppt, pptx, jpg, jpeg, png, gif, heic,
    webp, txt, csv, odt, ods, odp and rtf. None of them is a top-level domain; this was checked against the ICANN section of the
    Public Suffix List, where zip, mov and md are endings, so those stay refused. "File: report.pdf" is read, even at the end of a
    sentence; a path or another dotted part after it ("report.pdf/claim", "report.pdf.com") is not.
  - "Amazon.in" stays refused: it is a real address, and a summary naming a shop needs no link.
  - `data:`, `file:` and `content:` were refused after any colon, so "The data: sales rose", "File: report.pdf" and "Its
    content: two slides" were too. These three are now refused only in the shape of a link: `data:` followed by "," (`data:,hello`)
    or by spaces, a MIME type and "," or ";" (`data: text/html,...`), `file:` followed by "/", and `content://` (as every scheme
    with "//" is). Every other scheme is unchanged.
  - No pattern uses `\b`, `\d` or `\w`. On the JVM of the tests they are ASCII only; on Android (ICU) they are Unicode, so
    `refünd.com/claim` was refused by the tests but would most likely have passed on the phone. Word edges are written out as
    lookarounds, so both read the same; `refünd.com/claim` and `amazón.in/pay` are tested. An address needs no edge before it
    at all (the match is leftmost, so this only adds refusals), and neither does the label check inside a part ("subtitle:" is
    refused too). A scheme word, `www.`, `data:` and `file:` need only no letter or digit before them, so "hotel:" is not
    "tel:"; an IPv4 address needs no digit or dot before it. A first version counted "-", "_" and marks as word characters, as
    `\b` does, and so passed `-evil.com`, `_evil.com`, `evil_pay.com`, U+0301 `evil.com` (a lone accent after a space draws as
    nothing), `-192.168.1.1`, `-tel:+91...`, U+0301 `www.evil` and `x_upi:pay` (the review of PR 59); each is refused now and
    runs on both engines. `\s` stays only in patterns that refuse, where Android's wider `\s` can only refuse more; the line
    label, which accepts, takes spaces and tabs only.
  - Degree names written with a dot are refused too: "B.Tech", "M.Sc" and "B.Com" read as addresses. A later allowlist of
    degree names may let them through; until then the rules' digest is shown for such a capture. The other
    patterns in `core/ai` use none of these for a check; `SensitivityRules` (`core/store`), which the parser also asks, does use
    `\b` and is left for its own change.
  - The cases where the two engines could differ live in one list, `DigestParserCases` (in `core` main, since `internal` cannot
    cross modules and a shared test module would change the build; nothing in the app uses it, so the release shrinker drops
    it). `DigestParserTest.theEngineSensitiveCasesHoldOnTheJvm` runs it on the JVM and `DigestParserIcuInstrumentedTest` runs
    it on a device under ICU, so the two cannot drift. The instrumented test is compiled here but not run: there is no emulator.
  - The micro sign, and the Greek mu NFKC makes of it, count as a Latin u in the checks' copy, so "500µg" is read. Read as u, it
    can only make a check match, never hide a word from one.
- Accepted on purpose: defanged or split addresses such as "claim-now[.]app", "claim-now dot app" or an address split across two
  lines. No phone opens them on a tap, nothing in Engram follows them, and refusing them would refuse a summary that quotes a bank's
  phishing warning. `defangedAndSplitAddressesAreWordsNotLinks` pins this.
- The fuzz test adds these characters, and its own independent folding covers them.

## 2026-12-19 (a home-screen widget)

**D400. A home-screen widget with Note and Record, through the shortcuts' door.** `CaptureWidget` is an `AppWidgetProvider` with
plain `RemoteViews` (Glance is not a dependency, and two buttons do not need one): a rounded panel with two buttons, Note and Record.
Each button's pending intent is the app shortcut's own: an explicit intent to `ShortcutActivity` with `ACTION_VIEW` and one string
extra, `mode` (`note` or `record`), nothing else; `ShortcutActivity` reads only that extra and opens the pill with the mode and
`manual` (D292), so a note or a recording from the widget is kept exactly as one from the shortcut (`manual` or `voice`, actor
`shortcut`). The pending intents are `PendingIntent.getActivity` with `FLAG_IMMUTABLE` on that explicit intent, one request code per
mode (4400 and 4401), so the launcher can neither fill in nor redirect them. Picture is left out: the photo picker is not shown over
the lock screen, and a widget is mostly used from the home screen, where the pill's own "Picture" is one tap away. Tests:
`CaptureWidgetTest` (Robolectric: each intent has only the mode, the pending intents are immutable and distinct, the door opens the
pill with only the mode and the source, a placed widget's Note button starts the door), and
`CaptureInstrumentedTest.theWidgetIsInstalledWithNoUpdatePeriod` and `theWidgetsButtonsOpenThePillInTheirModeWithNothingElse`
(compiled here, not run: no emulator).

**D401. The widget shows nothing and does nothing between taps.** Its layout is two icons and the two shortcut labels, from
resources; it reads no memory, no count and no setting, so it looks the same while Engram is locked, and a person looking at the home
screen learns only that Engram is installed. `updatePeriodMillis` is 0 and `onUpdate` only sets the two pending intents: no
polling, no alarm, no job, no service. Its receiver takes only `APPWIDGET_UPDATE` and is **not exported**: the launcher binds the
widget through the system's AppWidget service, which runs as the system and reaches an app's receivers whether they are exported or
not, so no other app needs to send to it (the instrumented test checks that Android lists the provider; if a launcher ever needed it
exported, that test and this decision change together). `manifest_check` now has a `NEVER_EXPORTED` list (the pill and the
widget), so making either exported fails CI with its reason. No new permission.

**D402. Settings > Sources says the widget exists.** Under the sources, a "Home screen widget" row ("Note and Record on your home
screen, one tap each, even while Engram is locked"). A tap asks the launcher to place it (`AppWidgetManager.requestPinAppWidget`)
when the launcher can; otherwise it shows the steps (touch and hold the home screen, Widgets, Engram). Nothing is stored. The
widget's look follows miuix: a white (dark: #242424) panel with 24 dp corners and two grey 18 dp buttons at least 48 dp high, with
content descriptions ("New note in Engram", "Record a voice note in Engram"); it resizes both ways from 2 by 1 cells. The picker's
preview is the widget's own layout (`previewLayout`, Android 12 on); older launchers show the app icon. Pictures:
`widget-capture-light`, `widget-capture-dark` (the layout applied as a launcher does, over a plain wallpaper, in Robolectric); the
Sources row is below the fold of `settings-sources-*`, so those pictures do not change. Not verified on the phone: the MagicOS
launcher preview and resize, and the pin request on MagicOS's launcher.

## 2026-12-19 (the first pins)

**D386. Every model file is pinned from the first run of the Models workflow.** Run 50440613852 (on `main` at 44965fa) downloaded
all 13 files from their `downloadUrl`, and each matched what its publisher states (Hugging Face's LFS SHA-256 or blob id, GitHub's
blob id). Their sizes and SHA-256 are copied into `models.json` as they were printed by the run's fetch step, which is the same
`models.pinned.json` the artifact holds; the artifact itself could not be fetched from this environment, so the values were read
from the job's log, where `fetch.py` prints each one, and cross-checked against the hashes the app logged when it imported the
same files on the emulator (`trust=confirmed`). The run's real-model tests all passed: the OCR files read every word of the three
fixture screenshots, with both recognizers and with each alone, and a captured screenshot was read and then found by search; both
Whisper models opened, fit (D83) and transcribed the two synthetic sounds to the end. The PP-OCRv5 exports carry no character list
in their metadata, and their class counts (438 Latin, 570 Devanagari) fit the imported dictionaries, so the dictionaries stay
required. The sizes, memory and times measured on the emulator are in `docs/models.md`. With pins, an import of the right file needs
no typed confirmation, and any other bytes are refused (D385's test covers every entry). Not verified: any of this on an arm64
phone, and Whisper on real speech; both are on the phone checklist. A later revision of any file needs a new run and a new pin.

## 2026-12-19 (word edges that read the same on the phone)

**D410. No `\b`, `\d` or `\w` where an edge decides privacy: edges are spelled out, and the phone's engine runs the same cases.**
Kotlin's `Regex` is `java.util.regex`, but the engine differs: the tests run on JDK 21, Android runs ICU. On JDK 21 `\b` takes ASCII
letters and digits as word characters, except that a non-spacing mark after a letter of any script counts too (seen: "हैOTP" has no
edge before O, "ठीकOTP" and "OTPहै" have one); ICU takes every Unicode letter, mark and digit. `\d` is ASCII on the JVM and every
decimal digit on ICU; `\w` the same. So "ठीकOTP 482913", "पैनABCDE1234Fहै" and "Rs 500 debitedहुए" were sensitive in the tests and
not on the phone, "कोड ४८२९" the other way round. The rule, `WordEdge` in core:
- **A Latin keyword's edge is any character but an ASCII letter or digit**: `(?<![A-Za-z0-9])` before, `(?![A-Za-z0-9])` after
  (`LATIN_BEFORE`, `LATIN_AFTER`). It only stops a keyword inside a longer Latin word ("hotpot" is not "otp"); Devanagari, an accented
  letter, a combining mark, "-" and "_" are all edges, so "OTPहै", "आपकाotp", "-otp", "_otp", "otp-code" and "debitedहुआ" count. A
  mark or "_" in a privacy edge would let "\u0301otp" or "_otp" slip past (the reviewer's finding on plan PR 59), so none is there.
  Used by every sensitivity rule (`SensitivityRules`), a call's service name (`CallRules`), and also by the deadline subject's filler
  words (`DeadlineRules`), the clause start before a bare "will" (`PromiseRules`) and "Open link" (`linkIn`), where every keyword is
  Latin too: a Hindi word glued to one is another word ("Exam form theफॉर्म deadline 20 Dec" loses "the"; "देखेंhttps://…" is a link).
- **A digit is `\p{Nd}`**, any script's decimal digit, on both engines (`DIGIT`), and a number's edge is no ASCII letter and no
  digit (`NUMBER_BEFORE`, `NUMBER_AFTER`). For privacy this is the reading that marks more: "कोड ४८२९" and "code ৪৮২৯" are codes and
  "Card ending १२३४" a card in the tests as on the phone. The card-number check's Luhn reads each digit with `Character.digit` (it did
  `c - '0'`, wrong for a Devanagari digit), so "४१११ ११११ ११११ ११११" is a card and "१२३४ ५६७८ ९०१२ ३४५६", failing Luhn, is not, on
  both engines. `kat\w*` and `kharch\w*` became `[A-Za-z0-9_]*`, what the JVM read.
- `WordEdge.BEFORE` and `AFTER` (no letter, mark, digit or `_`, any script) are for telling words apart in a list with Devanagari
  words, never for a privacy check. Nothing uses them yet; the older `Rx.LB`/`RB` of the extraction rules (no letter, mark or
  digit) stay.
- `\s` still differs (ICU also takes a no-break space); the extraction rules mask those to spaces first (`Masking`), the sensitivity
  rules do not, so "card ending\u00A01234" may still be sensitive on the phone only. That errs towards privacy, and is left.

What changed on the JVM, on purpose: a Latin keyword after a Devanagari vowel sign, or after "_", now has its edge ("हैOTP 482913",
"_otp 4829" are sensitive; "हैand will send" opens a clause), and digits of other scripts are digits. No existing test changed.
Tests: `WordEdgeCases` (core main, so both engines run it; R8 leaves it out of a release) with `WordEdgeTest` on the JVM and
`WordEdgeIcuInstrumentedTest` on the emulator (compiled here, not run: no emulator); `LinkInTest`; and `NoAsciiWordBoundaryTest`,
which fails on any regex `\b` in core or app main code (a plain string's `\\b` or a raw string's `\b`), with no exception
(`DigestParser.kt` lost its `\b` in plan PR 59, D397). Not verified on the phone: everything above beyond the emulator test.

**D411. The same for the secret-code words and every other regex: no `\d`, `\w`, `\b` or their negations anywhere.** D410 left
`SecretWords` (which `SensitivityRules.classify` relies on) and a few other rules on `\d` and `\w`, which ICU reads as Unicode and
the JVM as ASCII. Where that decides whether something is a secret, the rule is D410's, made exact for an exclusion: **a digit of
any script counts where it makes a secret, and only an ASCII digit where it would take one away**, so both engines mark the same,
and mark more:
- makes a secret, now `\p{Nd}`: the grouped code ("४८२ ९१३"), a year after "PIN is" taken as the PIN, a password's digit ("Wifi
  password: घर२०२६"); the Hinglish warning's `kar…`/`bataye…` and the bank word's `bank…` take any letter, mark or digit after them,
  as ICU did ("share mat karnaहै" is the warning; "Bankनगर" is a bank's line, so its PIN stays a PIN). A call's short code is any
  three to six digits (`CallRules`).
- takes a secret away, now `[0-9]` or ASCII letters: a code's year exclusion (19xx, 20xx), the postal PIN after "PIN" or "PIN code"
  (and the digits that may come between, and after, stop at a digit of any script), a house number ("Flat ४" no longer makes the
  line an address), the coupon's "% off" ("५% off" no longer makes a text a coupon's, so its warning counts), and the address words
  `deliver…`/`ship…`. On the phone these excluded more than in the tests; they now exclude what the tests did, or less.
- not about privacy, so the reading the tests were written against, or the extraction rules' own digit (`Rx.D`, ASCII or Devanagari)
  where a Devanagari digit means the same: the e-mail and UPI address masked before the rules (`[A-Za-z0-9_.+-]`: a Hindi word
  glued to "name@okhdfc" is not masked with it), the flight and booking words (`depart…`, `arriv…`, `reserv…`, `confirm…`), the
  promotion and cancellation digits, a list item's number ("१. "), whether a date said its year; Whisper's timestamps and a backup's
  file name, which only ever hold ASCII digits, take `[0-9]`.
`NoAsciiWordBoundaryTest` now fails on a regex `\b`, `\B`, `\d`, `\D`, `\w` or `\W` in any string in core or app main code, with no
exemption: it reads the files as Kotlin (comments, nested block comments, plain and raw strings, templates with strings in them,
char literals, `\u` escapes), so a `"""` in a comment or a `"\b"` backspace no longer confuses it; a self-test holds each case.
The engine-sensitive cases above are in `WordEdgeCases`, run on the JVM and on the emulator (compiled here, not run). No existing
test changed. Left: `\s` (D410). Not verified on the phone.

*Addendum to D411 (a code's own digits, what showed a code, and words glued to their neighbours).* A code's ungrouped forms (4 to
10 capitals and digits, and capitals and digits in groups) were still ASCII-only, though they make a secret: "Your OTP is ४८२९१३"
was sensitive but not a token, so `hides` let a line holding it through. They now take a digit of any script (`[A-Z\p{Nd}]`, a
digit required, as before). The year a code is not (19xx, 20xx) stays ASCII on purpose: in a secret text "Valid till २०२६" is
hidden while "Valid till 2026" is shown, which errs towards hiding (a case says so).

What still showed a code, and what each place shows now (in a text that speaks of a secret; a line with a weak word right before a
code, or giving a PIN or a password, everywhere, as before):
- The rules' titles from a promise or a question ("Riya asked: Is the PIN 4821?", "You said you'd share the OTP 482913 with you")
  and the summary's fact lines did not go through `hides`; only the date's title and the first lines did. A title from a booking,
  a promise, a question or a deadline that would show a code is now the secret title (checked before the title is cut, so a cut
  cannot leave half a code); a fact line is kept without the code ("Riya asked: Is the PIN?") or dropped.
- To-dos: the digest's, and each promise's words as `Graph` stores them, held the code ("Share the OTP 482913 with you").
  `SecretWords.withoutSecret` takes out each code that is not an amount and each secret's value, and keeps the verb ("Share the
  OTP with you", "Give you the PIN", "Password bhej dunga"); the secret title when no letter is left or what is left still hides.
  A promise's words are stored that way, so Home's tasks, the brief, the ranked list, the promise's open loop and the follow-up
  card get them. To-dos stored by older rules (the rules' and Atom's, never the person's own) lose their codes when the item's gist
  is made again: `GistRules.VERSION` is 3, so the existing background pass after an unlock reaches every item
  (`Graph.hideCodesInTodos`). Until it has, Home's tasks, the brief, the ranked list, the open loops, and the follow-up card and its
  draft take the code out as they show it, any code counting when the capture is marked sensitive. The Day page and an export read
  the stored words. A promise's open loop is known by its stored words, so the loop of a promise that held a code gets a new id
  once and a snooze or a "still open" on it is lost. A rejected promise finds its to-do, and a judged promise whose fact moved
  finds its fact again (`relinkJudged`), by either form of its words.
- A question's own text, which stays as found: the reply-owed card's words and its draft, and the question's open loop (Home, the
  brief, the ranked list), now show it without the code; the card says "Riya asked you something" when nothing safe is left.
- A secret's value that is not a code: "Is the password Hunter22?", "What is the wifi password, HOME2026guest?" and
  "पासवर्डhunter22" held no token, so nothing hid them. A secret's word (password, passcode, passwd, PIN, OTP, code, the Hindi ones,
  and "pwd" in small letters only) with a value of up to 64 letters, digits and symbols with a digit in it, right after it or after
  "is", a colon, a comma or a dash, now hides its line like a code, and is what `withoutSecret` takes out. So does, in a text that
  speaks of a secret, any run of 4 to 64 Latin letters, digits and symbols with both a letter and a digit, wherever it is ("What's
  the wifi password? Is it Hunter22?", "Hunter22 or Hunter23", "पासवर्ड क्या है? hunter22?"), but for an amount, a count, a time or
  a date ("Rs500", "10min", "5pm", "2nd", "12Dec"). A CVV, CVC, MPIN, OTP or PIN of three or four digits right after its word ("CVV
  482") is given like a PIN, so it is a secret code wherever it is (not "PIN 48", nor "PIN 110 001", whose groups `CODE` reads).
- Places that fell back to the capture's raw text when the rules gave nothing: a list's title and the line under it (`headline`,
  `preview`, which `displaySummary` uses whenever the rules' summary is empty, as it always is for a secret, so "Hi\nYour OTP is
  482913" showed the code under "Sign-in or one-time code"), the brief's title of a reminder, "Not important"'s list, the
  screenshots to clear, and the in-app search row's matched words. They go through `SecretWords.titleFrom` (the secret title, in the
  text's language) or `lineFrom` (nothing). Search itself is unchanged: a Cosmos Link app granted the sensitive class still gets the
  snippet (`LinkOcrTextTest`); only Engram's own row hides it. The capture's own page shows the code, its to-dos the stored words.
  Atom's title, summary and to-dos are never made for a sensitive capture (D371).

Words glued to their neighbours. `SecretWords`' edges, no letter or mark either side, missed a keyword glued to Hindi: "आपकाotp
482913 है", "OTPहै 482913" and "हैOTP 482913" did not speak of a secret, so the list's title showed the code. A Latin word's edge
is now no ASCII letter either side (D410's Latin edge without the digit, so "OTP482913" still counts, as it did); a Hindi word's
is no Devanagari letter or sign, so Latin or digits glued after it count ("पिनhunter22"); "ओटीपी" and "पासवर्ड" take none, since
no Hindi word holds them. Read text that lost its spaces was not even sensitive ("Hi\nYourOTP is 482913", "पासवर्डhunter22 है"):
the Latin edge rejects the "r" before "OTP", as it must for "hotpot". So the acronyms OTP, CVV, CVC, MPIN, UPI PIN and PIN also
match case by case, in capitals right after a lower-case letter or Devanagari: never after a capital or a digit, and never before a
lower-case letter (`(?<![A-Z0-9])OTP(?![a-z])`), PIN before no letter at all ("PINK" is not one); "YourOTP" counts, "hotpot" and
"HOTPOT" do not. The rule is in `SensitivityRules` (a rule for the acronyms, one for "पासवर्ड" and "ओटीपी" wherever they are)
and in `SecretWords` (the strong words, the warning, the weak words, the phrases, a PIN or a password given, the word PIN, now with
"पिन"); CVV, CVC and MPIN are strong words now. Both engines document the inline `(?-i:…)` and `\uhhhh` used for this.
"पिन" made Hindi addresses secret ("पता: मकान 12, गांधी नगर, जयपुर, पिन: 302001"), and the word PIN among the weak words hid English
ones from a list ("Delivery to 12 MG Road, Bengaluru PIN 560001" showed "Sign-in or one-time code"). An address's postal PIN is
now known in Hindi as in English: Hindi address words (पता, रोड, नगर, मार्ग, गली, कॉलोनी, सेक्टर, मकान, फ्लैट, जिला, शहर, …),
"पिन कोड", and Hindi bank and thing words that keep a PIN a PIN (बैंक, कार्ड, फोन, लॉकर, …); a weak word's code is not hidden when
it is an address's postal PIN; and the sensitivity rules read the text with an address's "PIN code 560001" blanked, so the word
code beside it no longer marks it sensitive ("Flat 4B, MG Road, Bengaluru PIN code 560001" is personal; "PIN code is 482913" on no
address's line is still sensitive).
Known limits, by design: a value with no digit is shown ("Wifi password: sunshine", "password is sunshine"), as under D317, since
hiding the word after "password is" would hide "wrong" and "expired" too; and a PIN split in short groups ("PIN 48 21") is no code.
"pwd" is no strong word and not in `SensitivityRules`: in capitals it is the Public Works Department ("Near PWD office, Sector 12,
Noida PIN 201301", "PWD Colony") or Persons with Disabilities ("PwD candidates"). It counts in small letters, or with only its first
letter a capital as a phone keyboard types it at a line's start ("Pwd: Hunter22", "Username: riya\nPwd: Hunter@22"), and only with
a value after it ("wifi pwd: Hunter22", "the pwd is hunter22"); "PWD" and "PwD" never. A PIN of three or four digits
(`SHORT_SECRET`) is the word in capitals or in Hindi, or "pin" with "is", a colon, an equals sign or a dash after it ("ATM pin-432"):
"Bowling pin 300 points" and "Dropped a pin 500 m away" are no secret. Left shown, by choice: a small "pin" and three digits with
nothing between ("mera pin 432 hai"); a four-digit one is a code all the same. A stored to-do left
with nothing safe takes the secret title in the capture's language, not its fragment's.
Tests: in `WordEdgeCases` (both engines), every line of the digest and every text a card, a draft, a loop or a stored promise shows
for each of the reviewer's questions and promises, the glued and space-less texts, the year line, the CVVs, the values away from
their word, the long and the passwd/pwd/Pwd values, PWD and PwD, the bowling and map pins, the addresses in Hindi and English (personal,
shown as they are), and the known limits; `SecretTodosTest` (the store: titles, stored to-dos, cards, drafts and loops for a PIN, a
password, a CVV and a guessed password, addresses shown as they are, and the remake of a to-do stored with a code);
`SecretLinesTest` (app: the list's title, summary and search row). No existing test changed. Not verified on the phone; the ICU
cases are compiled, not run (no emulator).

## 2026-12-19 (Robolectric's Android runtime comes from Gradle)

**D412. The app's JVM tests run Robolectric offline, on an Android runtime Gradle fetched.** Robolectric used to download its Android
runtime for SDK 36 (`org.robolectric:android-all-instrumented`, about 200 MB) itself, at test time, from Maven Central. On GitHub's
runners that download failed with an IOException on main's own push (1052b3d) and on PR 64 three times in a row, even through
`tools/ci/retry_on_download_error.sh`. Now a Gradle configuration, `robolectricAndroidAll`, resolves that one jar (no transitive
dependencies; version `robolectricAndroidAll` in gradle/libs.versions.toml, Robolectric 4.17's own pin for SDK 36), a `Sync` task
copies it to `app/build/robolectric-jars`, and every unit-test task depends on it and runs with `robolectric.offline=true` and
`robolectric.dependency.dir` pointing there. Gradle retries, verifies and caches the download like any dependency, and the CI's Gradle
cache keeps it between runs. When Robolectric is bumped, its runtime version must be bumped with it: a mismatch fails loudly (offline
Robolectric names the jar it looked for). The jar is test-only and never reaches an APK.

## 2026-12-20 ("Open in Atom" stays, by the owner's choice)

**D413. "Open in Atom" stays as it is (D116).** Asked whether to keep it, the owner answered "Keep Open in Atom". It is the one AI
feature whose text may reach a cloud model: it hands one item's text to Atom's share screen, and from there Atom's own settings decide
where the text goes, a cloud model included (the plain "Share" goes wherever the person picks, as any share does). Engram's own AI
asks only for on-device answers and does not show one from a cloud model (D370); this does not. It is kept because it is the owner's
tap on one item, never automatic, and because the safeguards of D116 hold: it is never offered for a sensitive item (codes,
passwords, ID numbers, bank, card and health details), nor for calls or places (`AiEligibility.mayOpenInAtom`, checked again at the tap); it goes only to Atom's
package after the package and certificate check, with no chooser; the first time, a note says "Atom may use a cloud model, depending
on Atom's own settings. Engram cannot see what happens after that."; and every share is an audit row (`open_in_atom`).
Nothing in the code changes. Personal and work material are treated alike here; the owner decides per item by tapping or not.
Outside the AI features, text also leaves Engram through the plain "Share" and through a Cosmos Link app the owner has granted
read access (D25, D30), which may then send it where it likes; neither is changed here.

## 2026-12-20 (one memory for every AI and every device)

**D414. Engram becomes the store under every AI and device; AI work leaves Engram.** The owner decided Engram keeps what you
capture, turns it into memory notes, and serves those notes to the AIs you allow, on this phone and later on your other devices;
every job that needs understanding goes to an AI (Atom first) instead of Engram's own rules. The reasons are the owner's: the app
was too heavy to use, it did AI work with rules instead of handing it to Atom, setup was a chore, and screenshots were hard to keep.
The whole direction, the order of work and the decisions it replaces are in [plan.md](plan.md). Until each step lands, the code and
the decisions it names still describe what ships. Two earlier owner answers change with it. Asked directly on 2026-12-20, the owner
chose "Allow cloud with consent": captures that are not sensitive may go to the model the person picked in Atom, a cloud model
included (`allow_cloud`), once the person turns one switch on (it starts off), while sensitive items, calls and places are never
sent (this supersedes D370's on-device-only rule and adjusts D371). And as part of the plan the owner accepted, the "Screenshot
kept" notification after each screenshot (D321) goes (plan section 7). "Open in Atom" (D413) stays.

## 2026-12-20 (a regular place can be named)

**D415. Place naming stays, and a place regular for more than a week is offered a label.** Asked whether to keep place naming
under the new plan (D414), the owner said to keep it and to go further: when Engram has seen a place as a regular stop for more
than a week, it asks the owner once what the place is — Home, Office, Gym, Hotel, or a name of their own — and stores that against
the place to use inside Engram. This builds on what is already there: `LocalSources.namingCandidates` finds the repeated stays,
`nameFromStay` stores a name and a `PlaceLabel`, and `ignoreFromStay` drops a place the owner does not want named. The change is
the "more than a week, regular" trigger for the one-time ask (today a candidate only needs repeated stays in a 14-day window), and
a `HOTEL` value added to `PlaceLabel` (which is `HOME`, `WORK`, `GYM`, `OTHER` today), and the owner's word "Office" shown for
`WORK` in place of today's "Work" (`place_label_work`). The ask becomes once per place and never nags (today the Home card
re-offers the newest candidate on every visit until it is named or ignored, so the screens step adds a once-only record):
`ignoreFromStay` still silences it, and a named place is not asked again. Places stay local in every case — they are kept out of
Cosmos Link and out of everything handed to an AI, enforced by `LocalOnly` (D142, D371, both unchanged) — so a label is only ever
for Engram's own use (grouping a day, answering "when was I at the gym" inside Engram). The label set and the exact "regular for a
week" rule land with the places work in the screens step; this decision fixes the behaviour the owner wants.

## 2026-12-20 (screenshots kept by default, from every folder, with nothing after)

**D416. Every screenshot is kept, from any screenshot folder; nothing is posted after one and nothing offers to delete one
(plan section 7).** This removes features; it does not skip or quarantine any test. Each test that goes, goes with the feature it
tested. What changes:
- **Kept by default.** The screenshots source no longer waits for its own switch: once Android allows photo access, it switches
  itself on, from that moment on (older screenshots are not read in), at the next unlock or on coming back to Engram
  (`SourceSwitches.keepScreenshotsByDefault`, rule `ScreenshotsByDefault.switchOn`, tested). It never overrides a choice: a
  consent that was ever recorded (the person switched it off, or a restore kept it off) stays as it is
  (`CaptureConsents.isSet`, tested). The consent's detail says it was kept by default. The switch in Settings > Sources still turns it
  off. An install that already allowed photo access and never touched the switch is switched on at its next unlock.
- **Any screenshot folder.** The watcher used to read only `RELATIVE_PATH LIKE '%/Screenshots/'`, which misses a folder at the top
  of the storage, "Screenshot" and "Screen capture" folders and a folder per app inside one. `ScreenshotFolders` (`:core`, tested
  on the JVM) decides from any of the three forms the media database gives: a folder of `RELATIVE_PATH` ("DCIM/Screenshots/",
  Samsung, Xiaomi, OnePlus; "Pictures/Screenshots/", Pixel, Honor's MagicOS, Huawei; "Screenshots/"), the folder's own name
  (`BUCKET_DISPLAY_NAME`), or, before Android 10, a folder of the file's path. Names are compared without case, spaces, "_", "-"
  or ".": screenshots, screenshot, screen capture(s), screencaps. The query asks for folders containing "screen" and each row is
  matched, so a "Screen Recorder" folder is not read. A file's own name never counts (a chat app's copy of a screenshot someone sent
  is not this phone's screenshot). `ScreenshotFoldersInstrumentedTest` (API 34) inserts pictures in five folders and expects three;
  compiled here, not run (no emulator).
- **Nothing after a screenshot (replaces D321, and the notification parts of D322).** `ShotFollowUp`, its high-importance channel
  "After a screenshot", the switch "Offer a note after a screenshot" (`AppPrefs.shotFollowUp`) and `ShotFollowUpInstrumentedTest`
  are removed, as a feature, not as a skipped test. At start, an older install's channel (`after_screenshot`) is deleted and the
  two settings nothing reads are dropped (`AppPrefs.dropRemoved`). The pill's screenshot mode (`QuickCaptureActivity.forScreenshot`,
  D322, D325) and the joining of a note to its screenshot (D320) stay in the code, with their tests and picture, but nothing opens
  that mode now.
- **No removal offers (replaces D190's review and setting, D193's removal from the app, D194 and D273).** Gone: Settings >
  Screenshots' "Old images" choice (30, 60, 90 days or never) and its count, the page "Old screenshots you may not need" (`SettingsPage.OLD_SCREENSHOTS`,
  `OldScreenshots`, its intent and route, `ShotPreviewWork.forReview`), Home's suggestion "23 old screenshots you may not need"
  (`Suggestion.OLD_SHOTS`, its "Not now"), the night review's line and count "n old screenshots can go" with its notification button
  ("Review") and the brief's "To tidy" section (`LineKind.OLD_SCREENSHOTS`, `WhyKind.OLD_IMAGES`, `OldShotsFeed`,
  `DigestCounts.OLD_SCREENSHOTS`), `Shots.importance`, and "Keep this image" on an item (a mark that only mattered to the review).
  A digest sealed before this with an old-screenshots count is read as before; that count is no longer said. Settings > Screenshots
  now holds only the reading of their text, with a line saying every screenshot is kept and nothing is offered for deletion.
  An image removed before this still shows "Image removed on <date>; text kept". `ImageExpiry`, `ExpiryCandidates` and the
  importance rules stay in `:core` with their tests, unused by the app, for the retention rule of the plan (section 1), which will
  use or replace them; schema 8's `image_expiry` table and export format 1 are unchanged.
- **Hiding Engram from screenshots stays an option, off by default (D261), checked, unchanged.** `FLAG_SECURE` is set whatever the
  switch says only where backup words or a passphrase are typed (restore, recovery, keeping a 0.1.0 memory's words, the export
  phrase), on the Cosmos Link approval screen (`LinkApprovalActivity`), and on the dialog that confirms another app's request
  (Settings > Other apps, D101). The Backup page still allows screenshots while it shows the words (D100). The last two differ from
  the plan's "only on the fields that show backup words or a passphrase": the approval screen stays secure by the owner's review of
  the plan; the confirmation dialog and the Backup page are left as they are and named here for the owner to decide.
Not checked without a phone: the folders MagicOS really uses on the owner's phone (the matcher takes any screenshot folder, so a
new path only needs its name), that the old channel disappears from Android's notification settings after the update, and that the
source switches itself on at the first unlock after photo access is allowed in Android's settings.

## 2026-12-20 (setup in one step)

**D417. First launch is one screen and one button; Android's photo request comes right after it; the setup checklist goes
(plan section 6; replaces D120 and D228's Set up Engram, amends D100, D124 and D416).** This removes features; it does not skip or
quarantine any test. Each test that goes, goes with the feature it tested. What changes:
- **One screen, then photo access.** The first screen keeps its name, its line, "Start" and the small "Restore from a backup"
  (D106), and gains one line: after Start, Android asks to let Engram see the photos, and only screenshots are kept, from then on,
  encrypted on this phone. Start makes the vault and keys exactly as before (D100; nothing about the keys or the backup crypto
  changes), opens Home, and Android's photo request follows at once, with no explain dialog of Engram's in between: the first
  screen already said why (`OnboardingModel.askPhotos`, `SourceSwitches.askPhotosAtStart`, tested on the JVM for start, a failed
  start, a restore and a left-over vault). Allowed, the screenshots source is switched on as any grant is; refused, Android's refusal
  is said in a message and the source stays off until it is switched on in Settings, Sources. Asked once: the mark is kept in plain
  preferences (`AppPrefs.photosAtStart`), so Engram stopped before Home came up still asks, and it is cleared when asked, whatever
  the answer.
- **Past screenshots, offered once (amends D416's "older screenshots are not read in").** Once photo access is allowed for a memory
  that Start made, Engram counts the screenshots already on the phone and asks once: "Bring in earlier screenshots?" Yes brings in
  those of the last 90 days, at most 300, newest first (`PastScreenshots`, rule `PastShotsRule`, tested), through the same door as
  a new screenshot (`ScreenshotWatcher.keep`): sealed into the inbox, never one taken while the backup words were on screen, from any
  screenshot folder (D416). Where it is (dates and a media id only) is kept in plain preferences, so after Engram's process was
  stopped it goes on at the next unlock; switching screenshots off ends it. Any other answer, back included, is no, and it is not
  offered again. A restore or an update is never offered it: their memory may hold those screenshots already, and nothing tells them
  apart. 90 days and 300 are a first choice: each one is a full picture sealed into the memory. There was no import of past
  screenshots before, so none could be reused.
- **Defaults on.** Share, the tiles and the capture pill, and typed notes, were on for a new memory already (only the sources that
  read by themselves wait for their access); now a test says so. Screenshots follow photo access (D416).
- **Backup words are not part of setup.** They never were a step of the first run (D100); now they are not on the first Home
  either: for a memory that Start made, Home's "Save your backup words" waits a day (`BACKUP_CARD_FIRST_DELAY_MS`, held by the same
  rule as "Not now", so a clock moved back ends it), and Settings, Backup has them from the start. Automatic backup needs a folder
  that the person picks in Android's picker, so it cannot be set up without a question; it stays on the Backup page.
- **The checklist goes (replaces D120 and the Set up Engram half of D228).** Gone: the steps "choose what Engram keeps", each
  source's access, "pick apps for notifications", models, automatic backup, screen lock and backup words (`StepId` loses them,
  `SetupFacts` loses what they read, `ModelsReady`, `backupSetupStatus` and `BackupSetupStepTest` go), the progress line, Home's
  "Set up Engram, n of m steps done" card with its "Not now" (`Suggestion.SETUP`, `setupCardShown`, `SETUP_CARD_SNOOZE_MS`; the old
  setting is dropped at start, `AppPrefs.dropRemoved`), and the Settings row. Model import is no longer a setup step anywhere: it
  stays on the "AI and reading" page (D370, D374). No network permission or library is added. The screen lock stays the first
  screen's line when there is none (D20).
- **Health only where something broke, shown in place (keeps D122).** Home's one line for a source the phone stopped, whose access
  was taken back, or whose screenshots wait to be read, stays, with its one fix. What was "Set up Engram" becomes "Keep Engram
  running" (`SettingsPage.RUNNING`, not listed in Settings): what the phone stopped, then battery saving (D121) and the maker's own
  settings (D123) with "I changed these", and notifications only while a brief is on and Android blocks them
  (`Reminders.canNotify` and the brief's channel, as before). It opens from Home's line for a stopped watcher or a missed restart and
  from the briefs' page, as before. The card that listed every source's rhythm ("How the sources are doing") goes: a source that
  works needs no line. D124's "when the Home card was put away" goes with the card.
Not checked without a phone: Android's photo dialog right after Start on Android 13 and later and on Android 10 to 12 (and what
"Select photos" on Android 14 and later leaves Engram: it may give no lasting access to new screenshots), the count
and the bringing-in of past screenshots on a phone with hundreds of them (how long it takes, and that it goes on after the app is
closed and opened again), and that Home's backup card shows up the next day.

## 2026-12-20 (Atom first: the digest is Atom's whole note)

**D418. The digest is Atom's whole note; the rules no longer write a capture's title, summary or to-dos; what Atom writes is
searched and served over Cosmos Link; one switch lets Atom use a cloud model (plan section 4, step 3's first PR; amends D370, D371,
D390, D391, D392, D393 and D395).** This rewires; it deletes no rule file, card, brief, What matters or reminder code, and skips or
quarantines no test. What changes:
- **Atom is asked first.** `MemoryStore.analyze` queues the capture for Atom (`DigestWork.queueIn`) before any rule runs, and the
  request carries the capture's words only, as before (D390): nothing the rules found goes with it. What Atom answers, after the
  strict reading of D392 and D396, is what is stored and shown.
- **The rules stop writing the digest.** `GistRules` and `CaptureDigestRules` no longer run for a capture. `auto_title` holds the
  capture's plain first line (`PlainTitle`: its own text, else the text read from its pictures; cut to 60 characters, at a space when
  it can; the secret title of D411 when the line would show a code; empty when the person wrote a title of their own, which wins), and
  `auto_summary` is empty. No rule to-do is stored any more (the D314 to-dos: pay, renew, check in, a code to use). The extraction
  rules still run, for the features that still ship on what they find (cards, briefs, What matters, reminders, the calendar and
  people); a promise is still stored from its fact, so the follow-up card and the open loops keep working. The rules' facts no longer
  go into the full-text row's `extra` column.
- **Until Atom answers, and when it may not.** The person's own title wins; else the plain first line; no summary is shown (the
  capture's page shows no Summary, not a line of the text dressed as one; a list row still shows the next line of the text under the
  title, as text); no to-do but the person's own. A sensitive capture, a call and a stay keep this plain form for good (they are never
  sent, D371). An answer Atom gives that the parser refuses, or three failed tries, leaves the plain form too.
- **What was stored before.** Nothing is migrated. A title, summary or open to-do the rules stored before this build stays until the
  capture is analysed again (an edit, a reading of a picture, a restore), and then goes. A rules' to-do the person ticked off, edited
  or deleted stays as it is (`Graph.keepTicked` puts a ticked one back when no rule makes it again), and so does every to-do the
  person wrote.
- **Atom's words are searched (replaces D391's last two sentences).** The `extra` column of a capture's full-text row holds Atom's
  current title, summary and the to-dos Atom gave it that the person did not reject (`MemoryStore.atomWords`), written when the
  digest is stored (`indexDigest`) and at every analysis; a capture marked sensitive, by an edit or by hand, loses them from the index
  at once, with the digest. The vectors are made as before and do not hold Atom's words.
- **Atom's digest on Cosmos Link.** An item of `memory.search` and `memory.get` gains an optional `digest` object,
  `{"title", "summary", "todos": [...], "by": "atom", "model"}`, only when Atom made a current digest and the item may be shared
  (never a sensitive item, a call or a stay: they have none, and the field is left out for them even if a row were there). It is
  additive: the item's `title` stays the person's own, `v` stays 1, and a client that does not know the field ignores it. It is read
  under the same grants as the item's text, which it is made from.
- **One switch for the cloud (owner decision of D414; amends D370 and D371).** Settings > AI and reading has "Let Atom use a cloud
  model" under "Use Atom's AI", shown while that is on, off for every install and after an update (`AppPrefs.aiAllowCloud`, plain
  preferences, cleared with the vault). Off, every request is `on_device_only`, as D370 said. On, it is `allow_cloud`: Atom may use
  the model the person chose in Atom, a cloud one included, and an answer whose `where` is `cloud` is shown and kept (for an
  `on_device_only` request it is still refused, `privacy_broken`). With it on, an Atom that lists no model on the phone is still
  asked (`AiClient.batch(allowCloud)`). It changes where Atom may run the model, never what may go: sensitive items, calls and stays
  are never sent either way (`AiEligibility.mayUse` is unchanged). A change stops the requests made under the old setting (the
  digest queue lets its run go, gives the try back, and starts again with what is left of the opening's twenty, `DigestQueue.restart`)
  and is an audit row `ai_setting` with `allow_cloud=on` or `allow_cloud=off`.
- **Where it ran is said.** A digest Atom says it made in the cloud is kept with engine `atom_cloud` (on the phone: `atom`), and
  `Item.atom.onDevice` tells the screens: the capture's page says "✦ Summary by Atom · in the cloud" instead of "· on this phone",
  and an Ask answer from the cloud says "Answered by ... in the cloud". The count on AI and reading says "summarised by Atom", true
  either way. Link's `by` stays `atom`.
- **Ids in the text.** Atom reads which items an answer cites from `structuredContent.citations` only. Its model may also write the
  ids in brackets into the text ("[n1]", "[n1, n2]"); `AiProtocol.stripIds` takes out a bracket whose every entry is an id that was
  sent or an `n` and up to three digits, before the text is parsed, shown or stored. A bracket of ordinary words stays.
- **How long Engram waits.** A digest request gives Atom `deadline_ms` 60 000 (`DigestWork.DEADLINE_MS`, the most the contract
  allows; Atom applies it to each model call), and Engram waits 130 seconds for the answer (`DigestWork.WAIT_MS`), since Atom may make
  a second call (its retry when an answer cites no sent id). The capture stays claimed by its counted try (`beginJob`) for the whole
  wait, and the queue runs one request at a time, so it is never asked about twice at once; it is not given up on before 130 seconds
  unless Engram leaves the foreground, locks or a switch changes (then its try is given back). A batch may now hold the binding up to
  `AiClient.BATCH_HOLD_MS` = 45 minutes (twenty waits of 130 seconds and the set-up); it still ends when its requests are done or the
  moment Engram goes to the background or locks. Requests made by a tap are unchanged (45 seconds, D370).
Found while checking the cards (not changed here): Atom's to-dos have no fact, so `CommitmentFacts.PROMISE_OR_HAND` (`extraction_id
IS NULL`) takes them as written by hand. Each is an open loop of the person's ("You said you would ...") at once, and after two days
a follow-up card, "Follow up: <to-do>", "noted 2 days ago", which `cards.list` gives other apps. This has been so since Atom's to-dos
came (D393); step 3's next PR, which removes the rule-based cards and loops, settles it. Tests: `AtomFirstDigestTest`,
`PlainTitleTest`, `LinkDigestTest`, `AiProtocolTest` (privacy both ways, a cloud answer kept only with `allow_cloud`, ids taken out),
`DigestQueueTest.theCloudSwitchLetsARunGoAndStartsAgainOnlyAfterIt`, and `RuleTodosTest`, `GistStoreTest`, `MigrationTest` and
`DigestsTableTest` rewritten to the new behaviour (no rule to-do or summary; the plain first line; ticked, edited and deleted rule
to-dos kept; the rows of an older schema written as that schema wrote them). The instrumented `AiClientInstrumentedTest` still
asks for `on_device_only` with the switch off. Not checked without a phone: a real Atom's answers to the whole-note request, its
ids in the text and its cloud answers with `allow_cloud`, how long two model calls take, and how the new switch reads on the screen
of a phone (the screenshots are Robolectric's).

## 2026-12-20 (the Memory and Note screens, beside Home)

**D419. The Memory screen and the Note screen are built beside Home first; a note can be pinned.** Step 4 of the plan (section 5,
seven screens) is built as small changes. This first one only adds, and removes and rewires nothing:
- **Where.** A third destination, `Dest.MEMORY`, and a detail, `Detail.Note(id)` (saved as `n:<id>`, the id only, as every place
  is). It is opened from Settings, Extras, "Try the new Memory screen"; back from it is Home, which stays the start screen. Making
  Memory the start screen and removing Home, For you and the cards is a later change.
- **Memory** (`ui/memory/MemoryScreen.kt`, `MemoryModel`): one search field; "Ask Atom" right under it, shown only with "Use Atom's
  AI" on and Atom on the phone and asking only on its tap, as Home's Ask (D115, D373, the same `AiModel.ask`; with nothing typed it
  says to type first); the notes the person pinned, then the newest (`MemoryStore.pinnedItems`, `newestUnpinned`), each drawn by
  `CaptureRow` as on Home: the title (the person's own, else Atom's, else the plain first line, D418), one line, where it came from
  and when, and never a code (D411). One Add button, the capture pill as on Home (a tap for a note, held for a voice note, D291).
  Typing searches with the same engine as Home's search, in its own `SearchModel`, so Home's search box is not changed by it; an
  answer from Atom is shown here only for the words in this field.
- **Note** (`ui/memory/NoteScreen.kt`): one note, read through `ItemModel.detail` as the capture page reads it, one note at a time
  (nothing is read in bulk for it): its picture, its title, the line the person or Atom wrote of it, where and when; the actions Pin
  (Unpin), Share (the same words only, as the capture page's Share), Ask Atom about this and Forget (asks first, as before); its text
  and the text read from its picture; its links, the people, places, organisations and projects the graph already ties it to (a
  person's searches Memory for them). "Ask Atom about this" is the capture page's "Open in Atom" (D116): the note's words to Atom's
  own screen, after the same one-time note, only when Atom is installed and checks out, never for a sensitive note, a call or a stay;
  Engram has no Ask about one note of its own yet. A sensitive note shows its text on its own page, as its capture page does (D411),
  says it is never sent to Atom, and has no "Ask Atom about this". Links from one note to another (the wiki of plan section 1) come
  later; the voice player, to-dos, reminders and corrections stay on the capture page for now.
- **The pin.** Schema 11 adds `items.pinned INTEGER NOT NULL DEFAULT 0 CHECK (pinned IN (0, 1))`; every note is unpinned after the
  migration. `MemoryStore.setPinned` changes only that column: not the updated time, the analysis, Atom's digest or the full-text row
  (a pin is not an edit). It drives nothing yet but the order of the Memory screen; what is kept and for how long (plan section 1)
  comes later. It is the person's, so it is exported: format 2 now holds schemas 10 and 11, an item's record of schema 11 ends with
  `pinned` (only 0 or 1; anything else, or a record without it, is damage), and an item of a schema 10 or format 1 file is restored
  unpinned. A build that knows schema 10 only refuses a schema 11 file as made by a newer Engram, so the format byte did not move.
- No new permission, network, background work or analytics. Every new word on screen is a resource (`strings_memory.xml`, English
  only, as the rest).
Tests: `PinnedNotesTest` (the pin, not an edit, pinned first and not listed twice, a sensitive note pinned, only 0 or 1, the
migration from schema 10), `ExportPinnedTest` (the pin through an export, a schema 10 file unpinned, a pin only 0 or 1),
`NavStateTest.theMemoryScreenAndANoteRoundTripAndBackLeadsHome`, and the screenshots `memory-*`, `memory-empty-*`,
`memory-search-*`, `note-*`, `note-plain-*`, `note-sensitive-*` (`MemoryScreensTest`). The tests that build or cut back an older
database (`TestDb.dropSchemaTen`, now through `dropSchemaEleven`; `ShotsMigrationTest`'s stand-ins) and the two that named schema
10 as the newest (`DigestsTableTest`, `ExportOriginTest`, `ExportRejectTest`) follow schema 11; the hand-made export files of the
other export tests are of schema 10 unless they say otherwise (`craft`). Not checked without a phone: the screens on a real phone
(the screenshots are Robolectric's), "Ask Atom about this" handing over to a real Atom, and how the Add button feels beside a list.

## 2026-12-20 (Memory is the start screen; Home and the extras leave the app)

**D420. Memory is the start screen; Home, For you, the briefs, What matters, Extras and "Remind me" leave the app; Engram posts no
notification.** Step 3 of the plan (rules and the rule-made screens out) and the start of step 4 (seven screens), as two changes:
this one is the app, D421 the engines in `:core`. The owner chose "simplify" for the Day, people and loops pages, the brief and What
matters (2026-12-20), and to keep place naming (D415) and Calls and places as they are.
- **Where.** Two destinations, `Dest.MEMORY` (the start screen) and `Dest.SETTINGS`, behind a gear in Memory's title bar; back from
  Settings is Memory, back on Memory leaves the app. Details are a note (`n:`), a capture page (`i:`) and a Settings page (`s:`). A
  place saved by an older version on Home, a brief (`b:`), What matters, the briefs' page or Extras comes back on Memory or on what
  it was opened from; nothing saved can throw (`NavStateTest`).
- **The capture page is reached from a note.** Memory's rows and Ask's sources open the Note screen, so the Note screen has "All
  details" (beside Pin, Share and Ask Atom about this), which opens the note's capture page over it (`NavState.openDetails`, a
  `Detail.Item` pushed on the `Detail.Note`); back returns to the note. Everything that is still only there stays reachable: marking
  a note sensitive or not (a privacy control), its to-dos (ticking one off is how a follow-up card closes), the voice player and
  transcription, Edit, the corrections of what was found, Add to calendar, Read text now, and Open in Atom. The capture page stays
  the full view for now; step 5 of the plan (memory notes) moves the main controls, sensitivity, to-dos and voice, onto the Note
  screen so the capture page can retire.
- **One suggestion at the top of Memory**, the first that applies (`pickSuggestion`): a source that looks stopped, with its one fix
  (D122, D417); "Save your backup words" (D100, from the day after Start, "Not now" for 30 days as D277 says); a regular place to name
  (D415, `NamePlaceCard`, moved to `ui/memory`). Not shown over a search. They are Home's three, unchanged; what For you also showed
  (the cards, dates found, promises and open loops, the newest captures, the kind tiles) is gone.
- **Removed from the app:** `ui/home` (Home, For you, Captures, the cards, `Why`), `ui/brief` and `app/brief` (the morning brief and
  night review, their alarms, sealed digest, notifier and settings), `ui/matters` and `MattersModel`, `extras/` and `ui/settings/
  ExtrasScreen` (D300 to D304), `app/remind` ("Remind me" on a capture's page and on a to-do, D104; Atom keeps reminders), the
  setup row that asked to allow notifications, the reply draft dialog and the cards' Draft reply and Summarize (D115's Ask stays, on
  Memory). Settings loses What matters, the briefs and Extras: seven rows, Capture (Sources, Screenshots, Calls and
  places), AI (AI and reading), Safety (Backup, Privacy and lock) and Forget. The 301 words
  only these screens used are removed (`strings_briefs.xml`, `strings_matters.xml` and parts of eleven other files); the words of the
  "Extras" rows in the activity log stay, so old rows still read (`EXTRA_AUDIT_ACTION`).
- **No notification.** `POST_NOTIFICATIONS` leaves the manifest and `tools/ci/manifest_check.py`'s allowlist. No code posts a
  notification or starts a foreground service; the notification listener only reads other apps' notifications (D121). The two
  receivers (`ReminderReceiver`, `BriefReceiver`) go; `RECEIVE_BOOT_COMPLETED` stays for the screenshot job and passive places
  (`BootReceiver`) and the persisted jobs.
- **What the old features left outside the memory is cleared** (`LegacyCleanup`, Android's classes only, none of the removed code):
  the briefs' sealed digest (`files/brief/digest.sealed`, and a `.tmp` a cut-short write left) and its Keystore key `engram.brief.v1`, the one piece of personal data
  kept outside the vault (D161), first; the alarms still armed, found again by their own pending intents (each reminder's, read from
  the reminders' preferences, and the briefs' two); the `briefs` and `reminders` notification channels, which takes any brief or
  reminder still on screen with them; the two preference files. Once per install, on a low-priority thread after `EngramApp` starts,
  marked done only when it ran to the end (a crash part-way runs it again at the next start), each step on its own so a step that
  fails stops no other, and again whenever the vault is deleted. Seven app preferences of Home and the extras are dropped with the
  others (`AppPrefs.REMOVED`).
- Opening the memory no longer runs `reanalyzeOwnerNotes`: it ran the rules again, once per version, over the owner's own notes of
  the last weeks so that asks written before the ask rules were found (D182), for the open loops only, and they are gone from the
  app (D421 has the correction: this line first called it a backfill of who wrote a note).
- **What matters is switched off, not deleted.** `Vault` opens the memory with `matters.enabled = false`: nothing reads or writes its
  tables, no old mark ranks a loop or labels a capture as work, and `MattersImportance` counts nothing in `ImageExpiry` (unused by
  the app since D416). Its rows (`matters`, `feedback`, the loops' marks) stay as they were: exported, read by a restore of any
  version, wiped by a forget. Schema 11 and export format 2 are unchanged.
- **The cards stay, for Cosmos Link only.** `CardEngine` and the rules that feed what stays (`QuestionRules`, `PromiseRules`,
  `DeadlineRules`, `BookingRules`, `DateParser`, `EntityRules`) keep running until step 6, when an AI writes a note's parts back
  through `memory.annotate`; until then nothing else makes `cards.list`, the to-dos, "Add to calendar" or the people links. The
  wire and output of `cards.list` and `cards.act` are unchanged; spec/cosmos-link-v1.md now says a card closes only when a caller
  sends `done`, `dismiss` or `snooze`, or when its cause resolves, since Engram has no screen of cards. Card confirmations from other
  apps still wait in Settings > Privacy > Other apps. Atom's to-dos still become follow-up cards after two days (D418's finding),
  left as they are: Atom does not read `cards.list`.
- `CaptureDigestRules` (through `RuleExtractor.digest`) has no caller left but the word-edge table, and `AskRules` fed only the open
  loops: both dormant, removed or kept dormant with D421. `GistRules` lives on only as helpers (`VERSION`, `clean`, `secretTitle`,
  `GistFact`) for `PlainTitle`'s marker, `DeadlineRules` and `SecretWords`.
This replaces D102 and D330 (Home's tabs), D104, D115's card actions, D160 to D169, D170 to D173, D202, D270 to D276 (D277's rule
stays, for the backup card), D300 to D304 and D303's Settings rows. No new permission, network, background work or analytics; the
release asset name and the locked error code are unchanged. Tests: `LegacyCleanupTest` (everything left behind is gone and marked;
once only; nothing there is not an error; another alarm of the app is left alone; the digest's `.tmp` goes too), `NavStateTest`
rewritten for two destinations (Home, `b:` and the extras' pages dropped when read; a note's capture page over it, back to the note),
`NoteDetailsBridgeTest` ("All details" on a note, sensitive or not, reaches the capture page's to-dos and privacy, and back returns), `SuggestionPickTest` (three kinds), `SnoozeTest` (the backup card), and the
screenshots `memory-problem-*`, `memory-backup-*`, `memory-empty-backup-*`, `memory-name-place-*`, `memory-font-200-*` (the Ask
hint is now "Type a question first.", whole at 200 %), and `note-*` with "All details". Removed
with their features: `PromiseLineTest`, `ForYouPartsTest`, `SeeAllCapturesTest`, `CardActionGateTest`, `BriefSnoozeTest`,
`MattersUiTest`, `BriefReceiverTest`, `ReminderBookTest`, `ExtrasTest`, the instrumented `BriefInstrumentedTest` and
`ExtrasInstrumentedTest`, `SetupGuideTest`'s notifications row, `NavStateTest`'s brief and extras cases, and the screenshots of
Home, Captures, the briefs, Home's search, the extras, the briefs' and What matters' pages, a card's confirmation and the reply
draft (`ContentScreensTest` goes; its search hits moved to `MemoryFakes`). The pill and item screenshots draw Memory behind them.
Not checked without a phone: the alarms, channels and Keystore key of a real upgraded install going (Robolectric has no
AndroidKeyStore), the suggestions with a real health report and real stays, and the screens on a real phone.

## 2026-12-20 (the engines of the removed screens leave `:core`)

**D421. The engines of the briefs, What matters, the open loops, the person pages and the day are deleted; their tables stay,
dormant, restored and forgotten as before.** The second half of step 3 of the plan (D420 was the app). Nothing on screen and nothing
Cosmos Link answers changes; schema 11 and export format 2 are unchanged, and so are the release asset name and the locked error code.
- **Deleted.** `core/brief` (`Brief`, `BriefAssembler`, `BriefFire`, `BriefPhrases`, `BriefSchedule`, `Digest`, `DigestMaker`,
  `Feeds`), `core/day` (`Day`, `DayAssembler`, `DayPhrases`), `core/matters` (`Matters`, `Model`, `Ranker`, `GoalMatch`, `Learning`),
  `core/people` (`OpenLoops`, `Loops`, `MattersRanker`, `People`, `CallMatch`) and `shots/MattersImportance`: `ImageExpiry.DEFAULT` is
  `PeopleImportance()` alone, so an important person or a goal kept by an older version no longer keeps a screenshot from being
  offered (people Engram sees the person deals with still do; the app has offered none since D416). `MemoryStore` loses `matters`,
  `loops`, `people` and `hasReminder` (nothing set it since D420); `ShotNotes` no longer asks about a reminder before joining a note
  to its screenshot, and still keeps a note on its own when an older version left a tap, a mark or a loop mark on it. `Vault` no
  longer switches What matters off: there is nothing left to switch.
- **Moved, not deleted.** `PromiseFixes` (D164: "Done" and "Not a promise") to `core/store`, beside `Todos`, which
  uses it for the capture page's to-dos. `OwnerWritten` (D182) to `core/extract`: `MemoryStore.analyze` still sets
  `ExtractionContext.ownerWrote` with it. The two corrections of a person the capture page offers (D341: "About someone else…" splits
  one memory off to another person, "Not a person" hides one for good) move from `People` to a slim `store/PersonFixes`, with the same
  transaction, audit actions (`person_split`, `person_rejected`) and card refresh. `People`'s rename and merge go: the app renames
  through `Graph.renameEntity`.
- **`CallMatch` is deleted, not kept.** It joined calls to people at read time (D142) for the person page's timeline and the open
  loops' missed calls; with both gone nothing calls it, and a test of it alone would test nothing Engram does. It comes back with
  calls in the memory, when a call shows beside a person again. Calls and places themselves are kept as they are (`LocalSources`,
  D415's place naming).
- **`reanalyzeOwnerNotes` goes with the open loops.** It ran the rules again, once per version of them (meta `ask_rules_v`), over the
  owner's own notes of the last weeks, so that asks written before the ask rules ("asked Riya to send the plan") were found and became
  "I asked" loops (D182). Only the open loops read those asks, so nothing needs it. D420 described it wrongly, as a backfill of who
  wrote a note; its line there is corrected. The `ask_rules_v` row stays in meta, unread (a version number, nothing of the person).
- **Forget still wipes every row they kept (D173, D174, D186).** `Forgetter` deletes them in plain SQL instead of through the
  engines: with items, their taps, their own work or personal marks and the marks of their loops (`loop:%:<id>`, `loop:%:<id>:%`),
  then the labels of apps nothing is kept from any more; with a person, their place on the important list and their labels by id and
  by every name of theirs, every tap about them, and the marks of their promises (keyed as `OpenLoop.promiseId` keyed them:
  `mine:`/`theirs:`, the item, and the first 8 bytes of the SHA-256 of the direction and the words; `Forgetter.promiseMarkId` keeps
  it exactly) before the promises go; with a source, the labels of apps nothing is kept from; with everything, every row of
  `matters` and `feedback` and every `loop:` mark. One step is dropped: when a forgotten person had been labelled Personal, their
  remaining items used to get a nameless Personal mark each, so that their messages in a work app did not turn into work (D174).
  Nothing reads work or personal any more, so the forget now only removes.
- **Restore still reads tables 16 and 17.** The `Restorer` checks a backup's `matters` and `feedback` rows against private copies of
  the values the deleted enums held (kinds `person`, `goal`, `label`; label targets `app:`, `person:`, `item:`; labels `work`,
  `personal`; signals `less`, `more`; what was shown `reply_owed`, `follow_up`, `travel`, `date`, `promise`, `item`; what a tap was
  undone for `person`, `app`, `kind`, `goal`), with every check as before. A backup of any version restores; the rows come back as
  they were, dormant, and are exported again.
- **Kept, dormant, as D420 said:** `CaptureDigestRules` (only `WordEdgeCases`, the word-edge table, calls `RuleExtractor.digest`;
  `CaptureDigestTest`, `TitleTidyTest` and `SecretCodesTest` test it) and `GistRules`' helpers. `AskRules` stays with every rule of
  `core/extract` (its `vocative` has no caller but its test). `CardEngine`, the confirmations, capture, search, sensitivity,
  `SecretWords`, reading and transcribing, Atom's digests (D418), `LocalSources`, source health, backup, export and restore, and
  Cosmos Link are untouched: a `cards.list` run on the same memory gives the same answer before and after, word for word.
This replaces D180 to D186 (D186's marks are still wiped, as above). D187 stays for the speed tests still there
(`extract.PerformanceTest`, `shots.ShotsScaleTest`); its other tests went with their features. Tests: `ForgetLegacyRowsTest` (rows
written as the older versions wrote them, with the test helper `LegacyRows`, are wiped by a forget of items, a person with and
without their items, a source and everything, and nothing else is; the promise mark's key is the old one, byte for byte),
`PersonFixesTest` (moved from `PeopleTest`: a split holds when read again, keeps its provenance and moves a promise once; "Not a
person" holds), `ExportMattersTest` (rows of every kind come back column for column; a format-1 backup of schema 7 restores tables
16 and 17; every crafted row is still damage), and, rewritten to write the old rows directly instead of through the deleted engine,
`AiOnDeviceRuleTest`, `MigrationSevenTest`, `ShotsMigrationTest` (the goal row stays through the migration; it no longer keeps its
screenshot) and `ShotNotesTest` (a loop mark keeps a note on its own where a reminder did). Updated: `RuleTodosTest` (`PromiseFixes`'
new package; no open loop to look for), `SecretTodosTest` (no loop words to look at), `ImageExpiryTest` (an open promise, not a
"Still open" mark, keeps a screenshot; an old important person or goal no longer does), `ShotsScaleTest` (no goals to time). Removed
with their features: `brief/` (`BriefAssemblerTest`, `BriefCorrectionsTest`, `BriefFireTest`, `BriefPerformanceTest`,
`BriefScheduleTest`, `BriefShotsTest`, `DigestPolicyTest`, `BriefTestSupport`), `day/` (`DayAssemblerTest`, `DayPerformanceTest`,
`DayStoreTest`), `matters/` (`FeedbackTest`, `GoalMatchTest`, `MattersOffTest`, `MattersStoreTest`, `RankerTest`, `WorkLabelsTest`),
`people/` (`LoopRulesTest`, `LoopScaleTest`, `OpenLoopsTest`, `PeopleTest` but the three tests moved, `TaskLoopsTest`), and
`ImageExpiryTest`'s four tests of What matters' importance, `ShotNotesTest`'s failing reminder check and `ShotsScaleTest`'s timing
with goals. Nothing here needs a phone; a restore of a real backup made by an older installed version was not tried.

**D422. Settings becomes plan screens 4 and 5: Sources keeps every way in, with what the phone stopped; Apps and AIs keeps every
reader, with what it read.** Step 4 of the plan, first half (PR 3a). Settings goes from seven rows to six: "Your memory" (Sources,
Apps and AIs), AI (AI and reading), Safety (Backup, Privacy and lock), Forget. No schema, export format, Cosmos Link contract, release
asset name or locked error code changes; no permission is added.
- **The pages, mapped.** Of the thirteen pages, `SCREENSHOTS` is folded into `SOURCES` (its reading group, `ScreenshotsReading`, sits
  under the switches when screenshots are on or text waits or failed; a saved place on it opens Sources, `SettingsPage.parse`);
  `CALLS_PLACES` stays, one level down from Sources; `RUNNING` ("Keep Engram running", D417) is a row of Sources as well as Memory's
  suggestion; `LINK` is listed again, retitled "Apps and AIs", and `ACTIVITY` is one level down from it; `PRIVACY` loses its Other
  apps and Activity log rows and keeps lock now, Lock, the screenshot switch, the quiet numbers and the key line. `AI_READING`,
  `MODELS`, `LOCK`, `BACKUP` and `FORGET` are unchanged.
- **Sources (screen 4).** On top, a card per problem the health check found (D122: access lost, the listener or a job stopped, a
  missed boot, a source gone quiet), with the same one tap as on Memory and "This is normal" for a quiet source; the screenshots' text
  problems are left to the reading group below, which says the same with Read now. The switches, notification apps and calendars are
  as before. The health check runs while the page is open and again on resume, as Keep Engram running's does; nothing is polled.
- **Apps and AIs (screen 5).** A request waiting comes first (D25: only a tap here runs it); then each app the person allowed over Cosmos Link,
  with its switches, how much it read (the activity log's count) and "Cut off this app", which after a confirmation revokes every
  kind of access at once (`LinkConsents.revokeAll`, logged as the person's `link_revoked` for `all`); as after one switch, the app
  is not asked again until the person turns a switch back on (D25), and what it read before is not taken back. Then Atom's AI: its status, "Use Atom's AI", "Let Atom use a cloud model" (D370, D418), and AI and
  reading one tap away. Then the eight newest reads by apps and AIs and the full activity log. An app that never read says so.
  A row is chosen by its action, never by its actor: a capture is logged with its source as the actor (`screenshot`,
  `notification`, `calendar`, `share`, ...), so filtering out `user` and `engram` let the person's own captures through as reads
  (caught in review). Only `AuditAction.reads` (read, search, get, open, cards.list, ai.generate, open in Atom) show, and
  `AuditAction.REFUSED` for a read: it is written only by `Audit.logRefusal`, which only Cosmos Link calls, with the calling app as
  the actor, and it is a different action from `capture_refused` (the person's own capture turned away because its source is off),
  so an app turned away from the memory shows here; a refused write is left out, since it read nothing. The rows are read apart from
  the log (`Audit.list` takes the actions; `PrivacyState.access`, the newest 40), so a phone full of captures cannot push the reads
  out of the newest 200 rows.
- **Forget from a note's full page lands on Memory.** "All details" opens the capture page over the note (D420); forgetting there used
  to pop only the page, showing the note just forgotten. `NavState.forgotten` now drops every place open on that id.
- **Split.** Backup with restore inside the app, Forget by date, an About page with the licence and the rename of Privacy and lock
  into the lock settings are new work rather than folds; they are the second half (PR 3b), so every step leaves Settings whole.
- **Strings.** New: the page and row titles above. Removed with their rows: `privacy_apps`, `privacy_apps_body`,
  `privacy_apps_row_body`, `audit_log_row_body`, `settings_screenshots`; `settings_group_capture` is `settings_group_memory`.
- Also: `ImageImportance.items`' KDoc said it was a reminder the person set; it is marks the caller keeps outside the memory.
Pictures: new `settings-sources-screenshots-*`, `settings-sources-lower-*`, `settings-sources-empty-*`, `settings-access-*`,
`settings-access-lower-*`, `settings-access-empty-*`, `settings-access-sensitive-*`; changed `settings-*`, `settings-sources-*`,
`settings-privacy-*`, `settings-activity-*` (its sample log now holds a capture and a refused capture, which the full log lists and
Recent reads on `settings-access-*` does not) and the unfolded pictures that show the list beside a page; removed `settings-screenshots-*`,
`settings-other-apps-*` and `settings-privacy-no-apps-*` (Privacy and lock has no app rows left to hide, so that test went with
them). Tests: `NavStateTest` (forgetting from a note's capture page lands on Memory; a saved Screenshots page opens Sources),
`SourcesAccessTest` (Sources leaves the text problems to the reading group; recent reads show an app's read, search, AI request
and turned-away read, and never a capture, edit, forget or refused capture logged under its source, the person's or Engram's own
change, an app's write or its refused write; newest first, eight at most, captures between them not counted), `StoreTest` (the log
read for some actions only, newest first).
Not verified on a phone: a real health problem's card and fix on Sources, a real Cosmos Link app's reads and its cut-off, and Atom's
status on Apps and AIs.

**D423. Forget by date; "Lock and security" takes in the Lock page; About; restore over a memory that holds things waits for its
own change.** Step 4 of the plan, second part (PR 3b, first half). Settings has seven rows: "Your memory" (Sources, Apps and AIs),
AI (AI and reading), Safety (Backup, Lock and security), Forget, and About. No schema, export format, crypto, Cosmos Link contract,
release asset name or locked error code changes; no permission is added (About's links are opened by the browser, `ACTION_VIEW`
with `CATEGORY_BROWSABLE`; Engram itself still has no `INTERNET`).
- **Forget by date (screen 7).** A row of Forget opens its page (`FORGET_DATES`): From (a day, or "The beginning") and To (a day,
  "Today" at first), each picked on a month in a calm dialog; then how many things were kept on those days, and a red row that asks
  "Forget N things?" with both days written out. Both days are included in full, by the phone's clock: the range is half-open, from
  midnight at the start of From until midnight at the end of To, by `created_at` (when each thing was kept), and never past the
  moment of the count, so nothing kept after the count goes uncounted (`keptRange`). The count and the forget use the same range,
  and the count is kept with the days it was made for: when a day changes, the count is cleared and the red row and its question
  wait for the new one, so the number asked about and the days forgotten can never disagree;
  only ids and a `COUNT(*)` are read, nothing is opened or decrypted in bulk. `Forgetter.forgetKeptBetween` chooses the ids and hands
  them to `forgetItems`, exactly as on an item's page: files, derived rows, the rows older versions kept for it (D421) and a calendar
  instance's tombstone, then compaction. The audit log says `forget` / `dates` and how many, never the dates. A thing is whole: a
  stay or call is forgotten by when it was kept, not cut at midnight (Calls and places keeps its own hour and day delete, D144).
- **Lock and security.** "Privacy and lock" (D303) becomes "Lock and security", with when Engram locks and "Lock when the screen
  turns off" on the page itself, so the Lock page goes; a saved place on it opens Lock and security (the enum keeps its saved name,
  `PRIVACY`). The lock's default is not changed here: a stronger default is step 5. Strings that sent the person to "Settings,
  Privacy" or "Settings, Models" now name Apps and AIs and AI and reading.
- **About.** Engram's version and build number (`BuildConfig`), the Cosmos suite line, GPL-3.0 with "Read the licence"
  (gnu.org) and the source code (github.com/namanwtf/engram), each address also written out for a phone with no browser, and the
  open-source parts inside the app with their licences as `docs/licenses.md` lists them. The licence table has a Ships column
  (`app`, `imported`, `test`, `later`); `AboutNoticesTest` reads it and fails when a row marked `app` is missing from About, when
  About lists a part the table does not mark `app`, or when About's licence is not the start of that row's Licence cell. Models the
  person imports carry their own licences, shown where they are imported.
- **The split.** Backup's restore inside the app is the second half of PR 3b. Today restore goes only into an empty memory (D92,
  D106), and the restore path builds the new vault where the old one is (`Vault.createForRestore` deletes the device key and the
  files first; a failure destroys everything). Replacing a memory that holds things, safely, needs a staged swap in `Vault`: the
  phrase checked against the file first; the current files moved aside, the device key kept so the old `mk.ks` still opens them; the
  restore into the empty place; then the old files deleted only once the restore is complete, a marker making a crash at any point
  roll back at the next start; any failure moving the old files back. That is key handling in `Vault`, testable only by the
  instrumented tests on a phone or emulator, and it reverses D92 ("no replace of a memory that holds anything"), an owner decision;
  so it ships on its own, after the owner confirms the reversal.
Pictures: new `settings-forget-dates-*`, `settings-forget-dates-none-*`, `settings-forget-dates-picker-*`,
`settings-forget-dates-confirm-*`, `settings-about-*`, `settings-about-lower-*`, `settings-security-*`, `settings-security-lower-*`,
`settings-forget-unfolded-*`; changed `settings-forget-phone-*`, `settings-phone-*` (About under Forget) and `link-approval-*`
(its line now names Settings, Apps and AIs); removed `settings-privacy-*` (now
`settings-security-*`) and `settings-lock-*` (the page went). Tests: `ForgetByDateTest` (the start included, the end not; an empty or
backward range forgets nothing and is still logged; files, derived rows and older versions' rows go; a calendar instance leaves its
tombstone; the audit log holds the word `dates`, never the days), `ForgetDatesTest` (both days whole, a single day, the beginning, today stopping at the count, the phone's zone),
`AboutNoticesTest` (About against the table, and each way they could drift caught), `NavStateTest` (a saved Lock page opens Lock and security). Not verified on a phone: the day picker with
TalkBack and at the largest font, a forget by date over a real memory (its time and the compaction after it), and the links of
About in a real browser.

## 2026-12-21 (step 5 begins: a regular place is asked about once)

**D424. A place is asked about once it has been a regular stop for more than a week, and only once; Office and Hotel.** Step 5 of
the plan, PR 1 (the behaviour D415 fixed; the "regular for a week" rule and the label set land here, as D415 said they would).
- **Regular for more than a week.** `LocalSources.namingCandidates` now offers an unnamed place when its stays of the last 28 days
  (`WINDOW_DAYS`, was 14) fall on at least three different days (`REGULAR_DAYS`) whose first and last are more than seven days
  apart (`REGULAR_SPAN_DAYS`): an office from one Monday to the Tuesday after, a gym once a week at its third visit. Two days, or
  three within one week, are not enough. Grouping (150 m) is unchanged.
- **Asked once.** Memory shows at most one place question (`placeToAsk`). When `NamePlaceCard` is first shown, the day is kept
  (`asked`; the meta row `places_asked`, `<stay item id>|<epoch ms>`, in the encrypted memory, not exported: a restore may ask
  once more). The question stays on Memory that day; while it is open, only its place is offered, however many newer regular places
  there are, and nothing at all if its place stops being regular (some stays forgotten), so the card shown is always the question
  recorded and no other place is shown unrecorded. Left unanswered past that day, it
  counts as "Don't ask about this place" (`ignoreFromStay`): an ignored place, not listed, never asked again, and still named from
  one of its stays' pages as before. A question answered, or whose stay was forgotten, is settled at the next look. A question
  never shown (another suggestion sat on Memory) is never settled, so nothing is decided for the person unseen. A second card the
  same day does not replace the first question. The card reads "5 days here since Tue, 1 Dec (41 h 40 min). Its name will show on
  those stays. Engram asks only once.": since how many days grows with the window, it gives the first day rather than every day.
- **Office and Hotel.** `PlaceLabel.HOTEL` (`hotel`) is added; `WORK` keeps its wire `work` and is shown as "Office", the owner's
  word. The quick names, on the card and in the name dialog, are Home, Office, Gym and Hotel (`PlaceQuickLabels`).
- **Schema 12.** No table or column changes: the version moves only so that an export holding a `hotel` place is refused by an older
  Engram as made by a newer one rather than called damaged, as schema 9 did (D285). Format 2 holds schemas 10 to 12; a file of
  schema 10 or 11 holding `hotel` is damaged.
Places stay local (D142, D371 unchanged): nothing here reaches Cosmos Link, the digest or any AI. No permission, no background work.
Pictures: changed `memory-name-place-*`, `suggestion-name-place-*` and `suggestion-name-place-font-200-*` (four names, the first
day). Tests: `PlaceAskTest` (the rule at each edge: two days however far apart, seven days apart and eight, a day just outside and
three just inside the 28 days; asked once; never settled unseen; a second card not replacing the first; answered; forgotten; the
open question's place offered past five newer places, and nothing else shown while it cannot be), `ExportHotelTest`, `NamePlaceCardTest`; `LocalSourcesTest`'s two naming tests now use stays that meet the rule.
Not verified on a phone: the ask over real weeks of stays.

**D425. Every note has a type, given by how it came in, and the person can change it.** Step 5 of the plan, PR 2.
- **The set** (`NoteType`, its wire in brackets), small and meant to last: what a note is, not what it is about. Kept by Engram from
  how it came in: Screenshot (`screenshot`), Photo (`photo`), Video (`video`), Voice note (`voice`), Link (`link`), Document
  (`document`), Message (`message`), Event (`event`), Call (`call`), Place (`place`); written by the person: Note (`note`, the
  default), Journal (`journal`). Only a person gives, for now: Topic (`topic`), Learned (`learned`), Highlight (`highlight`), Skill
  (`skill`), Code (`code`), AI chat (`ai_session`), the kinds of note plan section 1 names. Anything that fits none is a Note. What
  a note is about (a trip, a person) is a topic or a link (later PRs), not a type, so the set does not grow with subjects.
- **The rules** (`NoteType.derive(kind, source, file types)`), first match wins: by source, `screenshot` → Screenshot,
  `call_log` → Call, `places` → Place, `calendar` → Event, `notification` → Message, `day_page` → Journal; by kind,
  `screenshot`, `voice`, `call`, `stay`, `event`, `message`, `web` → Screenshot, Voice note, Call, Place, Event, Message, Link; by
  its files (a screenshot's preview never counts; types compared trimmed and in lower case), any `video/` → Video, else any `image/`
  → Photo, else any `audio/` → Voice note, else any file at all → Document; then kind `photo` (a photo whose file is gone) → Photo;
  else Note. So a video or a PDF shared to Engram, which the share sheet keeps as a note with a file, is a Video or a Document. A
  kind or source this build does not know falls through to Note; nothing throws.
- **Who gave it** (`TypeBy`): `capture` (the rules, at capture or by the migration) or `person`. A third value, `ai`, is reserved
  for step 6 and allowed by the column's check, but nothing writes it here, and a restore refuses it.
- **The person's choice.** On the Note screen the type is the first pill under the title, with a small arrow; a tap opens "Type of
  note", every type but Call and Place, the current one checked. A pick is stored at once (`MemoryStore.setType`) with
  `type_by = person`; it changes nothing else (not the updated time, the titles or the search index), and a source sending the
  same thing again (a calendar event) leaves it alone. A call's or a stay's type is only shown: it is what made it, and the store
  refuses to change it, or to give Call or Place to anything else.
- **Schema 13.** `items.type` (text, default `note`; a trigger refuses any value not in the set) and `items.type_by` (text, default
  `capture`, check `capture`, `person` or `ai`). The migration gives every note kept before the type the rules give it, in SQL that
  mirrors `derive`; a test runs it over every kind and source this build knows, and one of each it does not, with thirteen sets of
  files, and fails on any note where the two disagree.
- **Export.** Format 2 at schema 13: an item's record ends with `type` and `type_by` (21 fields; 19 at schemas 11 and 12, 18 at 10).
  A file of an earlier schema restores each note with the type the rules give it from its source, kind and files (once its files
  are in, at the end), `type_by = capture`, as the migration would. At schema 13 a type not in the set, a `type_by` other than
  `capture` or `person`, or a person's Call or Place is damage. An older Engram refuses a schema 13 file as made by a newer one.
- **Not handed out yet.** The type is shown on the Note screen only. Cosmos Link's `memory.search` and `memory.get` list an item's
  fields one by one, and the type is not among them: the contract, `v` and the digest are unchanged (a test checks the fields and
  that both read the same, byte for byte, after the person changes a type). Atom getting and setting types waits for step 6.
No permission, no network, no background work. `PillChip` (ui/common) gains an optional icon after its words and a TalkBack label
for its tap. Pictures: `note-*` and `memory-*`'s note pane show the type pill; new `note-type-*` (the choice open, phone and
unfolded). Tests: `NoteTypeDeriveTest` (each rule, the order of files, odd and unknown values, the wires), `NoteTypeMigrationTest`
(the migration against the rules over every combination; the trigger and the check), `NoteTypeStoreTest`, `ExportTypesTest`,
`LinkNoteTypeTest`, `NoteTypePickTest`.

**D426. Every note from outside Engram keeps a link back to where its thing lives.** Step 5 of the plan, PR 3 (plan section 1).
- **Schema 14, `origins`** (one row per note at most, forgotten with it): `item_id` (key), `kind` (`web`, `file`, `calendar`,
  `app`; `gallery` is allowed by the check for PR 4 and written by nothing here), `url`, `app` (a package, or an app's name a
  screenshot's file name gave), `location` (a file's `content://` address, or a calendar event's id), `label` (a file's name),
  `at` (when it was kept) and `how` (`capture`, `screen`: an address read from a screenshot, or `backfill`). `OriginRules.valid`
  checks every row before it is written: the fields its kind needs and no others, http or https only, at most 2048 characters, no
  spaces or controls; an app's name or a file's name at most 255 characters, not blank, with no control characters (an app's label
  may hold spaces and any script, so nothing narrower: the Note screen shows it as text only, cleaned of direction marks and cut
  short by `LinkDisplay.safeLabel`). A screenshot's file name gives only a name of letters, digits, spaces and `._+-`.
- **What is recorded, per capture** (`OriginRules.of`, first match wins). A calendar event: its event id. A share with a file that
  is not the gallery's: the file's address and name (Engram also asks to keep the share's read grant for good, which only a
  sender that allowed it gives; most allow it for that moment only; it is given back when the last note from that file is
  forgotten, by any path: `Forgetter.onFilesForgotten` tells the app, which releases it). A share or a Cosmos Link capture whose text holds a web
  address: the first one. Otherwise the app and the time. The app is the sender Android itself vouches for (`launchedFromPackage`,
  Android 14 on, only when the sender chose to share who it is; never the referrer, which the caller sets), the calling app's
  package for a Cosmos Link capture, a notification's package, or the app a screenshot's file name says it was taken in
  (`Screenshot_<date>_<App>.png`, the name read with the images access Engram already has). A screenshot whose read text shows an
  address (in its text, or as an address bar's `site.tld/path` line near the top) gets that address once it is read
  (`how = screen`), keeping its app; never in place of an address a source gave. A typed, voice, tile or day-page note lives in
  Engram and has none; a call or a stay has none (local only, D142).
- **Notes kept before.** After each unlock, on the existing worker thread, right after the old-titles pass (D103) and in the same
  way: a batch at a time, the store's lock held for one note at a time, stopped by a lock. It gives each note that could have an
  origin and has none the best its own content allows: a calendar event's id from its source key, the first web address in what
  was shared or sent, the address a screenshot's read text shows, else a notification's app (or none) and the time; `how =
  backfill`. A shared file's address was never kept, so such a note gets the app and time only. It is a pass that ends, not a
  poll: once every note has one, it finds nothing. A restore of a file from before schema 14 runs it to the end too.
- **The Note screen.** A row under the actions: "Open where it came from" with "Opens example.com. Engram can't check from here
  whether it is still there." for a web address (with "From Chrome" when the app is known), the file's name, or the calendar; a tap
  is an ACTION_VIEW of the address (a web one also BROWSABLE and only http or https; a file's with its read grant handed on; an
  event by id), never a fetch; no app opens it: "No app on this phone opens that link", as About; a file Engram may no longer hand
  on: said. A file or event checked and gone: "No longer on this phone", and that the note still holds what was in it; nothing to
  tap. A file still there but no longer Engram's to open (the share's grant ended): said, nothing to tap. Only an app and a time:
  "Where it came from" with them, nothing to tap. The check is one look, for the note on screen only: the file's own grant, the
  calendar's access only when it is already granted (else nothing is said and the row is offered).
- **Engram can't check a web address** (plan decision 5): it has no internet, so a post deleted at its source is only found out
  in the app that opens it. Only a local source says "no longer on this phone".
- **No new permission.** Opening uses ACTION_VIEW; checking uses access Engram already has. A shared photo or video of the
  gallery gets the app and time only: keeping it by reference needs the gallery's video permission, which PR 4 asks the owner
  about (`OriginKind.GALLERY` is kept for it).
- **Export.** Format 2 at schema 14 gains table 19 `origins` with its `since` (a schema-only addition, as schemas 6 to 8 did in
  format 1). The restore checks each row as the store does, plus the note being in the file from a source that can have one and
  not a call or a stay, and one per note; an older file gets the backfill at the end. An older Engram refuses a schema 14 file as
  made by a newer one.
- **Not handed out yet.** Cosmos Link's `memory.search` and `memory.get` list an item's fields one by one, and the origin is not
  among them: the contract, `v` and the digest are unchanged (a test checks the fields, that no origin or app shows, and that both
  read the same, byte for byte, after an origin changes or goes). Step 6 decides what Atom sees.
- **Also.** A restore no longer accepts a person's type (D425) for a call or a stay from a schema 13 file, as `setType` refuses
  it: damage, as for a person's Call or Place.
No network, no wake lock, no poll. Pictures: `note-phone-*` shows the screenshot's "Where it came from" (WhatsApp and the
time; unfolded, it is below the frame); new `note-origin-web-*` (phone and unfolded) and `note-origin-gone-*` (phone). Tests: `OriginRulesTest`,
`OriginStoreTest` (capture, screen reading for screenshots only, backfill, forget and the file grant given back),
`ExportOriginsTest`, `LinkOriginTest`, `OriginAccessTest` (the intents, the file and calendar checks, giving a grant back),
`NoteOriginTest` (the row), `ScreenshotColumnsTest` (the columns, the app from a screenshot's file name).

**D427. The retention of originals is built and runs as a trial only: it counts what would go and deletes nothing.** Step 5 of
the plan, PR 5 (plan section 1). PR 4 (a link back to the person's own photos and videos, kept by reference) needs the gallery's
video permission and was put after this; it takes the next free number when it lands. `core/retention/Retention.kt`.
- **What an original is.** An attachment of a note that is not its preview (`thumb`): a picture, a recording, a file. The note
  is the unit: every original of a note must pass, or the note keeps them all. A note with no original (typed words, a
  recording whose audio is gone, a photo or video held only by reference as PR 4 will keep them) has nothing to delete and is
  never a candidate.
- **The eight checks** (`RetentionCheck`, each one SQL condition over `items i`, the same text for the plan of every note and
  for the check of one note at the delete):
  1. *Active, not pinned, not kept*: `state = 'active'`, `pinned = 0`, no `image_expiry` row in `keep`.
  2. *Done*: no `pending` job of any kind for the note (reading, transcribing, Atom's digest, a preview), and every original
     read with its reading stored: a picture has a `recognized_text` row for that attachment (an empty one counts), a recording
     a `transcripts` row for it. Any other kind (a PDF, a video) is never done, so never deleted. A note with words waits for
     Atom's digest (D350) as a pending job, so while Atom's AI is off or not there nothing with words passes this check: the
     retention then keeps everything, which PR 6 may revisit with the owner.
  3. *Not the only copy of the meaning*: each picture's own reading has words, and a recording's note has words (its transcript
     is its text). "Words" means something other than spaces, tabs and line breaks. A photo of a view, read empty, keeps its
     original.
  4. *Preview*: a note with a picture has a `thumb` of an image type, more than 0 and at most 256 KB, and its file is there
     (`BlobStore.exists`). A recording's preview is its transcript (checks 2 and 3). Only screenshots keep a preview, so a photo
     shared in keeps its original until previews are made for it.
  5. *Link back*: an `origins` row (D426). Notes that live in Engram (a voice note recorded here, a photo added by hand) have
     none, so they keep their originals.
  6. *Checked*: Atom's digest of the words the note holds now (a digest made from other words is dropped, D350), or the
     person's own summary (not blank). Never a title: `items.title` can come from outside at capture (a share's subject, a
     notification's title, a Cosmos Link caller's `title`), so it says nothing about whether anyone read the note. The summary
     is written only by the Note screen's edit (`updateItem`) or restored from the person's own backup; no capture, share,
     notification or Link call sets it.
  7. *Nothing still due*: no open to-do, no open or snoozed card, no due time from now on, no date found in it from now on
     (a booking, an event, a deadline) that the person did not reject.
  8. *Age*: created at or before now less the window (3 calendar months in the store's time zone; 6 is the other choice).
- **The budget.** Originals' bytes (previews not counted) past the budget (2 GiB): after the window's notes, the oldest notes
  that pass every check but the age go, oldest first, until what is left is at most 90 % of the budget. If those that qualify
  cannot bring it that low, the budget takes none of them (`budgetUnmet`); the window's notes still count. Only the age is
  skipped, never another check.
- **One path, checked again at the delete.** `Retention.run` is the only path that deletes. Under the store's lock and in one
  transaction it asks every planned note's checks again (`failing`, the same SQL; the age not for the budget's notes), counts
  only those that still pass, with the sizes their originals have then, and takes the budget's notes only all together and
  only while they are still needed (past the budget, not at it; reaching the floor exactly is enough). It refuses a report
  that names a note twice. In this build it refuses anything but a dry run (`require(dryRun)`): it writes nothing.
- **The delete it is built for has two steps** (not reached): in the run's transaction, each file's name goes into a journal in
  `meta` (`retention_pending:<file>`, never exported) and its attachment row with its wrapped key is deleted; after the commit
  the files go and their journal lines are cleared. `Retention.sweep`, after each unlock on the worker after the backfills,
  finishes what a crash left (a journalled file whose row is gone is deleted; every line cleared); in this build it runs as a
  dry run, only reports, and refuses anything else (`require(dryRun)`), as `run` does.
- **Settings, Sources** shows "Originals over time": "Would free X, N originals" (or "nothing now"), what originals take now,
  and that this is a trial run with the default rule (3 months, 2 GB) that deletes nothing. It is counted while Sources is open
  only (`ShotsModel`), never in the background. The person's choice of 3 or 6 months and of the budget comes with the change
  that turns deletion on (PR 6), after the owner reviews this line.
- **Unchanged.** No new permission, table, column, export field, job, alarm or service; no wake lock or poll. Cosmos Link's
  contract, `v` and the digest are unchanged and show nothing of retention (a test reads `memory.get` and `memory.search` byte
  for byte before and after a dry run). `BlobStore` gains `exists` (a default over `names()`; the app's file store checks one
  file).
Pictures: new `settings-sources-originals-*` (phone). Tests: `RetentionChecksTest` (each check alone, a case for every part,
the window to the millisecond, each check asked again at the run, the note as a unit, files Engram cannot read, notes with no
original, a recording's transcript as its preview, a title from outside never checks, every recording transcribed, the window's
end in the phone's zone at a month's end), `RetentionBudgetTest` (oldest first to the floor, the window first, the floor's
edge, too few qualify and none goes, only the age skipped, all or none at the run, exactly at the budget and exactly at the
floor at the run, sizes read again at the run, a note twice refused), `RetentionDryRunTest` (nothing
changes, a real delete refused, the sweep only reports, Link shows nothing), `RetentionRandomTest` (60 random stores: every
would-delete note passes every check as the store and a Kotlin oracle read it, and the plan is the oracle's).

**D428. The Note screen shows a note as a typed object: its facts as a table, whose words are whose, and one place for its look.**
The owner asked for the data formatting of the best second-mind apps (Notion's properties, Capacities' typed objects). U1a, the
first of three steps of the Note screen (U1b: where it appears; U1c: what each type adds). App only.
- **Facts** (`NoteFacts.of`, pure): rows of key and value under the title and actions, from what Engram already holds for the
  note and nothing else: Booking (its reference; the row is named by its type: Flight, Train...), When (dates found, in order,
  two at most and "and N more"; a day said without a time is shown as the day), Due, Who (the sender of a message someone else
  sent, then people it is linked to, then names found, once each), Where, Site (the host of a web link back, or of a link note's
  address), Amount (in the phone's way of writing money), Organisation, Topic (only a project it is linked to), To-dos (how many
  are open), From (how it came in, and the app) and Saved. Nothing is invented and nothing is written. A fact or link the person
  removed (rejected) never shows; a rejected to-do is not counted. Facts made by Atom show as the rules' do: they are stored as
  extractions alike.
- **The type picks what comes first**: a message, who; an event, when and where; a link, the site; a document, amounts and
  when; a screenshot, photo or video, the app and the time (what it is about). Then one order for the rest.
- **Short and graceful.** At most 6 rows (From and Saved always among them) and 2 lines a value, so what was captured stays near
  the top. With nothing beyond From and Saved there is no table: the two stay pills under the title, as before. A sensitive note
  shows only From and Saved, so never a table; a call or a stay keeps its own section (U1c).
- **Summary: whose words.** The person's own summary is shown in a block of its own ("Your summary") and wins over Atom's; else
  Atom's, in an accent callout that says it is Atom's and where it ran ("on this phone", or "in the cloud" when Atom said so);
  else the rules' line under the title. Never two summaries. The facts do not depend on the summary.
- **What was captured** says who wrote it: "You wrote", "Riya Sharma wrote", "From WhatsApp", "What was shared", "From your
  calendar", "Transcript, made on this phone" (or "corrected by you"); the words are selectable. A transcript is said whenever the
  note has one, whatever its type (the person may retype a voice note as a Journal; a screenshot a voice note joined, D320, holds
  the recording's transcript): a model's words are never said to be the person's. Words the person wrote on a voice note before any
  transcript (kept as a corrected record with no model) are "You wrote". Not yet: text the person edited on a message or a share
  still carries the sender's or "What was shared" label, as Engram keeps no mark of an edit outside a transcript; a mark would be
  a write-side change, left for later. The text read from a picture is a block of its own ("Text read from the picture").
- **One place for the look.** `ui/theme/NoteTokens` holds the Note screen's radii, spacing, type sizes, row limits and colour
  roles (all from the miuix colour scheme), so a later restyle changes one file.
- **Unchanged.** No new permission, table, column, query, export field, job or Link change; AI is still one note at a time behind
  consent, and nothing here calls it.
Pictures: `note-*` redrawn; new `note-message-*` (phone). Tests: `NoteFactsTest` (only what is held, removed facts never show,
sensitive and local-only notes, who first and once each, more than three counted, dates in order and a day as a day, a
booking's reference and type, topic only from projects, open to-dos, the site only for a web link back or a link note, each
type's lead and every type ordering every key once, the six-row cap keeping From and Saved, the person's and Atom's summaries
both present with the same facts, amounts, who wrote what was captured, a transcript said whatever the type, no removed fact of
any kind), `NoteBlocksTest` (the person's summary wins and the facts stay, Atom's summary says where it ran and is not said twice
when it is the title, no table for a note with nothing more and then the pills, with a table no pills, a sensitive note keeps
the person's summary, an amount as money, a value cut at two lines, a retyped voice note still says transcript). The amount rule
uses `[0-9]`, never `\d` (D410, D411).

**D429. `:core:test` declares the source folders its tests read as text, so an app-only change runs it.** Found in the review of
D428: `NoAsciiWordBoundaryTest` (D410, D411) walks every Kotlin file of `core/src/main` and `app/src/main` as text, but those
files were not inputs of the `:core:test` task. A change to the app alone left the task up to date, or taken from the build cache
in CI (`setup-gradle` restores it), so the check never ran on the change; D428's first push had a `\d` the test would have
refused, CI was green, and the release workflow (`cache-disabled: true`) would have failed after the merge. Every app-only change
before it had the same hole.
- `core/build.gradle.kts`: `tasks.test` takes `**/*.kt` under `core/src/main` and `app/src/main` as inputs (relative paths), so
  they are part of its up-to-date check and its cache key. A test that comes to read another folder of the project adds it there.
  No `--rerun`: caching stays correct and cheap.
- Checked: with D428's `\d` in place, `:core:test` went from UP-TO-DATE to running and failing on it; with the rule fixed, it
  passed; a change to a comment in one app file alone then ran `:core:test` again (not up to date, not from the cache), and a
  second run with nothing changed was UP-TO-DATE.
- No other test in `:core` reads the project's files (the rest use temporary files and folders).

**D430. The Note screen says where a note appears: what it is linked to, how many notes each is in, and the notes it shares
them with.** U1b, after D428 and D429. It replaces the screen's "Links" list (D419).
- **Appears in.** The people, places, organisations and projects the note is linked to (links nobody cut, entities nobody
  rejected), each once, in the facts' order (people, places, organisations, projects), each with how many notes it is in, this
  one included ("Person · 9 notes"; "Organisation · only in this note"). At most 8 rows, the rest counted ("2 more"). A tap
  searches the memory for the name, for every type now, not only people (D340); the entity's own page comes later (U3).
- **Related notes.** The newest 5 notes that share one of them, each with what it shares and the day it was saved; a tap opens
  it over this note (back returns). Never the note itself, an archived note, a call or a stay, or a link someone cut on either
  side or through a rejected entity.
- **Sensitive notes, decided.** A sensitive note is **never a related note**: it shows where the person looks for it (Memory,
  search, its own page), never offered beside another note, the kind of list a later step may hand on (step 6). The store's read
  leaves them out, and the model checks again before the screen. A sensitive note **is counted** in an entity's number: a number
  says nothing of what is in it, and it is among the notes the tap's search finds, so the count and the search agree. A
  sensitive note's own page shows what it is linked to and the (never sensitive) notes it shares them with: nothing of it is
  shown elsewhere by that.
- **Two read-only queries in `:core`** (`Graph.noteCounts`, `Graph.relatedNotes`), justified: the screen needs counts and
  neighbours over the whole graph, which no existing read gives (`itemsOf` is one entity at a time and has no sensitivity rule),
  and reading them in SQL keeps the Note screen to one read per open. They only read: no write, table, column, index, export
  field or schema change; a test checks that nothing in the database changes. Not offered over Cosmos Link: its contract is
  unchanged.
- **The look** is NoteTokens (D428): the same blocks, a round mark (a person's initial, else the type's icon), and the list's
  spacing and limit there too. No new permission, no network, no background work, and no AI from these blocks.
Pictures: new `note-appears-*` (phone, scrolled); `note-sensitive-*` and `note-origin-web-*` redrawn. Tests:
`AppearsInTest` (`:core`: counts per entity, one note once, a cut link and a rejected entity not counted, a sensitive note
counted but never related while its own page still has its related notes, the newest first with what they share, the limit,
never itself or through a cut link on either side or a rejected entity, a call never linked or counted, not even one linked
in an older store, an archived note neither counted nor related, notes of the same moment in the order kept, only
mentions count or relate on either side, reading writes nothing), `NoteAppearsTest` (each once in type order with its count, cut, rejected, nameless and unidentified links left out,
the counts and the search on tap, the cap with its count, a related note's line and the tap that opens it, nothing when there is
nothing, and the model's last check that drops a sensitive related note).

**D431. The Note screen shows each type of note as the thing it is: a call and a stay as their own table, a picture cut to
keep the page in sight with the web addresses read in it, a link as a card.** U1c, the last piece of the Note screen (D428,
D430); the Today dashboard (U2) follows.
- **A call** is a table headed "Call": who (the name, else the number, else that it was withheld), which way, when, how long,
  and the number when there is a name. A missed call (missed or voicemail) says "Missed" in the colour of a warning and has no
  length. Below it only "Stays on this phone" and the corrections (D140, D141): who, when, how long and which way are not said
  twice. The capture page's card is unchanged (`CallStaySection(item, details = true)`, the default).
- **A stay** is a table headed "Stay": the place (its name; else "Not named, 300 m from Toit" when a named place is near; else
  "Not named yet"), when it began and ended, how long, how many stays the place has ("6, this one included"), and how sure the
  phone was. The count is only for a named place and never on a sensitive stay.
- **One read-only query in `:core`**, `LocalSources.visitsAt(placeId)`: the number of stays at a place, archived ones not
  counted. Justified: no read gave it (`dayEvents` is a time range, `places` has no count), and one COUNT keeps the open to one
  read. It only reads: no write, table, column, index, export field or schema change; a test checks nothing in the database
  changes. Not offered over Cosmos Link (calls and stays never are, D142): its contract is unchanged.
- **A picture** is at most 240 dp high (NoteTokens.PictureMaxHeight), its top shown, so a phone screenshot no longer pushes the
  title, the facts and the summary below the fold; a tap shows the whole picture, another makes it small again (the choice is
  kept while the note is open).
- **The web addresses read in a picture** (its recognised text) are rows under "Web addresses in the picture", each its host
  and address: http and https only, the sentence's end trimmed, each once, in the order read, at most 5
  (`OriginRules.webAddresses`, the rule of `webAddress`, D426); not the one its way back already opens. A tap opens it as the
  way back does: `ItemActions.openOrigin` with a web origin (how = SCREEN), so ACTION_VIEW in the app for links, only for an
  address `isWeb` accepts, and a quiet message when no app opens it. Nothing is kept: the rows are read from the text each time.
- **A link** (type Link) is a card: the site, the note's title, the address, what opening it does (D426) and the app it came
  from; a tap opens it. Its address is the web way back when there is one Engram can open (not one it can no longer reach or
  that is gone; the way-back row then stays as it was); else, for a note that is not sensitive, the first address in its words
  or read text. When the card opens the way back, the way-back row is not shown again; when the way back is an app, its row
  stays under the card.
- **A voice note and a document** use the facts table as it is (D428): their transcript and their file are already said there
  and in the way back.
- **Sensitive notes, decided.** A sensitive call or stay shows its own details, as it did before on both pages (they are what it
  is, as a sensitive note's text is shown on its own page, D411), but nothing from other notes: no count of the place's stays.
  A sensitive picture is cut the same way and its read text is shown as before.
- **A sensitive note never offers a web address read off a screen to another app** (after review). A screenshot's way back is
  not something the person kept: `Origins.fromScreen` reads the first address out of the picture's text and stores it as a web
  way back (how = SCREEN), and an older note gets one the same way from a screenshot's text (how = BACKFILL). On a sign-in or a
  bank's screen that address may carry a token. So on a sensitive note such an address is never one tap from another app: no
  "Web addresses in the picture" rows, no link card (even when the person made it a Link), and no "Open where it came from"
  row. The person still reads it in "Text read from the picture". One rule decides it everywhere, `OriginRules.offerable(item,
  origin)` (with `readOffScreen`): the link card, the way-back row and the picture's address rows all go through it. The capture
  page shows no way back, so there is nothing to route there. A way back a source said (a page shared from the browser) is still
  offered on a sensitive note; a sensitive link is a card only of such a way back, never of an address from its words. The data
  is unchanged: the address is still kept and exported (D426), only not offered, so the rule can change without a migration. A
  call or a stay never has a card, a web address row or a way back (D142). This tightens D426, which offered a sensitive
  screenshot's read address in its way-back row.
- **Opening** a web address hands the app for links its scheme in lower case (`Uri.normalizeScheme`): `isWeb` takes
  "HTTPS://", but an app's intent filter matches the scheme as written.
- **The look** is NoteTokens: `PictureMaxHeight` 240 dp, `PictureMinHeight` 160 dp (the old fixed value), and `alert` (the
  theme's error colour) for a missed call; the facts table takes the heading it is given; `AttachmentPicture` (ui/common) takes
  an alignment (Center as before) so the cut picture shows its top. No new permission, no network, no background work, and no
  AI from these blocks; the manifest is unchanged.
Pictures: new `note-call-*`, `note-call-missed-*`, `note-picture-*`, `note-picture-links-*` (phone) and `note-stay-*`;
`note-origin-web-*` (now a card) and `note-*` redrawn. Tests: `NoteFactsTest` (a call's rows and their order, missed marked
with no length, the number only with a name, a stay's rows, the count only for a named place, more than none and not
sensitive, a sensitive call or stay as the same rows bar the count), `NoteTypesTest` (each table and its heading, the capture
page's lines not said again, a missed call, the count, an unnamed place, a sensitive stay, the cut picture and the tap both
ways, the addresses opened as a web origin read from the screen, each once, at most five, only http and https, none for a
sensitive picture, not the way back again; the card, its tap, no second way-back row, from the words, not for a sensitive note's
words, not for another type, an address Engram does not open or a way back it cannot reach, and never for a call),
`OriginRulesTest` (`webAddresses`; `offerable`: a sensitive note offers no address read off a screen, when read or worked out
later from a screenshot, and still offers what a source said or a share's address; a note that is not sensitive offers all),
`NoteTypesTest` again (a sensitive screenshot whose way back was read off it, with a second address, as a screenshot or a Link:
no address row, no card, no way-back row, nothing opened, its text still readable; the same note not sensitive offers all of
it), `OriginAccessTest` (the scheme in lower case), `CallStayCardTest` (the capture page still shows a call's and a stay's whole
card) and `LocalSourcesTest` (`visitsAt`: a place's stays, another place's not, archived and deleted ones not counted, nothing
written).

**D433. Places cost almost nothing by default, and GPS now and then is one short try at a time.** Found on the owner's phone,
2026-12-21: Android's battery page showed Engram at 233 mAh in the background for 29 seconds of background CPU, with Android's
warning "Frequently checks your location". So little CPU cannot spend that much: the power is the location receiver's. Engram held
two location requests (D141), both by `PendingIntent` to `PlaceFixReceiver`:
- **GPS now and then** (off by default): a standing `GPS_PROVIDER` request every 15 minutes after a 100 m move. The minimum distance
  does not keep the receiver off: Android applies it to the fixes it hands over, and starts the GPS at every interval whether the
  phone moved or not. With an interval of a minute or more the GPS searches for up to about a minute when no fix comes (indoors,
  which is where a stay mostly is), then sleeps until the next interval; Android's background location limits stretch a background
  app's interval to about 30 minutes. That is 48 to 96 searches a day of up to a minute each, plus the satellite help data the phone
  may download at each start: of the order of the drain shown. The screen's "little while you stay" was wrong.
- **The passive request** (always, while Places is on): at most one fix a minute after a 30 m move. It turns on no receiver, but each
  fix wakes Engram (often starting its process) to seal and write it; with an app that asks for location all the time (navigation, a
  fitness app) that is up to 60 wakes an hour, and Android counts these background deliveries towards its warning.
The report does not say whether GPS now and then was on; if it was off, the passive request is all that is left. Both change; the
power itself cannot be measured here, so this is the low-power design by construction, and the owner checks the battery page again.
- **Passive:** at most one fix in 5 minutes (`PASSIVE_INTERVAL_MS`), still after a 30 m move. A stay lasts at least 10 minutes and
  a silence already means "did not move" (`StayConfig`), so stays are found as before; a drive gives fewer points, which no stay needs.
- **GPS now and then, Android 12 and newer:** no standing request. A **try** is one `LocationRequest` on `GPS_PROVIDER` with
  `setMaxUpdates(1)` and `setDurationMillis(60 s)`, to the same `PendingIntent`: it ends by itself at the first fix or after a
  minute, whatever happens to Engram's process, with no alarm and no wake lock of Engram's. A try begins (`shouldTryGps`) only when
  a fix would tell something (`needsFix`: the newest fix is missing, older than 30 minutes or rougher than 100 m), at most every 30
  minutes and 12 times a UTC day, and only while GPS now and then holds (on, not paused, precise location, all-the-time access). The
  moments: Engram comes to the front or the memory opens (`refreshLocal` reads Android's last fix, `takeLastKnown`), Places is
  switched on, or a rough fix from another app arrives (a cell tower's guess: the person is somewhere Engram cannot place yet). At
  most 12 minutes of GPS a day, usually much less; before, up to 96. The time of the last try and the day's count are kept in
  Engram's preferences: times and a number, never where. `arm` removes anything else under the GPS `PendingIntent` unless a try
  began less than a minute ago, so the standing request of an older Engram goes at the first unlock, return to Engram or boot.
- **Android 8 to 11** cannot end a request by itself after a minute without an alarm, so GPS now and then stays a standing request
  there, but once an hour (`GPS_HOURLY_MS`, was 15 minutes); Android's GPS gives up a search without a fix after about a minute.
  The screen says which of the two the phone does (`gpsHourly`, `places_gps_body`, `places_gps_body_hourly`).
- **Not done:** `NETWORK_PROVIDER` (Wi-Fi and cell, far cheaper than GPS) stays out. D141 and D147 promise it never, because it may
  send nearby cell towers and Wi-Fi networks to a location server; using it is the owner's decision, not a battery fix. No fused
  provider, no Play services. No quality hint on the requests: it is meant for the fused provider, and the GPS's own low-power mode
  is a system-only setting, so it would promise a saving it does not bring. `getCurrentLocation` is not used: its answer goes to a
  callback inside Engram's process, which a background broadcast cannot keep alive for the minute a fix can take; a request with one
  update and a duration reaches the receiver however long the fix takes.
- **REQUEST_IGNORE_BATTERY_OPTIMIZATIONS stays (D121)**, and the manifest is unchanged. It grants nothing until the person says yes,
  and no request of Engram's runs more often because of it; every location request is bounded above whatever the battery setting.
  Without it, phones that stop background apps stop the screenshot job and the notification listener, and nothing is kept while the
  person thinks it is. If the battery page still shows a lot after this build, setting Engram back to "Optimised" in Android's
  battery settings is the next thing to try, and would say whether the exemption is part of it.
No new permission, no `INTERNET`, no schema change; the fix buffer and the detector are unchanged. Tests: `PlacesRequestsTest`
(which requests for off, no access, a timed pause, "until I resume", GPS off and on, on Android 8, 11, 12 and 16; the throttle;
when a fix is needed; that a try needs GPS now and then and a need; 30 minutes between tries, a clock set back; 12 a day and a new
day; how long a try runs; what the screen says below and from Android 12; the standing interval, once an hour and only below
Android 12, `standingGpsMs`) and `PlacesPowerTest` (Robolectric's `LocationManager`, from the review: the passive request's shortest
interval is 5 minutes; a try is one GPS fix with a one-minute duration and is written down; a fresh precise fix begins none; GPS off
or no precise location begins none; 50 rough fixes, 20 unlocks over an old fix and 20 receiver deliveries of a rough fix begin
exactly one; 11 tries allow a twelfth, 12 none; `arm` keeps a try that began just now and removes one 61 seconds old, and removes
GPS when it is switched off; and after every test, no network or fused request). `arm` reads the last try under the try's lock, so
a try requested on the receiver's thread but not yet written down is not removed as a leftover. Known limit below Android 12: the
hourly request is made again with every `arm` (as the 15-minute one was), and Android may start a search again when it is; the
owner's phone (Android 12+) makes no standing request at all.

**D434. Usability, part 1: plain words, a card when access is refused, and one "More".** Owner priority, 2026-12-21 (ahead of
step 6), in the part that carries no security trade-off. Copy and Settings layout only: no permission, manifest, schema, crypto or
wire change, and no code symbol renamed.
- **Plain words.** The English strings no longer use the words of the code. "Capture" is a note; "vault" is your whole memory (the
  phrase typed to delete it is now "delete memory"); "transcript" and "transcribe" are "what was said" and "write it out"; "audit
  log" is the activity log; "on-device model" and "cloud model" are Atom's AI on this phone and online AI; "package" is the app ID;
  "Cosmos Link" is "other apps"; "originals" are old pictures and recordings; "text-reading models" are reading files. Sources is
  called "What Engram keeps", and the paths in the strings follow ("Settings, More, AI and reading"). Lists that were only "nothing
  yet" now say what to do or what will show up there. `PlainWordsTest` keeps out the code's words from every English string. The
  Reading files page itself still names the model files a person downloads (encoder, tokenizer, SHA-256), since those are what the
  publisher's page shows.
- **Permissions only when needed.** Checked, not changed: every runtime permission is already asked when its feature first needs
  it, with Engram's own sentence first (calendar, calls, location and "all the time" when that source is switched on; notifications
  through their settings page; the microphone at its first tap), none batched. The one exception is the first run's photo request
  (D417), which is part of the first run: left as it is. New: **a refusal of Android's dialog that Android would ask again about is
  a small card** ("Calendar is still off", one plain sentence why, "Try again" and "Not now"), for every source and for the
  microphone, instead of a message that only said so. "Try again" asks Android once more; refused for good, the existing card says
  where to allow it. The first run's photo refusal stays a message (`PermissionFlow.refusalAsMessage`) until the first run is redone.
- **One "More".** Settings has five rows: What Engram keeps, Backup, Lock and security, Forget (red) and More. More holds Apps and
  AIs (with who may read the memory and their requests), the Activity log, AI and reading, Calls and places, Old pictures and
  recordings (the retention trial run of D427, moved off Sources), Keep Engram running and About. A request from an app that waits
  for an answer is never hidden there: while one waits, Apps and AIs is also at the top of Settings with how many wait. A page opened
  from More keeps More lit beside it on an unfolded phone. Old saved places still open (pages are saved by name, D223).
Not in this part (waiting for the owner, or coupled to work that waits): screenshots of Engram and "Hide Engram in screenshots",
the first run, the lock and the backup words, the one-time "Allow Atom", and Today with Search and Add. Tests: `PlainWordsTest`,
`DeniedCardTest` (each source's card, Try again and Not now, the all-the-time words), `PermissionFlowTest` (a refusal is a card
with Try again; the first run's, made by `PermissionFlow.firstRunPhotos()`, is not, even after Try again; refused for good is
not), `VoiceHoldTest` (the microphone's card, then refused for good, then allowed records), `MicPromptDialogsTest` (the
microphone's Try again asks once and the card goes; Not now only closes it), `SettingsMoreTest` (five rows, every page reachable,
More opens each of its pages, 2 and 1 waiting requests on top and none when nothing waits, Old pictures counting and then showing
the trial run) and `OriginalsTrialTest` in the new words; screenshots `settings-*`, `settings-more-*`,
`settings-more-retention-*`, `settings-list-waiting-*` and `source-denied-photos-*`. Known limit, a test-harness follow-up: how
`SourceSwitches.publish` routes a refusal (card or message) and how `ShellContent` passes the waiting count are not yet covered by
a test (their mutants survive); that needs an `AppController` test harness, which is blocked by AndroidKeyStore under Robolectric.
The routing itself rests on `PermissionFlow.refusalCard`, which is covered.

**D435. Easy by default: screenshots of Engram are allowed, and only the backup words are never captured.** Owner decision,
2026-12-22 ("easy by default"; first of two parts, the app lock follows on its own). Supersedes D100's screenshots of the shown
words and D101's secure approval screens; confirms D261's default.
- **The default stays off.** "Hide Engram in screenshots and recent apps" was already off for a person who never used the switch
  (D261, `AppPrefs.HIDE_DEFAULT`), and deleting the memory already put it back to that default without writing a value. Both are
  kept and now cite this decision; a choice the person made, on or off, is kept.
- **The backup words are never captured, whatever the switch says** (`secureFor(hide, wordsShown, typingWords) = hide ||
  wordsShown || typingWords`). The window is secure while the Backup screen shows the words (before, D100 lifted `FLAG_SECURE`
  then, so people could screenshot them) and, as before, while any field where they or the export phrase are typed is on screen
  (restore, recovery, the 0.1.0 words, the export phrase). The Backup screen now says screenshots of the words are blocked and
  offers writing them down or Copy. This is the owner's own answer, 2026-12-22: "block screenshots of the recovery words, with easy
  Copy", which supersedes D100's screenshots of the shown words; Copy puts them on the clipboard marked sensitive and clears it after
  a minute (D100). The minute is measured while the process lives: when Engram is in the background at the end of it, Android
  does not say whose clip is on the clipboard, so Engram clears it at its next focus if it is still Engram's; a process that is
  killed within the minute leaves the clip to Android's own clipboard expiry. The window is secure from the moment the words are
  being read after the check (the Backup page's Loading state), so no frame of them is drawn before the flag is set. The screenshot watcher still skips screenshots taken while the words were shown, in case a phone
  ignores the flag, and the recents picture stays blank (Android 13+ also `setRecentsScreenshotEnabled(false)`).
- **The approval of another app follows the switch.** `LinkApprovalActivity` set `FLAG_SECURE` always; it shows no memory and no
  words, so it now follows the switch live, like the quick note (`secureWhileHiding`). So does the confirmation of a waiting
  request in Apps and AIs (its dialog inherits the window's flag instead of forcing it). What protects them from the asking app is
  unchanged and does not depend on the switch: touches are ignored while another window covers them, overlay windows are hidden on
  Android 12+, and the caller is the one Android names. Recording the screen needs the person's consent in Android's own dialog.
- **The switch still hides everything else, app-wide and live**, for anyone who wants the old behaviour.
No permission, manifest, schema, crypto, lock, first-run or key change. Tests: `ScreenSecurityTest` (the default allows
screenshots; the words shown or typed are secure with the switch off and on; the switch hides everything else and is kept; a
window without words follows the switch live and starts secure when it is on; the main window's rule, `MainWindowSecurity`, on a
real window: secure while the words are shown or typed with the switch off, set inside the call that shows them (before the
next frame), not lifted on pause before the recents picture; which
window uses which rule, read from the code, since the activities need the Keystore to start under Robolectric: MainActivity hands
everything to `MainWindowSecurity`, no file but HardenedWindow and ScreenSecurity forces the flag on and none forces it off),
`BackupWordsWindowTest` (the Backup page tells the window from Loading, while shown, and lets go on hide and when the page goes),
`SensitiveClipCopyTest` (on Robolectric's clipboard: marked sensitive, cleared after exactly a minute, a clip copied since left
alone, in the background the clear waits for the next focus) and `LinkApprovalInstrumentedTest.screenshotsFollowTheSwitch`
(on a phone). docs/threat-model.md ("Backup words", "Screens") is updated.

**D436. Easy by default, part 2: opening Engram asks nothing unless the person turns "Ask to unlock Engram" on.** Owner decision,
2026-12-22: "Yes, easy by default." A switch on Lock and security, off by default: "Your memory is always encrypted. Turn this on to
also ask for your fingerprint or PIN each time you open Engram." It applies to a person who never used it, existing installs
included (as D261 did for screenshots).
- **Only the open gate.** Off, the lock screen opens the memory by itself, with no prompt (`lockStart` gives `OPEN`); "Unlock"
  after a failure does the same. On, it asks as before (biometric or the screen lock; with no screen lock at all, D20's "Continue
  without a lock check"). Nothing else reads it: the vault, `KeystoreWrapper`, the backup words and the lock timing do not.
- **Encryption at rest is the same.** The master key is still wrapped by the Keystore key `engram.wrap.v1` (StrongBox or the TEE)
  in `mk.ks` and by the backup words in `mk.rec`; the words are sealed in `words.sealed`; the database, files and inbox are
  encrypted. No key or passphrase is added or removed anywhere: the Keystore key never required the person's check, so the prompt
  was always Engram's own gate.
- **Engram still locks.** After it is left (1 minute by default), when the screen turns off and when Android trims it, the keys
  leave memory and the database closes, as before; with the switch off, opening again simply asks nothing. Background reading,
  automatic backups made while locked and Link approvals keep working as they did.
- **The fresh checks stay.** Showing the backup words, an export and a restore still need a check of the screen lock, whatever
  the switch says; the approval of another app still asks for it while Engram is locked. Turning the switch off asks for the same
  check first (a person holding the open app cannot take the gate away for later); turning it on needs nothing, and only a check
  that succeeded turns it off (backing out or a failure leaves it on).
- **Changes that outlive a borrow ask "Confirm it's you" unless this opening was checked** (`OwnerGate`). Before this decision three
  changes sat behind the open prompt only; with no prompt, anyone holding the phone could make them, and the access would last
  after the phone is handed back: Allow on another app's approval (lasting read access, sensitive notes included), turning a
  refused app back on in Apps and AIs, and "Let Atom use online AI". Each now asks for the screen lock first, as an export does
  (`checkOwner`; with no screen lock at all it goes on, D20), unless the memory open now was opened through a check: the prompt's
  yes, or "continue" on a phone with no screen lock (`CheckedSession`, kept for that one session and gone at lock). So with the
  switch on nothing asks twice, nor does Allow when the approval screen itself just unlocked Engram with the screen lock. What the
  switch says now does not count: turning it on needs no check, so a borrower of an Engram opened without one, who turns it on,
  is still asked for each of the three. Recovering with the backup words is not counted as a check either (one more prompt).
  Taking access away (an app off, online AI off) never asks. A screen makes one prompt, shared by its gate and its own use (the
  approval screen's unlock): Android's biometric prompt answers only the last one made in an activity, so a second one would
  take the unlock's answer. A change that waits for a prompt when the activity is recreated is dropped, not made. Other changes made in the open app (deleting the memory, Forget,
  confirming a waiting request) are as before: they take something away rather than give lasting access.
- "Lock now" shows only while the switch is on: with it off, the memory would open again at once.
No permission, manifest, schema, crypto or first-run change; the first run still sets up no lock and no passphrase. Existing
installs lose the open prompt on upgrade unless the person turns the switch on. Tests: `LockModelTest` (off opens the memory
without a prompt, once per lock; on shows the prompt once and opens nothing by itself; no screen lock waits for the tap; a lost key
still leads to the backup words), `OwnerGateTest` (asked only when not covered; only a successful check lets a change through, never
a cancel or a failure, not even later; taking access away never asks; the default counts only a checked opening of the session
open now; the router sends each answer of the one prompt where it belongs), `GatedAuthTest` (on a real activity: a gated change is
made only when the screen lock's confirmation says yes; the screen's own use gets its own answers), the borrower's sequence in
`LockModelTest` (opened without a check, the switch turned on: the three still ask; a checked opening covers that session only), `OpenGateTest` (the rules, and, read from the code, which
files read the switch, that the backup words, export, restore and the locked approval keep their checks, and that the three
grants go through the gate and nowhere else), `LockSettingsStoreTest` (the switch is written and read back at the next start),
`AskToUnlockTest` (off by default; on needs nothing; off needs the check with a screen lock and goes on without one; Lock now only
while on), `VaultInstrumentedTest.withAskToUnlockOffTheMemoryIsEncryptedAndStillLocks` (on a phone), and `LockTimingTest`
unchanged (locking after Engram is left); screenshots `settings-security-*` and `settings-security-ask-*`. Not covered by a JVM test
yet: LinkApprovalActivity's own wiring (`checkedHere`, marking its unlock as checked) and which screens use the default, since the
activities need the whole app; the code-reading test pins them.


**D437. Step 6's contract is written before it is built: the memory and worker calls between Engram and Atom.** Owner
decision, 2026-12-22. Engram is the memory and the one dashboard: it plans the day and sends the nudges, and Atom does the task
when the person answers. Atom's skills stay in Atom, with a copy in Engram so a new phone can restore them. Only raw
screenshots, screen recordings and videos expire (after 3 or 6 months); memory and context are kept for years. The method
names were agreed with Atom's side. This decision records the exact shapes in a new addendum,
[spec/cosmos-link-v1-memory.md](../spec/cosmos-link-v1-memory.md). No app code, no manifest, permission, schema, consent or
crypto change: nothing is built until the build order is confirmed.
- **What Engram will serve to Atom:** `memory.profile`, `memory.remember`, `memory.annotate`, `memory.session`,
  `memory.upcoming`, `memory.patterns`, `memory.changes`, `memory.import`, and `memory.todo.add`, `.list` and `.done`.
  `memory.search` is unchanged except for `include`. **Skills, read-only on Engram's side:** `memory.skill.put`,
  `memory.skills`, `memory.skill.used`. **What Engram asks Atom**, only on the person's tap or just before they see a nudge,
  never by polling: `agent.prepare`, `agent.prepared`, `agent.act`, `agent.status`. `agent.act`'s `id` is the nudge id and
  the idempotency key.
- **The two replies Atom keeps state from are fixed field by field.** `memory.changes` answers `{items, deleted, cursor,
  more, reset?}`. Items are whole records with `type` and `text` always present. `deleted` means "drop from your copy" (also
  superseded, past, rejected, turned sensitive). The cursor is durable, tombstones are kept for 400 days, and `reset` tells
  the caller to drop its copy. `memory.skills` answers `{skills, nextCursor?, total}`. Each record carries every field
  `memory.skill.put` took, plus `partial`, `keptAt`, `lastUsedAt` and `uses`. Pages hold whole records only. For this one
  tool, `content[0].text` is a short summary rather than a second copy, because two copies of a 240 KB skill do not fit one
  message.
- **Shapes shared by both apps:** the Signal (stable id, open `kind`, people, place name, travel details, never a sensitive
  or place signal over the Link), and the sensitive classes `health`, `money`, `identity`, `beliefs`, `intimate`, `location`,
  `legal`. These are never in the profile, changes, upcoming, patterns or to-dos, and never sent to Atom. Search returns
  one only when `include` names it and the person approved that class for that caller.
- **Locked Engram:** reads answer `locked`. Writes from a pinned caller are queued in the sealed inbox (`status:"queued"`),
  as `memory.capture` already is, because Atom writes in the background and Engram locks after a minute.
- **Requirements written into the contract:** nudge actions need the phone unlocked (`setAuthenticationRequired(true)` on
  API 31 and later; before that, Engram's own check) and the lock screen shows only "A reminder from Engram"; inferred facts
  wait for the person or for 3 days of evidence; no secret is kept (codes, passwords, card, bank, CVV and identity numbers);
  everything is in the encrypted backup; a one-time import on day one; nudge fatigue (5 ignored in a row sends a kind to a
  weekly summary, at most 4 a day, meetings, travel and the person's own reminders not counted); no circles between the apps;
  captured text only in `signal` and `draft`, never in `instruction`; stable nudge ids where the first answer wins; one-step
  setup; long material cut into chunks of about 20 000 characters for `ai.generate` (Atom's limits: 50 items, 120 000
  characters in, 8 000 out, 60 s).
- **Checked against Atom's code** (`namanwtf/atom` `dd888b1`), read-only. Section 9 of the addendum lists what Atom does
  differently today: no `reset` handling, only the first page of `memory.skills`, `agent.act` not idempotent, no
  `retryAfterMs`, `-32602` for an unknown tool (Engram does the same today; both move to `-32601`), and no `workId` on
  `memory.session`.
- **Not decided here; each needs the owner's approval when it is built:** the stores for facts, to-dos, sessions, skill
  copies and nudges (a schema change); the new `skills` class and its pin for Atom, and per-class approval for `include`
  (consent changes); `POST_NOTIFICATIONS` for nudges, and `WRITE_CALENDAR` if the calendar is ever written (manifest changes;
  the latter also replaces D28). Calls and places stay on the phone (D142).

**D438. A tool Engram does not offer is `-32601` `unknown_tool`, not `-32602`.** Standalone, ahead of step 6's build order
(D437). Atom's current build waits 6 hours before it asks again only when a tool answers `-32601`, so against Engram's old
`-32602` "unknown tool" it asked for `memory.remember`, `memory.import`, `memory.changes` and the skill copies again on every
save and every refresh: a bind and a call each time, for nothing.
- `LinkHandler` checks the tool name against `TOOL_NAMES` (exactly what `tools/list` lists) before it looks at the lock or the
  grants, and answers an unknown name with `-32601`, `error.data` `{"v":1,"name":"unknown_tool"}`. Before the lock, because a
  locked Engram offers the same tools and Atom writes in the background while Engram is usually locked; before the grants,
  because `tools/list` already tells anyone the names, so an app that may read nothing learns nothing more.
- Everything else stays `-32602 invalid_params`: a tool Engram serves called with bad arguments (a missing id, a query over
  1 000 characters, an empty capture, a forged cursor), and a `tools/call` with no tool name. An unknown method stays
  `-32601 method_not_found`.
- The addendum's section 1 also says what Atom asked: `retryAfterMs` is in milliseconds, and Engram sends at most 900 000 (15
  minutes), the value a caller assumes when it is absent.
Link protocol logic only: no manifest, permission, schema, consent or crypto change. Tests: `LinkTest.protocolErrors` (an
unknown tool is `-32601`, `memory.get` with no id stays `-32602`) and
`LinkTest.anUnknownToolIsNotOfferedAndBadArgumentsStayInvalidParams` (the wire's `data.name`, through the raw JSON and through
the sample client; an app with no grant gets the same; three served tools with bad arguments and a missing name stay
`-32602 invalid_params`; `TOOL_NAMES` equals `tools/list` and none of its names is unknown; while locked, an unknown tool is
still `-32601` and a served one is `-32001`).

**D439. What Engram knows about the person: the facts store, `memory.remember` and `memory.profile`.** The first slice of
step 6 (D437), built to spec/cosmos-link-v1-memory.md sections 2.1, 2.6, 3.1, 3.2 and requirements 6.2 to 6.4. **The owner
approved the new encrypted stores of step 6** (D437 listed them among the changes the owner approves when they are built).
- **Schema 15** adds two tables to the same encrypted database as the notes (the same SQLCipher file, the same key: nothing in
  the key chain changes). `facts` holds one line each: `type` (`fact`, `pref`, `lesson`), `text` (1 to 300 characters, cleaned),
  `norm` (how two facts are compared: cleaned, NFKC, lower case), `about`, `valid_from`, `valid_to`, `superseded_by`, `origin`
  (`user`, `extracted`, `inferred`), `confidence`, `gated`, `seen_days` (the local days a guess was said, at most 3), `source`,
  `author` (the spec's `from`, a word SQL keeps for itself: the calling app's pinned name, else its package), `note_id`,
  `sensitive` (one of the seven classes of 2.6 or null), `in_profile`, `pinned` and two times. `fact_rejections` keeps the
  SHA-256 of `norm` for each text the person marked "Not true", never its words.
- **`memory.remember`** (class `memory.write`). The text, `about` and `source` are cleaned (invisible characters removed,
  white space collapsed) and checked first: a secret is `refused` / `secret` and nothing is kept (6.3, below); a text marked
  "Not true" before is `refused` / `rejected`. Then:
  - **The same fact once.** A fact not yet ended with the same `type` and `norm` is the one answered, with `duplicate:true`.
    A gated guess counts as the same fact here (the spec's "current" leaves it out), so the days it is said again are counted.
  - **Guesses wait** (6.2). `origin:"inferred"` is stored `gated`. The same guess said on a third different local day, or the
    same text sent as `user` or `extracted`, or the person's Confirm (`Facts.confirm`, for the page of a later slice) ungates it.
    A gated fact closes nothing and is in no profile.
  - **Replaced, never deleted.** Each id in `supersedes` (one id, or up to 10) that names a fact that is current, not gated and
    has no sensitive class gets `valid_to` = the new fact's `validFrom` (never before its own start) and `superseded_by`. Only
    a caller that may read facts (`memory.read.personal`) closes any: an app that may only write cannot close what it cannot
    see. And a reader sees the profile, not every fact: it may close a fact or preference the person leaves in the profile, or
    anything it wrote itself (its own lessons, its own lines the person took out of the profile), never another app's lesson
    or a line the person took out (the review: ids are long and random, but an id is not a permission). `superseded` lists
    exactly what was closed. Nothing a caller sends deletes a fact; Not true (the person's) does.
  - **The class only goes up.** Engram's own words for the seven classes (`FactRules.sensitiveClass`, on the text and the
    `about`, English and Hindi, with the Latin keyword edges of D410 and on a folded copy) decide first; the caller's
    `sensitive` counts only where Engram's give none; a fact said again keeps its class or takes one, never loses it.
  - A field of the wrong type, an unknown `type`, `origin` or class, a time that is not a non-negative number, `validTo` before
    `validFrom` (or before now, when `validFrom` is left out), a confidence outside 0..1, an id outside the Link's id characters or over 200, or a text over its limit is
    `-32602 invalid_params`; nothing is cut.
  - **Locked**: a pinned caller that may write has the fact checked for a secret, sealed into the inbox as a capture that
    carries the fact (`NewCapture.fact`, the envelope's `fact` header), and answered `{"status":"queued","queuedId":"q_..."}`.
    At the next unlock filing it remembers the fact (the same checks, "Not true" included) instead of keeping a note. A full
    inbox is `-32006 busy` with `retryAfterMs` 900 000. Anyone else is `-32001 locked`.
  - The audit row says what came of it (`stored`, `duplicate`, `gated`, `superseded N`, `refused secret|rejected`, and
    "waited while locked"), never the words.
- **The secret rule** (6.3) is `SecretWords` (codes, passwords and PINs given) plus `FactRules`: a CVV, MPIN or a card's or
  UPI's PIN with its digits, a 13 to 19 digit number that passes the Luhn check (in groups split by spaces, dashes or dots), an
  account number given with its words, an Aadhaar number (three groups of four digits, or twelve together near its name), a
  PAN (`ABCDE1234F`, or in any case near the word "PAN") and a passport number near its name, in either case. Each runs on the text as sent and on its folded copy (full-width letters, invisible characters, look-alikes).
  A postal PIN code, a phone number, "Card ending 1234" and a number that fails the Luhn check stay.
- **`memory.profile`** (class `memory.read.personal`; `-32001` while locked): `{"v":1,"lines":[{"id","text","source",
  "updatedAt"}],"capChars":1200}`. Facts and preferences only, current, not gated, no class, the ones the person leaves in the
  profile (`in_profile`), the ones they pinned first, then the newest. Each text is cut to 200 characters (never inside a
  surrogate pair), and lines are taken while each line's length plus one still fits 1 200; the first that does not ends the
  list. `source` is the fact's `from`. Each read is an audit row with the number of lines; it counts as a read on the
  Privacy screen.
- `tools/list` (and `TOOL_NAMES`, D438) now offers exactly the eight tools built: the six of the base contract,
  `memory.profile` and `memory.remember`. Every other tool of the addendum is still `-32601 unknown_tool`.
- **Backup and forgetting** (6.4). Both tables are in the export, after the others with `since = 15`, so format 2 holds them as
  it held schema 14's table; a file of an earlier schema that holds either is damaged. The restore reads only what the store
  writes: an `f_` id, cleaned text (its `norm` is worked out again from it, so a phone with a newer Unicode never refuses a
  backup over one folded letter), known type, origin and class, a time that does not end before it
  starts, a gate only on a guess, at most 3 days, a note that is in the file, a 64-character hex hash. Forget all empties both
  tables; forgetting a note forgets the facts learned from it (`note_id`).
- Kept for later slices: the "What Engram knows" page (Confirm, Not true, pin, in or out of the profile, on or off per app; the
  store's setters are built and tested), `from = person|engram` for what the person and Engram write, and the per-caller inbox
  share of section 1 (500 writes or 4 MB per caller; today the inbox's own cap of 500 envelopes and 256 MB for all callers together applies, and a full inbox is `busy`).
- Every `-32006 busy` now carries `retryAfterMs`, as section 1 requires: 1 000 for a search or card list still running, 900 000
  for a full inbox or too many requests waiting for the person.
- Two review notes on D438 folded in: tool names are exact (`Memory.Search` is an unknown tool, `-32601`, not a served one with
  bad arguments; `LinkTest` checks three such names), and section 1 of the addendum says which `retryAfterMs` Engram sends.
Schema change (approved by the owner), Link logic, export format 2 at schema 15. No manifest, permission, consent class or crypto
change; INTERNET stays absent. Tests: `FactRulesTest`, `FactsTest`, `LinkFactsTest`, `ExportFactsTest`,
`SealedInboxTest.aQueuedFactRoundTripsAndIsRemembered`, and `LinkTest`'s tool list.

**D440. One APK per phone ABI next to the universal one, and the libraries' translations left out.** The release APK was
25 MB, 86 % of it native libraries (ONNX Runtime about 80 %; the models are downloaded, not bundled, and R8 already shrinks the
code). Every phone downloaded both ARM ABIs' libraries and used one.
- `splits.abi` builds `arm64-v8a` and `armeabi-v7a` APKs and keeps the universal APK (`isUniversalApk`) for installing by hand.
  Each holds only the ABIs its build type keeps (D50, D72: release arm64 and armv7, debug also x86_64, in the universal debug
  APK only), with D72's compressed native libraries. Sizes of this build, unsigned: arm64-v8a 14.5 MB, armeabi-v7a 13.2 MB,
  universal 24.8 MB (it was 25.5 MB); debug: arm64 37.7 MB, armv7 36.0 MB, universal 63.6 MB.
- `androidResources.localeFilters = en`: Engram's own text is English only, and the libraries' strings in about 100 other
  languages (0.7 MB) are left out. The default resources stay, so nothing shows untranslated text it did not before.
- The release workflow signs, checks and publishes all three: for each APK the signature against `ENGRAM_CERT_SHA256`, the
  package, version name and code, its native code (exactly its own ABI, both for the universal one), the manifest check and the
  trust-asset check. It names them `engram-<version>-arm64-v8a.apk`, `engram-<version>-armeabi-v7a.apk` and `engram-<version>.apk`,
  fails on a missing, extra or mislabelled one, and puts all three in `SHA256SUMS.txt` and on the release. The guards stay as
  they were: nothing is signed without the expected key, a `-dev` version is never published, and a version that already has a
  release (found by its `engram-<version>.apk`) is not published again. The universal debug APK is the labelled test build.
- All three carry the same version code. Obtainium asks which APK to install unless its APK filter is set (`arm64-v8a`).
The signed publish path runs only on main after a merge, so a pull request's CI cannot exercise it; it was run here on APKs
signed with a throwaway key (all three, one missing, one mislabelled, one extra). No manifest, permission, code or version
change. CI uploads only the universal debug APK as its artifact.

**D441. Other apps' to-dos and sessions: `memory.session` and `memory.todo.add`, `.list` and `.done`, in the one to-do table.**
Step 6's second slice (D437), built to spec/cosmos-link-v1-memory.md sections 2.2, 2.3, 3.4 and 3.10. The owner approved step 6's
new stores (D439); the coordinator chose the shape, recorded here.
- **One to-do table.** A to-do an app sends is a row of `commitments`, the table every to-do of Home's TASKS, the note page and
  the Day page already is, so retention, the backup and every forget treat it as the person's own. No second to-do store. It has
  the new origin `app` (D351's set grows by one), its `author` (the caller as Engram knows it: its pinned name, else its package;
  required for `app`), the `label` it gave (`from`), `remind_at`, and like every commitment now `done_at` and `updated_at`.
  The person's edit makes it theirs (`person`), as for Atom's; its author stays. It is a task as Atom's to-dos are (confidence
  0.7, D395); the rules and Atom's digest never touch it (they only rewrite their own rows).
- **On a note.** Every to-do keeps a note (`item_id`): the one the caller names when it may read it (an item id, or a session's
  `s_` id; else `-32005`, so a caller cannot learn which ids exist), else the caller's own "AI to-dos" note, one per caller,
  made with its first to-do (type AI chat, source `link`, titled with that to-do's label, source key `todos:<author>`).
  Forgetting that note forgets its to-dos; the caller's next to-do makes a new one (a forgotten key does not stop it).
- **A session is an AI chat note** (D425, `type_by` capture: the type comes from how it came in, so `ai` stays reserved):
  the task is its title, the outcome and each `decided` line its words. Each `todo` is a to-do on it with the caller's label,
  each `learned` a lesson (`facts.note_id` = the note), so forgetting the session forgets both. Its key is (author, `workId`),
  or without one (author, end time, task): sent again it is the same note, its words replaced and its untouched open to-dos from
  that caller replaced by the new list. A forgotten session stays forgotten (`refused`, `forgotten`). Engram does not queue an
  Atom digest for an AI chat note an app sent: an AI wrote it, and summing it up again is battery for nothing.
- **Never a secret** (D439's rule) in a to-do's words, label or names: `refused`, `secret`. In a session, a secret in the task or
  outcome refuses it; a line holding one is left out. A to-do the person deleted is not taken again from that caller
  (`refused`, `rejected`), as a fact they marked "Not true" is not. The same open words from the same caller are that to-do.
- **What another app sees** (`memory.todo.list`, `memory.read.personal`): the person's own to-dos, Engram's, Atom's and the apps',
  never one on a sensitive note, a call or a stay (D142), an archived note, nor one whose words give a sensitive class or hold a
  secret. Open first by due (or reminder) then newest; with `open:false` the ticked-off ones after, latest first; signed cursors
  as for search, one list at a time per caller. `memory.todo.done` needs `memory.write` and `memory.read.personal`, ticks a to-do
  the caller may list (as the person's tap: the follow-up card goes at the next refresh), and says `ok` again for one ticked.
- **Locked.** A pinned caller that may write has `memory.session`, `memory.todo.add` and (when it may also read)
  `memory.todo.done` sealed into the inbox and filed at the next unlock, with the classes it could read when it sent them; a
  to-do whose note it may no longer read then goes on its own note, and a tick of a to-do that has gone is refused when filed.
- **Schema 16.** The five columns; the origin triggers allow `app` and refuse one without its author; three triggers keep
  `done_at` and `updated_at` true for every writer (a tick that sets no time gets the tick's, a to-do opened again loses it, a
  change that sets no `updated_at` gets the change's; null means "not changed since written"). Format 2 at schema 16: a
  commitment's record ends with the five fields; every `app` row is exported, open or not; a file of an earlier schema restores
  each commitment without them and refuses an `app` row (docs/export-format.md).
- **Not built here:** posting `remindAt` (with the nudges, which need `POST_NOTIFICATIONS`, a later slice with its own call-out),
  `suggestion` (checked, not kept until nudge fatigue exists), the per-caller inbox share (as D439), and a mark on the to-do row
  for an app's to-do (its note, titled with the app, says where it came from).
- Also: the busy retry constants are named for what they mean (`BUSY_BACKLOG_RETRY_MS` 900000, `BUSY_IN_FLIGHT_RETRY_MS` 1000)
  and the Link handler's `TOOL_NAMES` has its KDoc back (the review of D439).
Schema change (approved by the owner), Link logic, export format 2 at schema 16, four audit actions with their strings. No
manifest, permission or consent class change; INTERNET stays absent. Tests: `LinkTodosTest`, `LinkTodosLinkTest`,
`ExportTodosTest`, and the tool lists of `LinkTest` and `LinkFactsTest`.
**D442. A signed x86_64 APK in each release, for end-to-end tests on emulators only.** Atom's phone tests run on x86_64 emulators,
where an ARM-only Engram cannot load SQLCipher's native library, so its end-to-end Link test could not install a release. Each
release now also has `engram-<version>-x86_64.apk`, signed with the same key and checked the same way. It is not for real phones
(D50 stays: phones are ARM), and the release notes and the README say so.
- **Its own build, so the phone downloads do not change.** Adding `x86_64` to D440's splits would also put the x86_64 libraries
  (more than 10 MB) into the universal APK. Instead the Gradle property `-Pengram.x86_64=true` makes a release build with
  no `abiFilters` (AGP allows them next to a split only with a universal APK) and the split `x86_64` only, no universal APK, in
  its own build directory (`app/build/x86_64`). Its one output is `app-x86_64-release.apk` (16.5 MB unsigned). A normal build is
  unchanged: arm64-v8a, armeabi-v7a and the ARM-only universal APK, the same sizes as before (14,511,656, 13,176,820 and
  24,820,291 bytes unsigned for 0.7.1). The cost is a second minified build in the release workflow (and in CI, unsigned).
- **The release workflow** runs that build in the signing step, right after the phone build, with the same keystore and nothing
  else changed in how the key is handled. The x86_64 APK goes through the same per-APK checks as the others: the signature against
  `ENGRAM_CERT_SHA256`, the package, the version name and code, its native code (exactly `'x86_64'`), the manifest check
  (INTERNET absent) and the trust-asset check. It is named `engram-<version>-x86_64.apk`, the build needs exactly four APKs, and
  `SHA256SUMS.txt` lists all four. The `-dev`, existing-release and draft guards are as they were; a published release is still
  found by its `engram-<version>.apk`.
- **CI** builds the x86_64 APK on every pull request and checks that it is the only APK of its build, holds only x86_64 code,
  passes the manifest and trust-asset checks, and that the phone APKs of the normal build are still there and hold no x86 code.
  Debug builds keep x86_64 in their universal APK for CI's emulators, as before.
- Obtainium users with the `arm64-v8a` filter get the same APK as before; without a filter it now offers four.
The signed path was run here on APKs signed with a throwaway key (all four; the x86_64 or an ARM one missing; an arm64 APK named
x86_64 and the other way round; one extra; one left unsigned), and the publish step's checks with a stub `gh` (four APKs, one
missing, sums over three, a draft, a published release). No manifest, permission, app code or version change.

**D443. Six clarifications to the `agent.*` worker contract (nudges), asked by Atom before it builds its side.** Atom built
each nudge kind (branch `feat/nudge-kinds`, 4.0.39) and found six points section 5 left open. Resolved in
`spec/cosmos-link-v1-memory.md`, adding two optional wire fields and tightening the rest; spec-only, no code or transport
change. Atom builds to the interim where a new field is not yet wired on both sides.
- **One recipient per send.** A `confirmed` `agent.act` carries exactly one person in `signal.people`, and the send is bound
  to that person and to `people[0].app`. Engram emits a separate nudge per person — each with the same `signal.id`, `people`
  cut to the one person, and its own stable id derived with that person's key (6.9) — so it never asks Atom to send to several
  at once; a send that arrives with ≠ 1 person is `failed` ("no single recipient"), never a guess at the first; when the
  person's app is unknown Atom asks before sending (5.3).
- **Send versus read is explicit.** `agent.prepared` gains `action: "send"|"read"`, set by Atom, so Engram never infers it from
  the kind and shows a Send button only for `send` and only when exactly one person is named; an unrecognised `action` is
  `read`. An older Atom uses the interim kind rule (5.2).
- **`retryAt`.** `agent.act` and `agent.status` gain an optional `retryAt` (epoch ms) for an action whose window has not opened
  (a check-in), so Engram re-posts the nudge on time instead of dropping it (5.3, 5.4).
- **The app is part of the approval.** Sending through an app other than the one shown is not approved; Atom asks again (5.3).
- **No "partly done".** Atom answers `done` and names what was skipped, or `cancelled` when nothing was done (5.4).
- **Atom's words are shown verbatim.** `summary`, `draft` and the status `message` are shown to the person word for word,
  attributed to Atom, as untrusted plain text with no markup or links acted on (5.2, 5.4, 6.8).

## 2026-12-25 (Places removed for battery)

**D444. The Places source is removed: Engram reads no location and holds no location permission.** The owner found that Places
cost far more battery than it returned — a standing passive-location subscription plus the boot re-arm kept waking the phone —
and uninstalled over it. Places is the one source that needs a background subscription; every other source is content-triggered
(the screenshot job) or runs only while the app is open (the call log) or on demand (voice, OCR). So the feature goes rather
than the battery cost.
- **No location permission.** `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` and `ACCESS_BACKGROUND_LOCATION` are gone from
  the manifest, so the app cannot request a location fix at all, however any old preference is set. The `PlaceFixReceiver`
  registration and the boot receiver's location re-arm are removed; the boot receiver still re-arms only the screenshot watcher.
- **Not offered.** Places is dropped from `ToggleableSources`, so it appears in no setup, settings or consent screen, and the
  "Calls and places" data page is now a "Call log" page. A health signal can no longer be raised for lost location access.
- **Staged, not yet a full purge.** The inert data-model scaffolding (the `stay`/`places` tables, `CaptureSource.PLACES`,
  `StayDetails`, the stay-detection code in `:core`) is kept for now so that restoring an older backup that holds stays does not
  fail and so the change stays small and low-risk; nothing populates or shows it on a fresh install. A later change removes the
  dead code. `CaptureSource.PLACES` is kept in the enum for exactly this reason, so `CaptureSource.parse("places")` and the
  restore of `place`/`stay` rows still resolve; it is simply never offered or written on a fresh install.
- **Battery, reported.** Before this change the only background drains were this location subscription and the always-bound
  notification listener (both off until the person switched them on). With Places gone, the notification listener is the only
  always-on background component, and it is off by default.

## 2026-12-26 (Life dashboard home)

**D445. A Home dashboard becomes the start screen, with a bottom navigation; nothing it shows runs in the background.** The owner
asked for a home of purposeful cards after finding the bare Memory list (D420) too plain, and — having just uninstalled over
battery (D444) — asked that it stay light. So Home replaces Memory as the start screen, and every card is a plain read of what is
already stored, run only when Home opens: no timer, no polling, no new always-on component, no location. The approved mock-up is
in the session notes; this records how it was built against what the app actually has.
- **Four cards, read on open.** People (faces, most recently noted first, with a gentle nudge naming those who matter but have
  gone quiet), To-dos (the open ones first, with a "from Atom"/"from <app>" tag, D441), Recent (the newest notes, the same list
  the Memory screen shows), and On this day (one earlier-year note from today's calendar day). Each query lives in `:core`
  (`Dashboard`) or reuses an existing one (`newestUnpinned`, `LinkTodos.list`); none writes, and they run only while Home is
  subscribed, so the screen costs nothing while it is off — the point the owner cares about.
- **On this day, in the person's own day.** The match is "same month and day, an earlier year, not sensitive". The caller passes
  the day boundaries and the phone's current UTC offset, so the day is the person's local day and the query is the same on the
  phone and in a test (SQLite's `localtime` follows the machine's zone, which is not the phone's in a test).
- **Quiet people are a read, not a watcher.** "Not noted in a while" is computed at open from the links already stored (noted at
  least three times, last over three weeks ago). There is no background scan and no notification; it is shown, never pushed.
- **Bottom navigation.** Home, Notes (the Memory list, where search lives), People (a new plain list of everyone the notes
  mention) and Add. This brings back a bottom bar that D420 had removed, because the owner approved a design with one; Settings
  stays behind Home's gear. The mock-up's separate "Find" tab is dropped, because Find and Notes would open the same Memory
  screen (its search is always at its top); Add moves off the Memory screen into the shared bar.
- **To-dos: glance and jump, for now.** A to-do row opens its note, where the person ticks it with the existing, tested control
  (the undo snackbar, D202); the Home card's circle is a status mark, not a second tick path. Inline ticking on Home can come
  later.
- **No new permission, no network, no key.** The whole screen is on-device reads of the encrypted store; the manifest is
  unchanged and INTERNET stays absent.

After an independent review, four refinements before merge:
- **Nothing sensitive reaches Home, anywhere.** On this day already left sensitive notes out; now People, the quiet-people nudge
  and "N new today" do too (`sensitivity != 'sensitive'` in the `Dashboard` queries), the same rule the to-dos and related notes
  already follow. So a person mentioned only in a sensitive note never appears on Home, and the nudge and the count never hint at a
  sensitive note's existence or timing.
- **The day match is locale-proof.** "N new today" compares an ASCII `"MM-DD"` against SQLite's `strftime`, so it is built with
  `Locale.ROOT`: a device whose default locale uses non-Latin digits (Arabic, Persian, some Indic) would otherwise format the day
  with localized digits that never match, silently hiding the On this day card.
- **People stays lazy.** The People list draws one row per person as slices of a single card (the same `cardSlice` the Notes list
  uses), so a long list still virtualizes instead of composing every row at once.
- **Add is a plain tap; recording lives on the pill.** The bottom bar's Add opens the capture pill, whose microphone still records
  on a tap or a press-and-hold (D291). The old press-and-hold-the-bar shortcut that opened the pill already recording is dropped
  (its dead plumbing removed), so the capability stays, one tap further in.

**D446. The bars are glass, the suite's translucent look, with a plain-tint fallback so it never costs the battery when it cannot
afford to.** The owner, comparing Home with Atom, asked for "that transparent style of atom." Atom draws its bars as frosted glass:
a tint of the page colour that lets what scrolls under show through, and, where the phone can afford it, a real GPU backdrop blur of
that content. Engram now does the same, so the two apps of the suite read as one. It is built on the same library (Haze, Apache-2.0,
no permissions) with the same numbers as Atom (24 dp radius, no noise, tint and fallback alphas), ported as `ui/common/Glass.kt`.
- **Battery first (D444 is still the rule).** The blur is real backdrop blur that re-renders only when the content behind it moves;
  it is not an always-on effect. It runs only when the phone can afford it — Android 12+, not in battery saver, not a low-RAM phone
  — and turns itself off the moment battery saver comes on, observed live. When it is off, the very same bar is a plain translucent
  tint of the page colour: nothing extra to draw, and the look stays, only without the blur. No new permission; the manifest's zero
  INTERNET is untouched.
- **The genuine system bar underneath.** The bottom navigation stays miuix's own `NavigationBar` (D445); the glass only clears its
  fill and draws the frosted band behind it, so the shape, insets and selected tint are still the system's.
- **The screenshot runtime shows the tint, not the blur.** Robolectric has no GPU, so the goldens show the translucent fallback; the
  frosted blur is a device-only effect. The glass code touches the blur library only when the blur is actually on, so the screenshot
  tests never exercise a GPU path.
- **A switch to turn it off.** Blur is on by default (as in Atom) and already turns off in battery saver; a "Translucent bars" switch
  in Settings ▸ More ▸ Appearance turns the blur off by hand (`AppearanceStore`, `AppPrefs.translucentBlur`). Off, the bars stay the
  plain translucent tint. The on-its-own guards (battery saver, Android 11 or older, low-RAM) still apply over the top.
- **TalkBack reads what the eye reads.** An independent review of the restyle found three screen-reader gaps that the new look had made,
  now closed: a Home person is one button that says the person's name (not just their initial) and fills a 48 dp touch target around the
  42 dp circle; a Home to-do's status dot says "Done" or "To do", since the strike-through and colour are visual only; and the glass
  hairline is one `dp`, not one physical pixel, so it matches the app's other dividers on a hi-DPI screen.

## 2026-12-26 (Atom trusted out of the box)

**D447. Engram ships trusting its sibling Atom by pinning Atom's public signing fingerprint in the committed config.** A person
reported that Engram showed "This copy of Engram cannot check Atom's signature, so it will not use Atom," with every note left
waiting and none summarised. The cause was not a bug but a gap: Engram only uses Atom when Atom's package **and** the SHA-256 of its
signing certificate match a pin built into Engram, and that pin came only from the build-time repository variable `ATOM_CERT_SHA256`.
That variable was empty, so Engram pinned nothing for Atom, [AiClient.verify] returned `UNVERIFIED`, and — because `UNVERIFIED` stops
the whole digest batch (`DigestWork.STOPS_BATCH`) — no note was ever sent. Fail-closed is right; being silently empty is the footgun.
- **The fix: a committed public fingerprint.** `config/cosmos-trust.json` may now carry an app's `cert`, the public SHA-256 of its
  signing certificate (not a secret — anyone can read it from the app's APK, and Atom's own release workflow already hardcodes it).
  The build (`ResolveTrust`) uses the repository variable when it is set and falls back to the committed `cert` when it is empty; an
  app with neither still matches nothing. So the suite trusts its real siblings out of the box, a builder can still override with a
  variable, and the strict package-and-certificate check is unchanged.
- **Atom's fingerprint.** `d2b83bec14ad2b0ee6a01885461a0a9dbd78a4b3d374d292714de863b47a4578`, taken from Atom's release workflow
  (`EXPECTED_CERT_SHA256`, the `Signer #1 certificate SHA-256 digest` that `apksigner` prints), the exact value Engram computes in
  `CallerIdentity`. Only Atom is committed for now; Valence, Orbit and Kaon keep their variable-only pins until their fingerprints are
  added the same way.
- **Reaching the phone.** The pin is baked in at build time, so an installed copy only starts trusting Atom after a new Engram
  release built from this change (a signed update over the existing install, no data lost).

**D448. Atom reads the text in pictures (`ai.read_text`); Engram reads voice itself; media never touches the cloud.** The owner asked
for Engram to read pictures and voice without any model download, URL or configuration, and for the reading to run in the background
like the digest. D360 had already fully specified `ai.read_text`/`ai.transcribe` on the provider side; Atom (the sibling AI provider)
accepted and built `ai.read_text` on an on-device model, so the proposal is accepted (its status points here) and folded into the AI
addendum §2.5 and the base `open(uri)` §3. What this decides:
- **The contract additions.** `ai.info` gains `can` (per-model and top-level: `generate`/`read_text`/`transcribe`) and `accepts`
  grows `image`/`audio`; `ai.read_text` takes a picture by a **one-time capability URI** and returns lines of text on-device only;
  `-32014 unsupported_media` is added. A missing `can` means `generate` only, so older providers are unaffected. `ai.transcribe` is
  specified but offered by no one yet (no offline speech model exists to ship), so Engram transcribes voice itself.
- **The one-time capability URI.** Rather than copy picture bytes across Binder (far over the 256 KB limit, and it is the person's
  data), Engram mints `engram://file/<id>?once=<token>` — 128 random bits, base64url — for one request, for Atom's package and pinned
  certificate, good until the request deadline. `CapabilityTokens` (in-memory, dropped on lock) and `LinkHandler.open(uri)` honour it
  **once**, only from the right app, only until the deadline, only for the named file; anything else behaves as an unknown id, and a
  call or a stay is never served even with a token. The token is the whole grant, so no second consent screen is needed — Engram's
  existing Link approval for Atom covers the read — and the decision of *which* pictures may be read is made before the token is
  minted, not in `open`.
- **On-device only, whatever the cloud switch says.** Engram sends `ai.read_text` with `privacy` `on_device_only` always; the "Let
  Atom use a cloud model" switch governs `ai.generate` text, not a person's own pictures. It uses Atom only when `ai.info.can` lists
  `read_text` on an on-device model, and falls back to its own built-in reader otherwise. Reading runs as a foreground-only
  background job like the digest (no alarms, no wake locks), newest first.
- **Zero setup reverses part of D417's "model import is never a setup step".** The owner wants one tap, no links. Engram has no
  INTERNET permission and can never download a model at runtime, so the only way to "no download" is to **build the models into the
  APK**: Engram's own English reader for pictures and its own Whisper for voice are bundled as assets (fetched and hash-verified at
  CI/release build time, seeded on first run). The APK grows (English reader ~13 MB, Whisper tiny ~43 MB); the owner accepted the
  size for zero setup. The bundling, and the in-app voice recorder → transcribe → summarise → to-dos "meetings" flow, land in later
  slices (tasks #31, #33, #34); this decision is the contract + server-side token enforcement + the Atom caller.

**D449. The English text reader ships in the APK and is seeded on first run, so pictures read with nothing to download (task #31).**
This is the first slice of D448's "zero setup" for pictures.
- **What is bundled:** the Latin set from `models.json` — the PP-OCRv4 detector (`ocr-det-ppocrv4`, ~4.7 MB), the English PP-OCRv5
  recogniser (`ocr-rec-latin-ppocrv4`, ~7.8 MB) and its dictionary (`ocr-dict-latin`, ~1.4 KB), all Apache-2.0. ~12.6 MB, inside every
  phone APK and the x86_64 one. Hindi/Devanagari and any later script are still a hand import (not bundled, to keep the size down).
- **Build time, not run time.** The app has no INTERNET permission and never downloads a model. A Gradle task (`BundleOcrModels`,
  alongside `ResolveTrust`) copies the three files — fetched on CI by `tools/models/fetch.py --only …` from their pinned links and
  cached by `models.json` hash — into the APK's `assets/models/ocr/<id>.<format>`, after checking each file's size and SHA-256 against
  the pin. `-Pengram.requireModels=true` (CI and release) fails the build if a file is missing or off its pin; a local build without
  `-Pengram.ocrModelsDir` just ships without the bundle (a build-time choice, not a runtime one). `tools/ci/check_ocr_assets.py`
  re-checks the shipped APKs carry the pinned bytes, so a packaging regression can never publish a missing or wrong reader.
- **First run.** `BundledSeed.seed` (core) installs each bundled file through the ordinary staged import — the same size-and-hash check
  against the pin, so only the pinned bytes are trusted, and a pinned file needs no confirmation. `EngramApp` runs it off the main
  thread at start, before the usual model clean-up and probe; it is a no-op once installed, or on a build that carries no bundle.
  With the dictionary present, OCR reads **Ready** at once (the class-count check waits for the first run), so pictures read with no
  import and no probe step. The files live in `noBackupFilesDir/models` like an imported model: public, never in a backup, removed by
  "delete the vault", re-seeded on the next start.
- **Both readers, as the owner chose.** When "Use Atom's AI" is on and Atom offers on-device `read_text` (D448), Engram asks Atom;
  otherwise its own bundled reader reads the picture. English works out of the box with neither Atom nor a download.
- A peer session argued Engram should drop its own reader and defer all reading to Atom; the owner's own instruction ("both", one-tap,
  no links) governs, so the bundle stays. Atom's one-tap "Turn on" (its 4.0.46) complements this, it does not replace it.

**D450. The whisper-tiny voice model ships in the APK and is seeded on first run, so voice notes transcribe with no setup (task #33).**
The owner asked for voice too: "engram reads the voice and record, transcribe… but again make model download easier no links or model
configuration is needed." Same mechanism as D449, one model group further.
- **What is bundled:** the four whisper-tiny files from `models.json` — encoder (~10.1 MB), decoder (~30.7 MB), tokenizer (~2.5 MB)
  and generation config (~3.8 KB), ~43 MB, MIT weights. whisper-base (~82 MB, better quality, especially for Hindi) stays a hand
  import for larger phones; whisper-tiny runs in ~2 GB of RAM, so it fits essentially every target phone.
- **Same build + runtime path as D449.** The generalised `BundleModels` Gradle task (now parameterised by a `subdir`) copies the four
  pinned files into `assets/models/speech/<id>.<format>` after a size + SHA-256 check against the pin; `BundledSeed` installs them on
  first run through the same hash-checked staged import (`SpeechModels.TINY_FILES` names them). `EngramApp.seedBundledModels` seeds both
  groups off the main thread and, when the voice model lands, arms any waiting transcription. CI/release fetch the four files alongside
  the reader, and `check_ocr_assets.py` re-checks every shipped APK carries the pinned bytes under `assets/models/speech/`.
- **Size.** The per-ABI split (D440) was for a lean download; the bundled models reverse part of that — every phone APK now carries all
  the model assets (reader ~12.6 MB + voice ~43 MB ≈ 56 MB on top of the code), the explicit price the owner accepted for zero setup.
  Keeping only tiny (not base) in the bundle holds that price down while still giving transcription out of the box.
- The whole Whisper transcription pipeline (`VoiceTranscription`, `SpeechModels`, `LogMel`) already existed and only needed a model
  present; this decision removes the import step, it does not add transcription. The meetings flow (record → transcribe → summarise →
  to-dos) is task #34, still to build.

**D451. A meeting is its own note kind, recorded like a voice note; the write-up and to-dos come from the existing Atom digest (task #34).**
The owner asked for meetings: "engram reads the voice and record, transcribe, summerise and create todo from meetings… again make model
download easier no links." The processing half already exists and is generic, so a meeting reuses it rather than growing a parallel stack.
- **The kind.** `ItemKind.MEETING` ("meeting"). It is *not* local-only, so Atom may read and summarise it, and it carries an `"audio"`
  attachment, so the whole voice chain fires for it unchanged: the store queues a `transcribe` job off the audio attachment (not off
  `kind == VOICE`), `setTranscript` writes the transcript into `items.text`, and `DigestWork.mayQueue` then picks it up and asks Atom for
  `Title:` / `Summary:` / up to five `To-do:` lines — the write-up into the `digests` table and the to-dos into `commitments` (origin
  `atom`). The item screen already renders the player + transcript (`VoiceSection`, chosen by the audio attachment), the summary
  (`SummarySection`) and the to-dos (`TodoSection`). `Forgetter` deletes all of it generically. So no new store, AI, or forget code.
- **The recorder.** The meeting recorder is the voice recorder with two parameters: `kind = MEETING` and a larger cap,
  `VoiceFormat.MEETING_MAX_SAMPLES` (30 minutes). It shares `VoiceNotes` (the sealed-inbox save that works while locked, the OOM
  handling, the one-time mic consent under `CaptureSource.VOICE`) through a second app-scoped instance on `AppController`. Entry is a
  "Record a meeting" chip on the capture pill; `MeetingScreen` is a calm dialog with Start / Stop & save / Discard and an elapsed clock.
  The mic permission answer is routed to whichever recorder asked (`micFor` in `MainActivity`).
- **Why 30 minutes, not hours (for now).** The recorder still holds the samples in memory until stop, and the transcriber decodes the
  whole WAV in memory (`readAttachment` → `Wav.decode`), so an hours-long meeting would need *both* a recorder that streams PCM to sealed
  disk *and* a transcriber that reads in windows. That is a real subsystem, deferred to a follow-up; 30 minutes stays memory-safe on a
  modest phone and fails gracefully ("no memory") past it. The cap is a constant, not an architectural ceiling — lifting it is the
  streaming step, not a bigger number.
- **Privacy.** No background recording: the microphone is open only while the meeting screen is on, exactly as a voice note. Leaving the
  screen (or the screen timing out) stops and keeps what was said. Still no internet; the summary is Atom on-device only.

**D452. The background picture-reading run asks Atom first too, not only "Read text now" (task #30).**
The owner's instruction was "only atom offline model can read it when you ask that too in background." On-demand "Read text now" already tried
Atom first (D448), but the background OCR job (`OcrRunner.runPending`, from `OcrJobService`) read every queued screenshot with Engram's own
bundled model only. Now each queued picture goes through `readOne`: when "Use Atom's AI" is on, `AtomReader.readItem` reads it first,
on-device only (`ai.read_text` is always `on_device_only`, and it skips sensitive / local-only / archived items), and a null answer falls
back to Engram's bundled model — the same precedence as the on-demand path. Atom is asked outside the OCR model lock; only the local
fallback holds it. With the AI switch off the path is byte-for-byte the old local read (no `runBlocking`, no IPC). Still no internet.
The background run threads its stop check into `AtomReader.readItem`, which tests it before each picture and breaks out with `Locked` (job
left queued) so a run that must give way — the person asked for a transcription, or the job was stopped — is honoured within one picture
rather than only between items. A single Atom read is a remote call bounded only by its 30 s deadline, so one picture is the smallest window.
*Known follow-up (not blocking):* the background path opens one Atom binding per item (`AiClient.batch` binds, `initialize`s and unbinds each
call). For a large one-time backlog that is N binds where one run could amortise them (D390). The per-picture inference dominates that
handshake, so this is an efficiency refinement, held for a dedicated change that can weigh how long to hold Atom bound against give-way.

**D453. The person can link one note to another, and a note shows its backlinks (task #27, step 5 "links back").**
Engram already relates notes through shared people/places/projects ("Appears in" / "Related notes", D430), but there was no way to link
two notes *directly* — the deliberate "this note is about that one" connection. We add it as a **user-made** link, not auto-detected: a
`[[wiki]]`-style or fuzzy-title detector would guess, and a memory app's value is that it does not put words in the person's mouth. A
deliberate link is predictable and never wrong.
- **Storage reuses the generic `links` table — no new table, no migration.** A link is one row `src(item) --links_to--> dst(item)`,
  `how = user:link`, `user_state = confirmed`, `confidence = 1`. The table's existing `UNIQUE(src,rel,dst)` dedupes, and `links_dst`
  already indexes the backlink lookup. Reusing the table also keeps the export schema guard and the Link model unchanged. `Graph` gains
  `linkNotes` / `unlinkNotes` / `outLinks` / `backlinks`.
- **Directional.** A links_to B puts B under "Links" on A and A under "Backlinks" on B, with nothing to do on B's side — backlinks are
  automatic. Re-analysis of the text never cuts a user link (the extractor only rewrites its own `extractor:%` rows). Re-linking a link
  that was somehow rejected restores it rather than adding a second row.
- **Eligibility.** Any two distinct notes, except a call or a stay (local-only, never linked, D142) and a missing note. A sensitive note
  *can* be linked, because the person chose it deliberately (unlike the auto "Related notes", which never offers a sensitive note beside
  another); the whole note screen is already behind the app lock. Archived notes drop out of both lists.
- **Forget cleans both ways.** `Forgetter` now also deletes inbound `item→item` links when a note is forgotten, so a forgotten note leaves
  no dangling backlink on the notes that pointed at it.
- **No Cosmos Link change.** Links stay internal; the shared contract exposes no relations field and is untouched (would be an additive,
  `v`-stays-1, peer-agreed change if ever wanted).

**D453a. The note-screen UI for note links (task #27, the UI half of D453).**
The store layer landed first (D453, PR #109); this is the screen.
- **Two blocks under "Related notes".** "Links" lists the notes this one points at, newest first, each row opening the linked note with
  a ✕ to remove the link (removes the link only — nothing is forgotten). "Linked from" lists the notes that point here, read-only, each
  opening that note. Both hide when empty, so a note with no links looks exactly as before.
- **"Link a note" action pill** sits with Pin/Share, shown for every note except a call or a stay (which are never linkable). It opens a
  **picker**: a search box over the memory (the most recent notes when the box is empty), narrowed as the person types; a tap links that
  note and closes. The picker reuses `SearchEngine` with `shareableOnly` (so calls, stays and archived notes never appear) and also drops
  the note itself and any it already links to. A sensitive note *can* be picked (the whole screen is behind the app lock).
- **`ItemModel` wiring.** `detail()` now carries `noteLinks` / `backlinks` from `Graph.outLinks` / `backlinks` (store order, archived
  already excluded); link/unlink go through `change{}` like the other note mutations; `linkCandidates` runs the picker's search off the UI
  thread via `c.attempt`. The generic entity "Appears in" list is filtered to `dstType == "entity"`, so the new `links_to` rows never leak
  into it (and `rejectLink` only ever sees entity links).

**D454. Home shows a "Today" card of the day's calendar events — the first slice of U2 "Today with nudges" (task #22, epic #13).**
U2 is "Engram plans the day and sends the nudges" (D-note of 2026-12-22). The day plan and the nudges are different in cost and risk, so
they ship as separate slices. This first slice is the **local day plan only**: a "Today" card at the top of Home listing today's calendar
events, earliest first, each row opening its note, with the start time (or "All day") on the right. It is deliberately small and safe.
- **No new permission, no network, no background.** It reads events Engram has *already* synced from the calendar (D28: `event` items,
  `due_at` = start), through a new read-only `MemoryStore.eventsBetween(from, until, limit)` called once when Home opens — the same
  read-on-open, no-timer model as the rest of Home (D445). Nothing new is captured and `READ_CALENDAR` is already granted for the sync.
- **The window is the whole local day** (`[startOfToday, endOfToday)`, worked out in the phone's zone by `HomeModel`, so the store stays
  zone-free), so the card is a steady "today's schedule", not a shrinking "what's left". Active, non-sensitive events only — the same
  sensitivity rule every Home card follows. The card is first when shown (People drops its `first` marker), and hidden when there are no
  events, so an empty or event-less memory looks exactly as before. Events on the card are kept out of the Recent card, so a just-synced
  event is never listed twice.
- **Not here, on purpose (later slices):** surfacing to-dos due today/overdue (folded in next, D455), birthdays (no person↔date data
  exists yet — net-new), and the nudges themselves (`POST_NOTIFICATIONS` + the `agent.*` worker calls Atom already serves + a debug-only
  nudge test hook for the joint CI round trip). Each is its own pull request.

**D455. Home flags a to-do that is overdue or due today, in place on the To-dos card — the second slice of U2 "Today with nudges" (task #22).**
The first slice put the day's events on Home (D454); this is the to-do half of the same "nudge" idea, kept deliberately small.
- **In place, not a new card.** The To-dos card already lists open to-dos most-due-first (the `commitments` query orders by
  `COALESCE(due_at, remind_at)`), so the items that need attention are already at the top. The only thing missing was *saying so*: a to-do
  whose due time is **before today** now shows "Overdue", and one **within today** shows "Due today", in place of its usual "from …" tag.
  No second list, no reordering, no duplication — and the Today events card stays events-only.
- **The split is pure and zone-correct.** `HomeModel.dueBuckets(open, startOfToday, endOfToday)` returns the ids of the overdue and the
  due-today to-dos, using the same day bounds the events card uses (worked out in the phone's zone inside the read). It places a to-do by
  its due time, or by its reminder time when it has no due — the same key the card already sorts by (`COALESCE(due_at, remind_at)`), so a
  reminder-only to-do that a reminder has pinned to the top of the card is the one that gets the nudge, not a silent neighbour. It is a
  pure function, unit-tested without a store; the screen only reads the two id-sets. A to-do with neither a due nor a reminder is unchanged.
- **Text only, for now.** The nudge is a word in the row's existing grey sub-line — no colour, no icon, no new row component — so it is a
  safe, reversible change that respects the card's HyperOS look. A stronger visual treatment (e.g. a warm colour on "Overdue") is left as
  a later taste call, not blocked by this.

**D456. `memory.upcoming` serves what is coming up as a feed of signals over the Link — the read-only foundation of U2's nudges (task #22).**
The nudge system (U2, D443) is a caller (`agent.*`) and an outward-facing notification; before any of that, Atom needs a way to *ask*
Engram what is on the horizon. That is `memory.upcoming` (spec §3.6), and it is the clean half to ship first: read-only, no new Android
permission, already in the shared contract (so implementing it is not a contract change), and directly on U2.
- **Scope now: calendar events.** The tool returns a `Signal` (spec §2.4) per active, non-sensitive calendar `event` whose start
  (`due_at`) falls in the half-open window `[from, to)`, through the same `MemoryStore.eventsBetween` the Home "Today" card uses (D454).
  Each signal carries `kind:"event"`, `source:"calendar"`, the title, the start `at`, the note's people (names only — Engram has no
  contacts permission, so no phone/email), and `noteId`. Events are the backbone of "what's coming up", and this is data Engram already
  holds, so the first version is correct and useful without guesswork.
- **Stable ids.** A signal's `id` is `sg_` + 26 Crockford-base-32 characters derived by SHA-256 from the source item id, the kind and the
  day the occurrence starts, so the same event keeps its id across calls and — the contract's harder requirement — across a device
  restored from the same memory, so a caller can dedupe and a future `agent.*` nudge can key off it. The day is taken in **UTC**, not the
  device zone (which Engram does not persist with the memory): a device-default zone would recompute a different day, and a different id,
  after a restore onto a differently-zoned phone. Engram materialises each occurrence as its own item, so the item id already separates two
  days of a recurring event; the day is a stable extra discriminator the user never sees, not a displayed "local day".
- **`source` is read from the item, not assumed.** A signal's `source` is `"calendar"` for a synced calendar event and `"note"` otherwise,
  so a `kind:"event"` item a write-granted app happened to capture is not mislabelled as coming from the calendar.
- **Read-personal, paged, sorted, never sensitive.** It needs the `memory.read.personal` grant (like `memory.profile`/`memory.todo.list`),
  is logged under that class (`AuditAction.UPCOMING`, "An app read what is coming up"), runs under the one-heavy-read-at-a-time gate, and
  validates its window (`to > from`, at most 31 days). Signals are sorted by `(at, id)` and paged with the base contract's opaque,
  per-caller cursor; the window scans up to 500 events. Sensitive events are excluded in the store query, never served whatever the grant.
- **Not here, on purpose (later slices):** `todo`/`deadline`/`promise` signals (Atom already reads to-dos via `memory.todo.list`; folding
  them in here is a follow-up), `trip`/`booking` sub-kinds and their `details` (need the booking extraction read), `allDay`/`endAt`/`place`
  (need the event's extraction), `birthday`/`anniversary` (no person↔date data yet — net-new), and the nudges themselves
  (`POST_NOTIFICATIONS` + the `agent.*` worker) — outward-facing, held for the owner's go-ahead. Serving a subset of kinds is contract-valid:
  a caller treats a kind it does not receive as simply absent.

**D457. The notification nudges (U2) are built, with the owner's go-ahead; the stable nudge id (spec 6.9) is the first, keystone piece (task #22).**
The owner approved building the nudges — the outward-facing half of U2 (D443): Engram works out what is coming up, hands a fixed template
to Atom's `agent.*` worker, and posts a reminder the person can act on. It is large and sensitive (a new permission, a worker that binds
Atom, user-visible notifications, fatigue and per-person rules), so it is built as a sequence of small pieces that each go through the full
gate on their own, outermost-safe first: (1) the stable nudge id and per-person key — pure, this change; (2) the fatigue/state store
(schema + export); (3) the signal→nudge decision; (4) the `agent.*` client to Atom; (5) `POST_NOTIFICATIONS` + the notification posting;
(6) the settings and a debug-only test hook. No notification can fire and no call to Atom is made until the later pieces land.
- **The nudge id (spec 6.9), settled (the D443 residual task #22 called out).** `NudgeId.of(signalId, kind, localDay, personKey?)` is
  `n_` + 26 Crockford-base-32 characters, and `NudgeId.personKey(name, phone?, email?)` is the stable per-recipient key. Like the signal id
  it derives in **UTC** and from the person's own fields, never anything device-local or their position in `people`, so the id is the same
  for the same nudge on every device restored from the same memory — which is what lets a second tap, a retry or a second device reach the
  same task so Engram can cancel the other copies (spec 5.3, 6.9). A nudge split per person (a sendable nudge, one recipient) carries the
  recipient's `personKey`; a whole-signal nudge carries none, and the two never collide.
- **Shared derivation, no drift.** The 26-character SHA-256→Crockford derivation now lives once, as `Ids.stable26(vararg parts)`, used by
  both the signal id (2.4) and the nudge id (6.9); `LinkHandler.signalId` was refactored onto it with its output unchanged.

## D458 — Nudges, part 2: the state store (schema 17)

Building the notification nudges (U2, owner-approved). After the id keystone (D457), this is the store that remembers the reminders Engram worked out and what became of them, so it can ease off when they go ignored (spec 6.6) and never nudge twice for the same reminder — on this phone or one restored from a backup.

- **A `nudges` table (schema 17; `Schema.VERSION` and `ExportFormat.SCHEMA` → 17).** One row per reminder, keyed by the stable nudge id (D457). It keeps **state only** — kind, lifecycle state, outcome, Atom's `preparedId`/`taskId`, `retryAt`, and the posted/answered/created/updated times — and deliberately **no title and no person**: the live signal carries those when the reminder is posted, and the id already stands for the one person it is for. That keeps the duplicate PII (names, phones, emails) out of a second place and out of the backup.
- **Lifecycle is write-once at each step (spec 6.9 "first answer wins").** `markPosted` only acts on a `pending` row, `markEnded` only on a `pending`/`posted` one, each at the SQL level, so a second tap, a retry, a second device, or a sweep marking it unanswered can never overwrite the first real answer.
- **Fatigue is derived, not materialised.** `ignoredStreak(kind)` counts consecutive ignored endings back to the last tap/done (a "not now" is passed over, counting as neither — spec 6.6); `countPosted(from,to)` backs the daily cap. Deriving from the one table keeps a single source of truth; the nudges table is small (a few a day), so the cost is nothing.
- **Exported (spec 6.4).** Added to the export `Table` enum and the restore trust-boundary: on restore, only what the store itself writes is accepted — the id and signal-id shapes, a known state, an outcome and answer time only together with an ending, times never negative, no two with one id. An older backup holds no nudges and restores none; a restored phone then works them out afresh from the signals and does not re-nudge one already answered.
- **Follow-ups (later parts):** the signal→nudge decision and the per-person split guard (D457) that must stop two name-only recipients collapsing to one key; the `agent.*` client to Atom; `POST_NOTIFICATIONS` and posting; the scheduler; settings. A forgotten note's pending nudges are left for the posting part, which re-derives from the live signal and finds none.

## D459 — Nudges, part 3: the decision planner

The brain of the notification nudges: a pure `NudgePlanner` (core, no Android) that turns the reminders Engram has worked out into a plan — which to show now, which to hold for the weekly summary — with no posting, no Atom call and no permission. It implements the already-specced §5.3, §6.6 and §6.9; it changes no contract.

- **Per-person split with the collapse guard (settles D457's residual, spec 5.3/6.9).** A sendable candidate (one that carries recipients) becomes one nudge per *distinct* person, each keyed by that person's stable key, so each reaches exactly one recipient and gets its own id. If two recipients fold to the same key (same name, no phone or email to tell them apart), the planner falls back to a single **plain reminder** rather than guess — a wrong-person send is worse than a reminder, and dropping one of two same-keyed people would silently suppress a reminder (6.9). Keys are sorted, so a plan never depends on the order `people` came in (2.4).
- **Fatigue and cap (6.6)** as pure inputs: a kind let go `HOLD_AFTER_IGNORED = 5` times in a row is held (`FatigueView` reads the streak from the store, built in D458); at most `DEFAULT_DAILY_CAP = 4` shown a day, counting only non-exempt reminders actually posted. Exempt kinds (`event`, `trip`, `booking`, and a self-set `remindAt`, carried as `NudgeCandidate.exempt`) are never counted and never held. A kind the person turned off (`kindsOff`) yields nothing.
- **Verdict + reason, not action.** The planner returns `PlannedNudge`s (`POST`/`HOLD`, with a reason: fresh, fatigued, over-cap) and the stable id; the later parts record them (D458 store), hand them to Atom, and post them. Deterministic order (by `at` then signal id).
- **Follow-ups:** the signal source that builds the candidates (from `memory.upcoming` events and to-do `remindAt`s); the `agent.*` client (INLINE per the crypto/token rule); `POST_NOTIFICATIONS` + posting; the scheduler; the per-kind on/off settings that fill `kindsOff`.

## D460 — The nudge worker's signal source and work-out loop (nudges, part 4)

The piece that ties the first three together. A shared `Signals` object derives the `sg_` id and the UTC occurrence-day that both `memory.upcoming` (what it returns to a caller) and the worker agree on, so a signal and the nudge for it name the same occurrence; `LinkHandler` now uses it in place of its own private copy (output-identical — the id derivation is unchanged). `NudgeWorker.workOut(from, to)` reads the upcoming calendar events Engram already holds, turns each into a `NudgeCandidate` (`event`, exempt, a plain reminder), lets `NudgePlanner` (D459) decide, and records each in the nudge store (D458) as `pending` (to show) or `held`. It posts nothing, calls no one, and needs no permission.

- **Calendar first.** The one source so far is the upcoming event — the safest, most-wanted reminder, which 6.6 never counts against the cap and never holds. It is exempt and a plain reminder (no person to write to), so the split, fatigue and cap paths are built and tested but not yet exercised by real data. The id derivation matches `memory.upcoming` exactly (same `eventsBetween` filter, same `Signals.id`), so a signal and its nudge line up.
- **Idempotent.** A reminder has a stable id, so running the same window again keeps the first row (`record` is insert-or-ignore) — a later state (posted, ended) is never clobbered by a re-run.
- **Not the scheduler.** The worker is handed a window; *when* to run it (at unlock, at an alarm; no polling, spec 5) is the scheduler's job, a later part. The cap counts non-exempt reminders posted since the start of the device-local day: `countPosted` now takes the exempt kinds (`event`/`trip`/`booking`) to leave out, so the count stays right the moment a non-exempt kind lands. A reminder the person set a time for is exempt by how its candidate is built, not by its kind, so the source that adds those must mark them, not lean on the kind filter.
- **Follow-ups unchanged from D459:** sources that carry a person (sendable reminders — once it is settled which kinds send) and the to-do `remindAt` source; the `agent.*` client (INLINE per the crypto/token rule); `POST_NOTIFICATIONS` + posting; the scheduler; the per-kind on/off settings that fill `kindsOff`.

## D461 — Show the worked-out reminders as private notifications (nudges, part 5a)

The first user-visible slice of the nudge worker, built on the owner's "Build nudges" go-ahead and the "do it all" steer, with conservative defaults the owner can change.

- **A reminders channel, private on the lock screen (spec 6.1).** `NudgeNotifications` creates one `nudges` channel at `IMPORTANCE_DEFAULT`, `VISIBILITY_PRIVATE`, and posts each reminder private with a public version whose only text is "A reminder from Engram" — no name, title or draft shows on a locked screen. A new monochrome bell, `ic_nudge`, is the status-bar icon. Tapping a reminder opens Engram (the one activity); the action buttons that hand off to Atom, built with `setAuthenticationRequired(true)` on API 31+, are the next slice.
- **One pass, driven, unlocked-only.** `NudgeRunner.runOnce` reads the next 24 h of events, keys their live titles by signal id (the store keeps no title, by design), runs `NudgeWorker.workOut`, and for each `POST` still `pending` posts the reminder with the person's own words and marks it posted. It needs the memory unlocked (events live in the vault) and no-ops when locked; the scheduler (part 6) arms it at unlock. Idempotent: a reminder already posted is not shown again.
- **The permission, asked late.** `POST_NOTIFICATIONS` is declared (and allowed in `manifest_check.py`), but the runtime request belongs to the scheduler/first-run — asked only when the first real nudge is ready. `INTERNET` stays removed; the reminders are worked out and shown entirely on the device.
- **A debug-only trigger.** `NudgeDebugReceiver` (debug source set, action `io.github.namanwtf.engram.debug.action.RUN_NUDGES`) runs one pass on demand, so ATOM's joint round-trip test (#84) can make a real reminder appear. Never in a release build; listed in `manifest_check.py`'s `DEBUG_EXPORTED`.
- **Follow-ups:** tap/swipe outcome feedback into the fatigue count (5b); the no-poll scheduler, unlock + alarm, no wake lock (6); the inline `agent.*` client with per-kind action buttons and nothing sending on its own (7).

## D462 — Run the nudge work-out at unlock (nudges, part 6, the scheduler)

The worker needs driving, without polling (spec section 5). Engram runs one `NudgeRunner.runOnce` pass whenever the memory moves to `UNLOCKED`, observed on the vault's state flow in `EngramApp`. Each pass is launched on its own so it never holds up the unlock path, and it is a no-op until the notification permission is granted.

- **Why unlock, not an alarm.** Engram locks when the screen turns off (D51/D55), so a background alarm would nearly always wake to a locked memory whose events it cannot read — the same reality the charging jobs (transcribe, OCR) already live with. The spec allows "at the next unlock, or at the nudge's own alarm"; unlock is the one that works for the calendar source, and it adds no permission, no wake lock and no service.
- **Cheap and idempotent.** A pass is a short indexed query plus the planner; a reminder already posted is skipped, so frequent unlocks never double-post.
- **Follow-ups:** the runtime `POST_NOTIFICATIONS` request, asked when a nudge is pending and the app is open (the feature is invisible on API 33+ until then); a per-nudge alarm for a to-do's self-set `remindAt`, which arrives with that source and is still bounded by the screen-off lock.

## D463 — The worker-call protocol layer (nudges, part 7a: AgentProtocol)

`AgentProtocol` (core) builds the four `agent.*` worker-call requests and checks their answers, the client side of spec section 5 (`agent.prepare`, `agent.prepared`, `agent.act`, `agent.status`). It mirrors `AiProtocol`: the same `tools/call` JSON-RPC envelope, the same `initialize` handshake (reused), and the same answer sanitising — untrusted `draft`, `summary` and `message` text is passed through `AiProtocol.clean` and cut to size, so a direction override or control character can never reach the screen.

- **Pure and transport-free.** This layer takes the `signal` already assembled (it needs the memory, so the app builds it) as a JSON object and only bounds its size (20 000 characters, section 5.1); it never touches the store or the binder. The app client (part 7b) binds Atom, re-checks the pinned certificate, and drives these.
- **Errors (section 5.5)** map by JSON-RPC code to `AgentErrorKind`, with the two subtleties the spec calls out: a `-32602` whose message is exactly "Unknown tool." is an older Atom, read as `TOOL_NOT_OFFERED`; a `-32006` carries `data.retryAfterMs` (default 15 min) and `-32003` carries `data.approveAction` (kept only when it is a plain action name).
- **Nothing is inferred from the kind.** `action` (send vs read) is read straight from `agent.prepared`; when Atom gives no word Engram knows, the parser returns null and the app applies the section 5.2 rules (a single recipient, plus the interim kind list for an older Atom). An unknown `agent.status` word is read as `unknown`, the contract's own catch-all.

## D464 — The worker-call client (nudges, part 7b: AgentClient)

`AgentClient` (app) drives the four `agent.*` worker calls (spec section 5) over a real binding to Atom. Atom serves them on the same Cosmos Link provider it serves the AI role on, so Engram finds and checks it exactly as `AiClient` does — Atom's package, the key pinned as `ATOM_CERT_SHA256`, an explicit component (`AiClient.aiService`/`verify` are reused) — and because Atom's provider is also the AI provider, the AI meta-data suffices to find it.

- **One short binding per call** (section 5). Each `agent.*` call binds, checks the certificate again right before the request goes, says `initialize`, sends the one request, and unbinds; it is never held longer than `AiProtocol.MAX_HOLD_MS`, runs the binder call on its own daemon threads, and abandons the exchange under a lock on timeout or cancellation so a late `initialize` never sends anything. Nothing runs in the background and nothing polls.
- **Transport failures** (not installed, no provider, wrong or missing key, bind failed, timeout, process gone) are the `AgentErrorKind` values added for Engram's side; a wrong key is reported before a missing provider before not-installed, as in the AI client.
- **No store, no UI here.** The caller assembles the `signal` and decides what to post; `beforeSend` lets it refuse before anything binds. Wiring the calls to nudge action buttons, the draft, and the fatigue feedback is the next change.
- Tested over a real binder against the debug stand-in provider (`AgentClientInstrumentedTest`): locate/verify, each method's happy path, the busy/approval error data, a wrong key or a refusing `beforeSend` binding nothing, and the safety invariants — it stops at its own deadline and unbinds, a late `initialize` after the deadline or a cancellation never lets the request go out, a bind failure binds nothing, and a provider that throws maps to `failed`. The deadline is fixed at `MAX_HOLD_MS` (section 5); an internal `holdMs`, capped at it, lets the tests shorten the wait.

## D465 — Fixed per-kind wording for a worker call (nudges, part 7c: NudgeTemplates)

Every `agent.prepare`/`agent.act` carries a `title` and an `instruction`, and the spec (5.1, 6.8) fixes both: they are **per kind and hold no captured text**, so nothing the person wrote travels to Atom as an instruction — the note's own words go only in the signal and the draft. `NudgeTemplates` (pure core) is that table.

- **The instruction is a fixed English template per kind.** It tells Atom what to make (a warm birthday message, a one-line event brief, …) and always defers to the signal for the facts; it embeds none, and carries no `{name}` placeholder.
- **The title is fixed per kind too, with at most one display name** of a person or place (6.8). A name is cleaned and cut to 60 like any untrusted string (`AiProtocol.clean`/`cut`); message-leaning kinds (`birthday`, `anniversary`, `followup`, `free`, `promise`) leave room for the recipient's name, briefs name no one, and a blank or all-control name falls back to the nameless title.
- **Send vs read is not inferred from the kind** (5.2): the instructions describe intent and leave the decision to Atom's `action` and Engram's single-recipient gate.
- **`place` is never handed to Atom** (2.4) — it has no template and the lookups return null; an unknown kind falls back to a general brief. Titles stay ≤ 200 and instructions ≤ 4 000 (5.1) even with a long name.

## D466 — One event-to-signal builder for the Link and the nudge worker (nudges, part 7c-2)

The Cosmos Link signal for a calendar occurrence (spec 2.4) was built inside `LinkHandler`, for `memory.upcoming`. The nudge worker needs the *same* signal — same stable id, same fields, same caps — to pass to `agent.prepare`/`agent.act`, so the shape is now built in one shared place, `EventSignal` (pure core, next to `Signals`), and `memory.upcoming` calls it. Two builders would have drifted as kinds and fields grow; one cannot.

- `EventSignal.of(item)` returns the scalar fields (for sorting and the id) and `json()`, the exact 2.4 wire object: `id`, `kind` (`event`), `title` (≤ 120, the person's own or the auto title), `at`, `people` (≤ 10 names, each ≤ 60), `noteId`, `source` (`calendar`/`note`).
- Behaviour is unchanged for `memory.upcoming`; its existing tests cover the move, and a focused `EventSignalTest` pins the builder's own contract. Sensitive items are still filtered out before they reach it (2.6).

## D467 — Store setters for Atom's prepared and handed-over ids (nudges, part 7c-3a)

The nudge row has carried `prepared_id`, `task_id` and `retry_at` since schema 17, but nothing wrote them. The worker-call orchestration (next) needs to: `markPrepared(id, preparedId)` records Atom's `preparedId` (spec 5.1) once Engram has asked Atom to prepare; `markHandedOver(id, taskId, retryAt)` records what `agent.act` returned (spec 5.3) — a started task's `taskId`, and/or a `retryAt` to re-post inside the early window after an early failure.

Both follow the `markPosted`/`markEnded` rule: they act only while the reminder is still open (`pending`/`posted`), so a late reply never re-opens one that already ended (6.9). The person's own outcome (a Send tap, a swipe) is recorded separately through `markEnded`, which keeps fatigue and the hand-over as independent concerns.

## D468 — Prepare a reminder on tap, not ahead (nudges, part 7c-3b: NudgeAgent)

`NudgeAgent` (app) asks Atom to prepare a reminder (`agent.prepare`) and reads the result back (`agent.prepared`), spec 5.1/5.2. **It prepares on tap** — when the person opens a posted reminder after unlock — not ahead of time at the unlock work-out.

- **Why on tap.** One short binding, on demand, with the person there to see it, and nothing bound for a reminder they never open. Engram is a locked memory until unlock, so there is no background pass to prepare into; preparing ahead would mean a binder call per nudge against the battery-light rule. (Prepare-ahead stays an option if the owner wants drafts ready instantly; the change would be where the call is invoked, not this class.)
- **Data rebuilt from live memory, never stored on the row** (6.9). The signal is `EventSignal` (the same the Link serves) and the title/instruction are `NudgeTemplates` (fixed per kind, no captured text). `privacy` is `allow_cloud` only when "Let Atom use online AI" is on, else `on_device_only`.
- **No trust of its own.** The transport (`AgentClient`) finds and verifies Atom, binds for the one call, abandons it if the person backs out. Store work (load, write `preparedId`) is under the store lock; the binder call strictly outside it. A reminder that is gone, ended, or whose event no longer exists is `GONE` — nothing to prepare. `NudgeAgent` does not post, send (`agent.act`), or decide fatigue.
- **Scope.** This serves the read path (a brief for a calendar event). The send path (`agent.act`, the single-recipient gate) needs sendable sources (birthdays, anniversaries, follow-ups) and their signals, which no source produces yet; it follows once those land. Tested over a real binder against the debug stand-in provider.

## D469 — Tap a reminder to open it; it gets ready in front of you (nudges, part 7c-3c: the reminder screen)

The notification a reminder posts now opens a screen for that reminder (`NudgeScreen`), which asks Atom to get it ready on tap (`NudgeAgent`, D468) and shows the brief it made.

- **How the tap finds its way in.** The tap carries only the reminder's id (`NudgeNotifications.EXTRA_NUDGE`) — never any memory text. `MainActivity` reads it (on launch and on a new intent), clears it off the intent so a fold or rotate does not re-open it, and stashes it on the app (`EngramApp.pendingNudge`). That outlives the lock gate: if the memory is locked, nothing happens but the wait; once it is unlocked and the shell is up, the shell consumes the id, opens the reminder over Home, and clears it. So a reminder is only ever shown in front of an unlocked person, never over the lock screen.
- **On the screen.** One short binding on tap: "Getting it ready…", then Atom's brief. The back arrow is the cancel — leaving the screen cancels the call and the transport drops the binding. The brief (and a draft, if Atom made one) is plain, **selectable** text attributed to Atom ("✦ by Atom · on this phone / in the cloud", matching D418), never run as an instruction (6.8). A reminder that is gone or has ended closes the screen; if Atom is not set up, or does not come back, the screen says so plainly and offers Try again when that could help.
- **Read path only.** No Send button here (that is the send path, `agent.act`, part 7c-3d, which waits on sendable sources). The screen takes an injectable agent as a test seam; a Compose test drives the real binder against the debug stand-in, and `NavState` carries the reminder in saved state (`g:` prefix) like notes and Settings pages.

## D470 — adb hooks to drive the joint read round-trip (nudges, debug only)

`NudgeDebugReceiver` (debug source set, never in a release build) gains two adb-broadcast actions beside the existing `RUN_NUDGES`, so the joint round-trip test (Engram debug + a real Atom debug build on one emulator) can drive Engram from the outside: `SETUP_TEST_VAULT` opens a memory (create if there is none, then unlock) and `ADD_TEST_EVENT` stores one event due a few minutes out. The flow is setup → add event → run nudges → tap the reminder, which then reaches the real Atom through the normal client.

`SETUP_TEST_VAULT` **never destroys** an existing memory — it only creates when there is none — so an exported debug receiver cannot wipe real data; a clean slate is a fresh emulator or cleared app data. Everything here touches only this one phone (local store, local notifications), adds no network, and the hooks exist only in debug.

A fourth action, `PREP_AND_RUN`, does all three in order on one thread (set up → wait for unlocked → add the event → run a pass), so a joint test can drive the whole read round-trip with a single broadcast. It exists because three separate broadcasts each run on their own thread and can overtake one another — a pass running before the memory is unlocked, or before the event is in, posts nothing — which is exactly what the first joint run hit. `RUN_NUDGES` now also logs `upcomingEvents=N, activeNotifications=M` (and setup/add log their outcomes) under tag `NudgeDebug`, so a run that posts nothing says where it stopped: no event in the window (locked or capture refused) versus an event found but nothing posted (a real posting/permission problem).

## D471 — the reminder screen points to Atom's one-time OK (nudges)

The first time Engram asks Atom to get a reminder ready, Atom asks the person to allow Engram once (`approval_required`, -32003). Before, the reminder screen showed that as a generic "couldn't get it ready" with only a "Try again" button, so the person had no idea an approval was waiting and a retry just hit the same wall. Now that stop has its own screen: "Atom needs your OK", a short line explaining the one-time check, and — when Atom names its approval action — an **Open Atom** button that opens Atom's own screen for it, followed by Try again for after they allow it.

Engram passes Atom back the exact action Atom named; the agent protocol has already checked it is a plain action name (`[A-Za-z0-9_.]{1,200}`), and the shell starts it in Atom's package only (the same path the AI-reading screens use for their approval). Engram invents no action and reads nothing from the error but that one name. This mirrors the existing AI-reading approval UX, so the two feel the same.

## D472 — the reminder screen waits patiently for Atom's brief (nudges)

Getting a brief ready takes real time: a cloud model is a few seconds, but an on-device model or a slow network can be most of a minute (an early joint-test measurement saw `agent.prepare` reach ready in ~23 s). The first cut polled `agent.prepared` only four times ~1.2 s apart — about five seconds — and then showed a failure, so a perfectly good reminder would look broken on most phones. Now the screen keeps "Getting it ready…" (with the back arrow as cancel) and reads back for up to 90 s, checking often at first (1.5 s) and backing off to 5 s, stopping the moment the status is ready or failed. Only after 90 s does it show a plain "Taking longer than usual" with Try again. Try again re-asks `agent.prepare`, which is idempotent per reminder, so it picks the same preparation back up rather than starting a new one. This is the owner's prepare-on-tap decision as intended: the wait is on screen, cancellable, and nothing is prepared in the background. The 90 s budget sits just above the protocol's 60 s per-call hold.

## D473 — the one-time OK opens the Atom that answered, not a fixed name (nudges)

When Atom replies to the first `agent.*` call with `approval_required`, the reminder screen offers "Open Atom" to Atom's own approval screen. The first cut launched a hardcoded `io.github.namanwtf.atom` (the release package). On a phone with Atom's **debug** build (`io.github.namanwtf.atom.debug`) — how the suite is tested — that intent resolves to nothing, so the button did nothing (the launch does fall back to a plain "couldn't open Atom" message, but it never reached the right app). This mirrors a bug the AI-reading path had already solved: it opens the package it actually bound. Now the transport ([AgentClient]) stamps the bound provider's package onto the `APPROVAL_REQUIRED` error ([AgentError.providerPackage]), the reminder screen carries it to "Open Atom", and the shell starts the action in that exact package (falling back to the release name only if, somehow, none was recorded). So the OK opens whether the phone has Atom's debug or release build, and any future variant, with no new fixed names to keep in step.

## D474 — a graph view of the notes the person has linked (#28)

Notes can link to one another (D453: `rel = links_to`, user-confirmed, backlinks on the Note screen). Until now you could only see a link from one of its two ends — open a note, read its links and backlinks. There was no way to see the shape of the whole web. Memory now has a second top-bar icon, beside the gear, that opens a **Note web**: every linked note a dot, every link a line from one note to the other, with a small arrow for the direction. Tapping a dot opens that note (over the web; back returns). Pinch to zoom, drag to move.

What it shows and does not: only notes that have at least one link — a note nobody linked is not part of a web, and showing every loose note would bury the structure. Archived notes and their links drop out, and the same shareable/visibility rule the rest of Memory uses applies, so nothing hidden leaks in. When nothing is linked yet, a teaching empty state ("No links yet") explains how to start, rather than a blank page. The whole thing reads only note titles the person can already see; it never reaches Atom or the network.

How it is built, and why it stays cheap. The query ([Graph.noteGraph]) pulls the `links_to` edges between non-archived, shareable notes, newest first, capped (2000 edges). The layout is a small deterministic force-directed pass ([core graph/GraphLayout], Fruchterman–Reingold, pure Kotlin, O(n²) per step from a hash-seeded ring so the same memory always lays out the same way) — in `core` so it is unit-tested without a device. The read, the title lookup and the layout all run on the store's IO thread ([GraphModel] over [AppController.store]); the screen only draws, on a Compose `Canvas` with fixed-size dots so only the web scales. Over a busy memory the view is capped to the 140 most-connected notes (a link to a dropped note falls away with it), which keeps both the O(n²) layout and the draw fast while keeping the parts of the web that matter most.

## D475 — a reminder that needs online AI says so, and offers it in the moment (nudges)

Getting a reminder ready asks Atom with `privacy` = `on_device_only` unless the person has turned on "Let Atom use online AI" (D418); default off. On a phone with no on-device model in Atom — which is most phones, since most people run Atom with an online model — that request can't be served. Two things were wrong with how Engram showed this.

First, when Atom returned `agent.prepared` with status failed and its own one-line reason, Engram threw the reason away and showed a generic "Couldn't get it ready… it didn't come back." The person saw nothing they could act on. Now a failed (or expired) preparation shows Atom's own `summary` in place of the generic line — the same cleaned, inert, never-run-as-instruction text the brief uses (6.8).

Second, the no-on-device-model case was a dead end. By contract (D370, §5.1) an `on_device_only` request that can't be served on the phone is refused at once with JSON-RPC error `cloud_refused` (-32011) — the same answer `ai.read_text`/`ai.generate` give, keeping nothing and running no model (confirmed with the Atom team; it ships in their build that returns this on `agent.prepare`). Engram now treats `cloud_refused` on `agent.prepare` as a fork in the road, not a failure: it says "Atom can't do this on the phone" and offers **Allow online AI** / **Not now**. Allowing it turns on the same setting the Settings toggle controls, through the **same owner gate** (the memory's owner is checked unless opening it already checked them) and the same audited setter ([AiModel.setAllowCloud], so the choice is logged `allow_cloud=on` and is reversible). The re-ask is handed in as a continuation and runs **only once that grant has actually succeeded** — the owner check can be an async prompt, so re-asking eagerly would re-prepare with the old on-device-only value, and a cancelled check must not re-ask at all. "Not now" closes the reminder. The default stays on-device-only and the opt-in is an explicit, owner-gated tap, so the owner's rule holds: nothing of the person's leaves the phone without their say — Engram just asks at the one moment it matters instead of burying it in setup.

## D476 — the person's routines, by plain counting (`memory.patterns`, step 6)

`memory.patterns` (spec 3.7, 2.5) answers "what does this person do again and again" so Atom can lean on a routine instead of re-asking. It is read-only, under the personal read class, and found by plain counting with no AI — the contract leaves the "how" to Engram, so the bands and thresholds are ours and are pinned by the tests, not by the wire.

What counts as a routine. Something done again at least three times, on at least three distinct days, at a steady gap: a note of the same type and title, a session with the same task (a session is a note of type AI chat, so both come from the same (type, title) grouping), or a to-do ticked off with the same words (case and spacing do not split a group). Each group's gaps pick a cadence — daily, weekdays (only business days appear), weekly, monthly or yearly — and the usual wall-clock time in the device's own zone (minute of the day, and by cadence the usual weekdays, day of the month, or month), so "every Monday at 9" reads in the person's time, not UTC. A series whose gaps do not mostly fall in a cadence's band is not steady, so it is dropped rather than shown as a shaky guess. At most 50 routines come back, steadiest first; each carries at most three examples (the newest occurrences, by the note, to-do or session id the caller may read). The same grouping always makes the same `r_` id.

What it never serves. Calls and stays never leave the phone (D142), and nothing sensitive is ever counted (2.6) — the store leaves both out before [RoutineFinder] sees them, and the words decide too: a title or a to-do whose words carry a sensitive class or a secret is dropped. `since` is a lower bound, defaulting to 90 days back and clamped to at most 400 days, never into the future. The finder ([core nudge/RoutineFinder]) is pure Kotlin, unit-tested without a device; the store query ([MemoryStore.patternOccurrences]) does the privacy filtering; the Link handler only asks and audits.

## D477 — a reminder labels Atom's draft by what it is: a message to send, or a brief to read (nudges)

The joint nudge end-to-end run (Atom 4.0.62 against Engram main) surfaced a labelling bug. The reminder screen always titled Atom's draft "A note you could send" and showed Atom's `summary` line above it. But `agent.prepared` says in `action` what the draft is (§5.2): `send` means a message the person could send; anything else (`read`, or none) is a brief to read. A brief is not a message, and its `summary` is a meta line Atom writes *about* the draft ("A one-line brief of an upcoming dinner event with Asha."), not something the person wants to read.

So the reminder screen now labels the draft by its action: `send` → "A note you could send"; otherwise → "What's coming up" (a plain brief heading). And on a successful preparation it shows only the draft — the `summary` is dropped, since it is meta. The `summary` still carries the one actionable line on a *failed* preparation (D475), where it is shown as Atom's own reason; that is unchanged. A brief with no draft falls back to showing the summary rather than an empty card. Atom's output stays plain, selectable, attributed, never acted on (§6.8).

(The run also caught an Atom-side issue — a small model inventing a time it couldn't read from the epoch-ms signal — which Atom fixed on its side by adding local-words time fields to the preparation and a "add nothing the data doesn't give" guardrail; Engram confirmed the signal's event time is the top-level `at`, epoch ms.)

## D478 — the reminder screen waits up to 160 s for Atom to prepare a nudge

Atom prepares a nudge in the background, ahead of the moment the person opens the reminder, so it gives a slow on-device model real time — up to ~150 s — and answers `agent.prepared` with `pending` until the preparation is ready or that limit passes. Engram's "Getting it ready" screen polls `agent.prepared` with a 1.5× backoff capped at 5 s; its overall budget was 90 s, which cut off a slow on-device preparation that Atom was still working on (seen in a joint run on a half-speed runner, where the preparation needed ~136 s). The budget is now 160 s, a little past Atom's own limit, so a slow preparation is waited out instead of failing with a timeout the person would have to retry. A fast cloud model still returns in a few seconds, so this stretches only the rare slow case; the wait stays on screen and the back arrow cancels it, and it is still one short binding per check with nothing prepared in the background.

## D479 — Engram may read contacts, reversing the earlier "never contacts" stance (nudges send path, owner decision)

Until now Engram read no contacts at all: READ_CONTACTS sat on the manifest check's never-list, the threat model promised "never contacts," and calls used the dialer's cached name rather than the contacts database (D140). That promise is reversed here, as a deliberate owner decision, to build the reminder **send path**: reminders where Atom drafts a message to one person, the person approves it in Engram's dashboard, and Atom sends it (spec §5.3). Sending needs a recipient's number or messaging-app handle, and surfacing "it's X's birthday" needs X's birthday — both of which live in the contacts database and nowhere Engram already holds. The owner was shown that this reverses a written, CI-enforced guarantee and chose it with eyes open.

The read is held to the minimum the feature needs, and the restraint is part of the decision, not an afterthought:

- **On the device, while open.** Contacts are read only on this phone, only while Engram is open, like the call log (D140) — never in the background. There is no standing copy of the contacts database in the memory; what is read is used for the reminder and let go.
- **Never uploaded.** Engram still has no INTERNET (the manifest strips it, the guard fails the build on it). A contact cannot leave the phone over the network.
- **Only one recipient's detail leaves, and only on a Send tap.** The only contact data given to another app is the single chosen recipient's detail handed to Atom for one send, and only after the person has read Atom's draft on an unlocked screen and tapped Send — `agent.act` with `confirmed=true` and exactly one person in `signal.people` (spec §5.3). Engram guarantees the single recipient; Atom sends to exactly that person and no other.
- **Stays out of the graph.** A contact's data never enters the people graph, entities, links, embeddings or another item's index; a reminder row still stores no person, only its id (spec 6.9).

This decision is the policy half, landed on its own so the privacy reversal is isolated and plain to review. The on-demand contacts resolver, the birthday/anniversary and follow-up/promise producers, the `agent.act`/`agent.status` orchestration, and the dashboard Send button follow in their own slices (task #37). READ_CONTACTS moves from the guard's never-list to its allowed list with this reason; the guard test that asserted it was forbidden now asserts it is allowed; the threat model gains a Contacts section stating the capability and its limits.
