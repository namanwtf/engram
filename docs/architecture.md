# Architecture

> **Status:** design, being built in small pull requests; see the status table in the README.

```
 capture sources ──► sealed inbox (public-key, write-only) ──► [unlock] ──► ingest ──► event log + items
 share, tile, screenshots,                                                       │
 notifications (picked apps), typed                                              ├─► extraction jobs (rules now; OCR / speech when a model is present)
 calendar (read while unlocked) ──────────────────────────────────► CalendarSync ┤
                                                                                 ├─► graph (entities, links, commitments)  provenance + confidence
                                                                                 ├─► indexes (FTS5, vectors)
                                                                                 └─► cards (reply_owed, follow_up, travel)
 UI (Home: For you / Captures, Item, Settings)    ◄────────── MemoryStore ────────┘
 Cosmos Link provider  ◄────────── same MemoryStore, behind trust + consent + audit
 AI client (on a tap) ──► Atom's AI provider role (bound for one request, checked by package + certificate, audited)
```

## Modules

- `:core` is plain Kotlin. It has no Android types, so it runs in JVM unit tests.
  - `crypto/` AEAD file format (STREAM, 64 KiB chunks, streamed both ways), HKDF, sealed box (ECIES P-256), recovery phrase.
  - `export/` the export file (docs/export-format.md): header and record codec, `Exporter` (streams the memory out), `Restorer`
    (streams it into an empty memory and rebuilds everything derived).
  - `backup/` automatic backup (D130 to D139): `VaultSnapshot` and `SnapshotFormat` (snapshot format 1: the locked vault's own
    ciphertext, written with no key, restored with the words); `AutoBackup` writes a snapshot or an export into a `BackupFolder`,
    reads it back, names it and rotates the old ones; `BackupNames`; `BackupHealth` (`lastBackupAgeDays`, due, status: the health hook);
    `BackupSchedule` (when the daily job is armed: midnight after a good backup, a growing back-off after a failure).
  - `vault/KeyRotation` new backup words make a new master key (D139): file keys wrapped again, database re-keyed, new inbox key
    pair, new `mk.rec`/`mk.ks`/kept words; crash-safe, finished at the next unlock or recovery.
  - `db/` `SqlDb` interface, schema and migrations.
  - `store/` `MemoryStore`: capture, event log, items, graph, corrections, forget, audit, metrics; `Todos`, the to-dos of a capture's
    page (add by hand, new words, delete, open again; D281, D282).
  - `extract/` rules (dates in English/Hindi/Hinglish, promises, questions, bookings, people, amounts, deadlines), still run for
    the cards, briefs, What matters, reminders, calendar and people. `CaptureDigestRules` and `GistRules` (D103, D310 to D314) no
    longer write a capture's title, summary or to-dos (D418): Atom does, and until it has, `model/PlainTitle` stores the capture's
    plain first line.
  - `search/` tokenizer, hashing embedder, vector index, hybrid ranking (full text + vectors + recency + graph).
  - `cards/` card generation with reasons.
  - `link/` Cosmos Link JSON-RPC handler, trust policy, tools.
  - `ai/` the client side of the AI provider role (spec/cosmos-link-v1-ai.md): what may be sent (`AiEligibility`), the fixed
    instructions per task (`AiTemplates`), packing items into the byte budget without splitting a character (`AiPacker`), the
    JSON-RPC messages and answer checks (`AiProtocol`), the request plan (`AiFlow`) and the audit row (`AiAudit`). D110 to D117.
  - `health/` source health (D122): `QuietRules` (the normal rate and the "unusually quiet" rule, compared like with like),
    `HealthCheck.report(signals)` (the `HealthReport` that Home, "Keep Engram running" and the morning brief use), `HealthMarks` (two times per
    source in the vault's meta table, forgotten with the source).
  - `day/` one day's summary (D150 to D154; the Day page is gone, D340, the brief's day sentence uses it): `DayAssembler` reads one
    day with one indexed query per source and assembles it (pure, tested on the JVM, with a two-year timing test); `Day`,
    `DayEntry`, `DaySummary`, `DayPhrases` (the sentence's words).
  - `people/` open loops and people (D180 to D186; their pages are gone, D340): `OpenLoops` (the loop rules, `list(now, filter)` for
    the brief, Done, Not a loop, Snooze, Still open, the `ranker` hook), `MattersRanker` (orders loops with
    `matters/Ranker` and its reasons; never given a missed call, D185), `People` (a person's header, the keyset-paged timeline of
    memories and calls, rename, merge, split, not a person; the app uses split and not a person, D341), `CallMatch` (joins calls to
    people at read time; calls stay out of the graph), `OwnerWritten` (which captures the owner wrote).
  - `brief/` the morning brief and the night review (D160 to D169): `BriefAssembler` composes either brief from the memory (events,
    promises, reminders, loops ranked by `Ranker`, quiet sources, the day's sentence), `DigestPolicy` cuts it down to the sealed
    digest (no calls or places, at most five lines of 60 characters), `BriefSchedule` (when each fires, pure), `BriefFire` (what the
    alarm does, from interfaces only), `BriefPhrases` (the templates), `PromiseFixes`, and the feeds (`OpenLoopsFeed` over part 7's `OpenLoops`, part 4's day sentence, and part 8's screenshot backlog and old-image count).
  - `setup/` `MakerSettings`, the maker table of background settings pages (`resources/engram/maker-settings.json`, D123).
  - `matters/` what matters to the person (D170 to D174): `Matters` (important people, goals, work and personal labels, the feedback
    taps, all in the encrypted memory, forgotten with what they are about), `Ranker.score(candidate, context)` (the score and its plain
    reasons), `GoalMatch` (keywords and stems, D171), `Learning` (bounded weights worked out again from the taps), `Candidates` (cards,
    dates, promises and items as the ranking reads them).
- `:app` is Android: Keystore wrap, SQLCipher `SqlDb`, encrypted file store, capture sources, job scheduling, Compose UI, the
  bound provider service. The parts of a capture source that decide something are plain Kotlin in `:app` too, tested on the JVM:
  `NotificationRules` (what a notification becomes, or why it is skipped) and `PermissionFlow` (the guided request for an access).
- Atom's AI: `:app` `link/AiClient` finds Atom's provider service, checks it, binds it for one request off the main thread and
  unbinds; every request is `on_device_only` (D370) unless the person turned on "Let Atom use a cloud model" (`allow_cloud`, D418).
  `ui/state/AiModel` holds the switches "Use Atom's AI" and "Let Atom use a cloud model", the status shown on
  Settings > AI and reading (`ui/settings/AiReadingScreen`, D373) and the running request (Ask on search, Draft reply and Summarize
  on cards, offered only with the switch on and Atom on the phone); answers live only in memory unless saved as a note. "Open in Atom" is an explicit share intent. Atom does not offer the
  role yet, so only the share works end to end. A fake provider for instrumented tests is in the debug source set only.
  Atom's digests of captures (D390 to D395, D418): `:core` `ai/DigestWork` (what waits, the request, the strict `ai/DigestParser`,
  writing the digest and Atom's to-dos, and indexing them for search) and `:app` `ai/DigestQueue`, which runs it while Engram is
  unlocked and in the foreground with the switch on, at most 20 requests per opening, over one `AiClient.batch` binding that is let
  go on background or lock. A capture is queued by `MemoryStore.analyze` before any rule runs; what Atom writes is the capture's
  title, summary and to-dos on the screen, in the full-text row's `extra` column, and in Cosmos Link's optional item `digest`.
- What matters: `:app` `ui/state/MattersModel` and `ui/matters/MattersScreen` (Settings > "What matters to me"); `HomeModel` ranks
  For you with `Ranker` and keeps each thing's candidate for "Not important" and "More like this"; `ui/home/Why` words the reasons.
- First run and health: `:app` `ui/state/OnboardingModel` ("Start", then Android's photo request through
  `SourceSwitches.askPhotosAtStart`, D417) and `capture/PastScreenshots` (the past screenshots, offered once, brought in newest
  first, `PastShotsRule`). `setup/SystemScreens` reads Android's answers (battery optimisation, screen lock) and opens settings pages
  only after they resolve; `ui/state/SetupGuide` (the rows of "Keep Engram running", plain rules) and `SetupModel` (gathers the
  signals, calls `HealthCheck`, only while Home or that page is on screen); `ui/setup/SetupScreen` is "Keep Engram running", opened
  from Home's health line and the briefs' page. D121 to D124, D417 (the setup checklist of D120 is gone).
- Briefs: `:app` `brief/Briefs` makes the digest while the memory is open (after the first drain of an unlock, at every lock, after a
  forget, a switch or a pause) and arms `BriefAlarms` (two `setWindow` alarms); `BriefReceiver` posts from `BriefDigests` (one sealed
  file, its own Keystore key), `BriefLive` (the system calendar, the backup's preferences) and `BriefNotifier`, and never opens the
  memory; `BriefPrefs` holds the settings and what was posted. `ui/brief/BriefScreen` (the brief of now, live, with its corrections)
  and `BriefSettingsScreen`; `ui/state/BriefModel`.
- Voice notes: `:core` `voice/` holds the WAV format, Whisper's log-mel spectrogram, the tokenizer and greedy decoding behind a
  `WhisperModel` interface; `:app` `voice/` holds the recorder (`AudioRecord`), the player (`MediaDataSource` over memory), ONNX Runtime
  behind that interface and the charging job.

## Capture sources

| Source | Trigger | Consent keys | Access |
| --- | --- | --- | --- |
| Share sheet, tiles, app shortcuts, typed note | the person's gesture (the capture pill, D290; the Note and Record tiles and the Note, Record and Picture shortcuts, D293) | `share`, `tile`, `manual` (on by default) | none |
| Pictures you add | the person picks one in the capture pill or from the Picture shortcut (system photo picker) | `camera` (on by default) | none (the picker grants that one picture) |
| Screenshots | JobScheduler content trigger on MediaStore | `screenshot` | photos (runtime) |
| Notifications | `EngramNotificationListener` callbacks only (component disabled while off) | `notification` and `notification:<package>` | notification access (settings page; restricted settings on sideloaded Android 13+) |
| Calendar | memory opened, source or calendar switched on, "Read now" (no background job) | `calendar` and `calendar:<id>` | calendar (runtime, read only) |
| Voice notes | the person's tap on the microphone and on stop, or a press and hold of the microphone or of "+" until let go (D291), in the capture pill or from the Record tile and shortcut (no service) | `voice` (on by default) | microphone (runtime, asked at the first tap or hold, never during a hold) |
| Calls (D140) | memory opened, Engram back in front (at most once a minute), source switched on, "Read now", a ContentObserver while the process lives (no background job) | `call_log` | call log (runtime, read only; restricted setting on sideloaded Android 13+) |
| Places (D141) | Android's passive fixes (default; never network or fused location), plus an optional GPS-only request every 15 min, delivered by `PendingIntent` to `PlaceFixReceiver` (not exported; no service); stays are made whenever the memory is open | `places` | location while in use (precise or approximate), then all the time (two steps) |

Every capture goes through `MemoryStore.capture`, directly (calendar, while unlocked) or through the sealed inbox (`Capturer` →
`Vault.enqueue`, every other source, in any lock state). `MemoryStore.consentKeysOf` names the consents a capture needs; all of them must
be on. `SourceSwitches` is the one place that switches a source: it runs the `PermissionFlow`, sets the consent, refreshes the plain
copy (`Vault.mirrorConsents`, plain preferences only, under the store's lock) and then, outside that lock, enables or disables the
listener component and arms the screenshot job (`Vault.applySources`). The sealed inbox gives notifications their own share
(`InboxQuota`); a voice note's envelope is never dropped by it.

Screenshots (D416): the screenshot job reads every new picture in a screenshot folder, wherever the phone keeps it
(`ScreenshotFolders`: RELATIVE_PATH, BUCKET_DISPLAY_NAME or, before Android 10, the file's path; the media database is asked for
folders containing "screen" and each row is matched), and posts nothing after it. The source switches itself on once photo access
is allowed, unless a consent for it was ever recorded (`SourceSwitches.keepScreenshotsByDefault`, at unlock and on coming back to
the front). For a memory that "Start" made, the screenshots already on the phone are offered once, and brought in only on yes
(`PastScreenshots`, D417). Each screenshot gets a random key (`sourceKey`); a note or voice note carrying it (`attachTo`, from the pill's
screenshot mode, `QuickCaptureActivity.forScreenshot`, which nothing opens since D416 removed the "Screenshot kept" notification)
joins the screenshot's item (`ShotNotes`, in `MemoryStore.capture`).

A capture that carries a `sourceKey` (a calendar instance: `calendar:<calendar>:<event>:<start>`; a notification:
`notification:<package>:<key>:<content hash>`) updates the item with the same source
and key instead of adding one; `items.source_hash` makes an unchanged re-import a no-op. Facts a source states itself (an event's start,
end, place and attendees) are an extraction with the extractor `source:calendar`, which re-running the rules leaves alone.
`CalendarSync` imports a window and forgets the instances of that window that the calendar no longer has (without compacting at
once). An item forgotten on its own leaves the hash of its source key in `source_tombstones`, so its source does not bring it back.

Calls and places (D140 to D146) are captured directly (`MemoryStore.capture`, while unlocked) as items of kind `call` and `stay`,
each with a row in `calls` or `stays` written in the same transaction (`LocalSources.write`); `places` holds the places the person
named. `CallLogReader` (no Android types) reads from a cursor in `meta`; `StayDetector` (pure, :core) turns the fixes of `FixBuffer`
(sealed files in `files/places`, opened only while unlocked) into stays. `MemoryStore.local` (`LocalSources`) has the naming
candidates, `between(from, to)` (calls and stays of a time range, for the brief's day), call-back candidates, and delete by range or
place. `LocalOnly` keeps both out of Cosmos Link and the AI role (D142). Pauses (`PauseBook`, D146) are in the plain preferences.

## Data model (v1)

`events` (append-only; a re-import adds an `update` entry), `items` (with `source_key`, `source_hash` since schema 2; `auto_title`,
`auto_summary`, `gist_v` and the person's own `summary` since schema 5; since D418 `auto_title` is the plain first line and
`auto_summary` stays empty; `pinned`, 0 or 1, since schema 11, D419),
`source_tombstones` (schema 2), `transcripts` (schema 3: the origin of a voice note's text), `calls`, `places`, `stays` (schema 6), `attachments`, `extractions`, `entities`, `entity_aliases`, `links`, `commitments`,
`embeddings`, `items_fts`, `cards`, `audit`, `capture_consents`, `link_consents`, `metrics`, `jobs`, `meta`, `image_expiry`
(schema 8: a screenshot's full image kept on purpose or removed, D190, D193). Every derived row
points back to the event or item it came from (`provenance`) with a `confidence` and a `user_state`
(`auto | confirmed | corrected | rejected`, and on a commitment also `kept`, a to-do the person wrote, schema 9, D285), so a correction survives re-extraction and a rejected fact stays rejected.

## Ingest and extraction pipeline

1. A source writes a sealed envelope (works locked). 2. On unlock, the envelope is opened and an `events` row plus an item
are written in one transaction. 3. A job queue (`jobs` table) holds work: `extract` (rules, immediate), `ocr`, `transcribe`,
`embed`, `digest` (Atom's, only while Engram is open in the foreground, D390). Heavy jobs run on demand or while charging, and only
while unlocked. 4. Extraction output are rows with provenance;
the graph and cards are recomputed from them.

## Screenshots: kept from every folder, read within a week (D191, D192, D195, D416)

A screenshot is kept with its full image and a small preview made at capture (`ThumbnailMaker`: 256 px on the long edge, WebP or JPEG
at quality 60, an attachment of kind `thumb`, encrypted like every file). Its OCR job is read while charging (`OcrJobService`, 4204)
or on "Read now", the newest of the last two days first, then the backlog, longest waiting first (`ScreenshotBacklog.order`).
`ScreenshotBacklog.backlog(now)` says how many wait, how many were taken five or more days ago, and how many failed; the health report
shows "n screenshots have waited 5 days for their text" from five days on, with "Read now" (or Reading files when no reading model is in),
and failed readings with "Read again". `ShotsJobService` (4230, charging and battery not low, armed at unlock when needed, cancelled
at lock) makes the previews of older screenshots (`PreviewSteps` tells a picture that cannot be decoded, remembered as a failed
`preview` job, from a failure that may pass). Nothing offers to remove a screenshot or its image (D416): the review of old
screenshots, its Home suggestion, the night review's line and "Keep this image" are gone. `ImageExpiry` and `ExpiryCandidates` stay
in `:core`, unused by the app, for the retention rule of the plan (docs/plan.md, section 1); an image removed before D416 still
shows "Image removed on <date>; text kept" (`ImageExpiry.state`).

## Search

Candidates: FTS5 (BM25, unicode61 with diacritics removed, plus a trigram-ish prefix match for Hinglish spelling variants) and
cosine similarity over in-memory vectors. Fusion: reciprocal rank fusion, then a recency boost and a boost for items linked to
entities named in the query. Each result carries a snippet and the reason it matched. The full-text row holds the item's text and
the text read from its pictures, its titles and the person's summary, and (`extra`, D418) what Atom wrote of it: its digest's title
and summary and Atom's to-dos; the facts the rules found are no longer in it. The vectors are made as before.

## Attention budget

No notification is posted for activity. Engram posts two kinds: a reminder the person set on an item (D104: an inexact
`AlarmManager` alarm, `ReminderReceiver`, one generic line), and at most two scheduled briefs a day, the morning brief and the night
review (D160 to D169), each with its own switch and time, private on the lock screen, never with calls or places in its text. Cards live in Home's "For you" and in Cosmos Link `cards.list`.
Low-priority items (below a threshold) are grouped in a "later" list. On Home, "For you" is ordered by what matters to the person
(D170): the order changes and each thing says why, but nothing more is shown or pushed because of it. Counters of cards shown, acted on, dismissed and
prepared-while-quiet are kept per day and shown in Settings > Privacy.

## Screens (0.2.0)

```
 first run: "Start" ──► Vault.create() (backup words kept sealed, D100) ──► Home ──► Android's photo request ──► (allowed) "Bring in earlier screenshots?" once (D417)
            "Restore from a backup" ──► restore screen
 Home ─┬─ search field (both tabs)
       ├─ For you: health line (when a source looks stopped ──► its fix, or "Keep Engram running"), backup card (from the day after Start, until saved or dismissed), cards, dates found in captures, open promises
       ├─ Captures: kind tiles (Screenshots, Pictures, Voice, Notes, Shared: a count and the newest picture or a glyph; a tap filters, a second tap shows all, D330), every capture by day (capture tiles); search results as `CaptureRow`s (picture or kind icon, title, line, source, date and time)
       ├─ Today's brief (sun) ──► Brief: the morning brief until 16:00, then the night review; each line: why, its source, Done | Not a loop | Not important | Tomorrow;
       │    the day's line ──► Captures; "N more in Tasks" ──► For you (D340)
       └─ Add ──► capture pill: words | microphone (tap, or hold "+" or the mic) | Picture (+ words in the same item)
 Item: picture or voice, title, summary, pills (source, date, facts; a person ──► search for them), text ──► Add to calendar | Remind me | Open link
       | Share | Edit (title, summary, text) | Open in Atom ──► "Why Engram noticed this" (folded; a person ──► search, ⋯ About someone else | Not a person | Forget them, D341) ──► Forget
 Settings (gear):
   You: What matters to me | Morning brief and night review (switches, times, lines or counts)
   What Engram keeps: Sources | Screenshots (reading their text) | Calls and places
   AI: AI and reading (Atom's status, Use Atom's AI, reading lines ──► Reading files)
   Safety: Backup (words, export, restore while empty) | Privacy (screenshot switch, numbers) | Lock
   Advanced: Other apps | Activity log;  Forget (red, last)
```

`NavState` keeps a destination (Home, Settings, or the new Memory screen, D419) and a stack of opened things (item, note, Settings page, brief), ids, dates and a brief's kind only,
saved with the Activity; a saved day, person or open loops page (gone, D340) is dropped when read. `MainShell` shows the list and
the opened thing side by side when the window is not compact (`WindowSizeClass`), else one at a time. The Memory and Note screens of the plan (section 5, screens 1 and 2) are built beside Home in `ui/memory` (D419): `MemoryScreen`
(`MemoryModel`: pinned notes, the newest, and its own `SearchModel`; Ask is `AiModel.ask`) and `NoteScreen` (one note read through
`ItemModel.detail`, its actions through `ItemActions`, the pin through `MemoryStore.setPinned`); they are opened from Settings, Extras,
and Home stays the start screen until a later change. The screens are split into a stateful wrapper and a stateless part (`HomeContent`, `ItemDetailContent`, `MemoryContent`, `NoteContent`, `CapturePillContent`,
`BriefContent`, `BackupContent`, `FirstRunContent`, `LockContent`,
`RestoreContent`, `RecoveryContent`, and each Settings page: `SourcesPage`, `PrivacyPage`, `LockPage`, `LinkPage`, `ActivityPage`, `ForgetPage`,
`CallsPlacesPage`, `ScreenshotsContent`, `BriefSettingsContent`, `SetupContent`, `MattersContent`, `AiReadingContent`, `ModelsContent`), which the JVM screenshot
tests draw (docs/screens). The Settings pages are built from `ui/common/SettingsBlocks.kt` (`SettingsPage`'s list page, `SettingsGroup`,
the rows, D220 to D224) and `ui/common/PageBlocks.kt` (the calm dialogs, D210); a Settings page's actions are an interface with no-op
defaults (`PrivacyActions`, `CallsPlacesActions`, `ShotsActions`, ...).

## Autonomy ladder

Suggest (a card with a reason), draft (text prepared inside Engram), act with one tap (an action that hands off to the system:
share sheet, calendar insert; the user taps send in the target app). The fourth step, acting alone under a user rule with undo
and a log, is not built.

## Export and restore

```
 Settings > Backup: Export ──► re-check (biometric / screen lock) ──► export root from the kept backup words, checked against the recovery wrap
          (typed and checked instead for a memory made by 0.1.0) ──► system picker (CREATE_DOCUMENT)
          ──► Exporter: header + STREAM-AEAD body (rows paged, files 64 KiB at a time) ──► the chosen document, closed
          ──► read back from the document and authenticated end to end (Exporter.verify) ──► audit row ──► "done, checked"
 First screen: Restore from a backup ──► system picker (OPEN_DOCUMENT) ──► type the words ──► header check ──► new vault (same words, kept; inbox held)
          ──► Restorer, one transaction: rows ──► re-analysis (facts, links, FTS, vectors) ──► cards + card states ──► files under new keys
          ──► every consent back off, every capture source off but typed notes ──► audit row ──► inbox released
          (source keys, forgotten keys, transcripts and read text come back as they were; models are imported again;
          calendar keys only match on the same phone: on a new phone the events are read again as new items)
          any failure: roll back, delete files, delete the new vault (reasons kept apart: unreadable, no room, damaged, ...)
```

Both run in a coroutine of the open session, in the foreground, with progress and cancel; no job, no service.

## Automatic backup

```
 Settings > Backup: Choose a folder ──► system folder picker (OPEN_DOCUMENT_TREE) ──► persistable grant kept (engram_backup prefs)
 app start, lock, folder chosen ──► job 4215 (charging, battery not low, persisted; delay from BackupSchedule.armDelay: midnight once
          done today, a back-off of 3 h to 24 h after failures, not armed while the folder cannot be reached)
 after a run ──► armed again only if BackupSchedule.rearmAfter (not after "Engram was open": the lock arms it; not after no access)
 job 4215, Engram locked ──► Backups.runSnapshot ──► grant? forget's tidying done? ──► Vault.lockedGeneration (close done, no journal) ──► AutoBackup.snapshot:
          clean what a killed run left ──► <name>.partial (named in the ledger first) ──► VaultSnapshot.write (allowlisted files,
          no key; Vault.stillLocked checked after every read; an unlock drops it) ──► closed ──► read back, VaultSnapshot.verify
          (SHA-256 per entry and whole) ──► rename to <name>.engram (or a checked copy) ──► rotate
 job 4215, Engram open ──► nothing (armed again at the next lock)
 "Back up now" (open) ──► job 4216 ──► Backups.run ──► AutoBackup.export (Exporter, Exporter.verify, same names and rotation)
 Restore from a backup ──► "ENGS"? Vault.restoreSnapshot (words open mk.rec ──► staged and checked ──► new mk.ks ──► db opens
          and passes quick_check ──► inbox.pub matches inbox.key ──► unnamed blobs deleted ──► sources off, apps unapproved)
          : otherwise the export restore
 Forget everything ──► new words (a new master key) ──► names of this set's backups kept ──► "Delete old backups now" deletes those
 Make new words ──► Vault.newBackupWords: close ──► KeyRotation.prepare (rotate.* beside the old keys, then rotate.ok) ──► finish:
          file keys wrapped again ──► SQLCipher rekey ──► inbox key pair, envelopes sealed again ──► words, mk.rec, mk.ks ──► open
          (cut off: finished by Vault.unlock / recover before the memory opens; no snapshot while any rotate.* file exists)
```

The folder is a `SafBackupFolder` (Storage Access Framework, by display name); the JVM tests use `DirBackupFolder`. A snapshot is
snapshot format 1 (docs/export-format.md); an export is format 1 of the export. Both restore through the first screen's "Restore
from a backup".

