# Engram threat model

Engram keeps what the user chooses to keep (and what the user lets it see) in one encrypted memory on the phone. This
document is written before the code it constrains. If the code and this text disagree, one of them is a bug.

> **Status:** design. This is the target the code is built and reviewed against; parts are not implemented yet. Statements about tests
> (`ForgetTest`, instrumented SQLCipher tests) describe tests that are being added with the matching code.

## What is protected

| Asset | Where it lives | Sensitivity |
| --- | --- | --- |
| Item text, titles, transcripts, OCR text | encrypted database | high |
| Original files (screenshots, photos, voice notes) | encrypted files | high |
| Graph of people, places, commitments, with provenance | encrypted database | high |
| Search indexes (full text, vectors) | inside the encrypted database; vectors also in memory while unlocked | high: an embedding can leak its text |
| Audit log, consents, usage counters | encrypted database | medium |
| The master key | in memory only while unlocked; at rest wrapped (Keystore, recovery phrase) | critical |
| The backup words (32 bytes behind the 17 words) | sealed in the vault under a key from MK; shown in Settings after a fresh screen-lock check (D100) | critical |
| Models (OCR, speech, embeddings) | plain files, SHA-256 checked | public |

## Who we defend against

1. **A thief or finder of a locked phone.** Disk is encrypted by Android; Engram adds its own layer so that unlocking the
   phone's screen is not enough to read memories without Engram's own unlock.
2. **Someone who borrows the unlocked phone.** App lock (biometric or device PIN) when the person turns on "Ask to unlock Engram"
   (off by default since D436, see "Opening Engram"), auto-lock, and, when the person turns on
   "Hide Engram in screenshots and recent apps" (off by default since D261), no content in the recents preview and `FLAG_SECURE`
   on screens that show memory. With it off, the recents preview shows the screen Engram was on when it was left.
3. **Another app on the phone.** No exported component serves data without a check of the caller's UID, package and
   signing certificate (Cosmos Link), and nothing at all is world-readable. No clipboard reads in the background. The doors
   that open a capture screen (the share sheet, the app shortcuts' `ShortcutActivity`) only ever write into the sealed inbox
   and return nothing ("Capture while locked", below).
4. **A copy of the app's data directory** (a backup, a forensic image of a powered-off phone, `adb` on a device with
   debugging allowed but a locked screen). Database and files are ciphertext; the keys are wrapped by the Android Keystore
   and cannot be extracted from that copy.
5. **The network.** Engram has no `INTERNET` permission. CI fails the build if the merged manifest or the APK declares it, or
   any permission that reads network state, or a network class appears in the release dex. There is no analytics, ad or crash-reporting SDK.
6. **Mistakes in our own code** that would turn captured text into commands. Captured text is data. It is never put into a
   prompt as an instruction, never executed, never used to choose a tool. (Any future language model sees it inside a
   clearly delimited data block and its output is only ever a *suggestion* that needs a tap.)
7. **Loss of the phone or its keystore** (factory reset, new phone; and, in the planned Strong lock mode, a lock-screen change). A user-held recovery phrase and an
   encrypted export restore the memory on another phone.

## Out of scope

- **A rooted or otherwise compromised phone while Engram is unlocked.** See "What root can and cannot do" below.
- **Android, the kernel, the TEE/StrongBox firmware and the hardware.** We rely on them.
- **The user's own screenshots of Engram**, and anything the user shares out of it.
- **Other Cosmos apps** after the user has approved them for a data class: they get what was approved.
- **Notifications Android redacts.** Android hides the content of sensitive notifications (one-time codes) from listeners, and apps
  can mark a notification secret. Engram does not try to defeat that and keeps nothing of such a notification (see "What Engram may
  notice"; the detection of Android 15's redaction is not verified on a phone).
- Side channels (timing, battery use, file sizes).

## Key hierarchy

```
 Android Keystore key "engram.wrap.v1" (AES-256-GCM; StrongBox when the phone has it, else the TEE; Engram reads `KeyInfo` and shows in Settings, Privacy whether the key is in secure hardware)
        │ wraps
        ▼
 Master key MK (256 bit random, created on this phone)  ──wrapped also by──►  Recovery key RK (from the 17-word phrase)
        │ HKDF-SHA-256, one label per use
        ├── db key      → SQLCipher raw key (the database file is ciphertext, page by page)
        ├── file key    → wraps each file's own random 256-bit key (the key itself sits in the database row)
        ├── inbox key   → wraps the private half of the sealed-inbox key pair
        └── (no other keys: caches are memory only)

 Phrase entropy ── HKDF("engram/recovery/v1") ──► Recovery key RK (AES-GCM key of the recovery wrap mk.rec, nothing else)
                └─ HKDF("engram/export-root/v1") ──► export root ── HKDF(salt = random export id, "engram/export/v1") ──► export key
                                                                    (one per export file; see below)
```

- **The master key is never stored in the clear.** At rest it exists only wrapped by the Keystore key and wrapped by the
  recovery key.
- **Unlock** = the user passes biometric or device-credential authentication (androidx.biometric), the app unwraps MK,
  derives the sub-keys, opens the database. **Lock** = zero the keys, close the database, drop the in-memory indexes. Lock
  happens by user action, on screen-off, and after the auto-lock delay (default 1 minute in the background).
  Locking never blocks the screen that asked for it: the vault is marked locked and no new work can start at that instant, and the
  database is closed and the keys are zeroed on the vault's worker thread as soon as the work in flight (a `VACUUM`, a capture being
  filed) lets go. So there can be a short moment, bounded by that work, in which the keys are still in memory although the app already
  shows the lock screen; an unlock that follows waits for the close, so the database file is never open twice.
- **Per-file random keys** make forgetting a file a *partial crypto-erase*: the file's key lives only in its database row, which is
  securely deleted and vacuumed. An old flash copy of that database page is ciphertext under the master key, so the erase is only as
  strong as the confidentiality of the master key plus the remanence of the flash.
- **Backup words (recovery phrase)**: 17 pronounceable words: 16 carry 256 random bits and one is a check word (no word list; see
  decisions D16). Since D100 the 32 bytes behind them are kept in the vault, sealed with AES-256-GCM under a key derived from the
  master key (`vault/words.sealed`), so they can be read only while the memory is open, and only while they still open `mk.rec` to
  the open master key. Settings > Backup shows them after a fresh biometric or screen-lock check; on a phone with no screen lock at all,
  after a tap (D20). **Anyone who has the unlocked phone and passes its screen lock can read them**, and with them open a copy of the
  memory anywhere (an export, or `mk.rec` from a copy of the data directory): before 0.2.0 nobody could, the owner included. A root
  process running as Engram's UID while the memory is open could read them as it can read everything else (see "What root can and
  cannot do"). While the words are on screen, and from the moment they are being read after the check, the window is secure
  whatever the screenshot setting (D435; before it, D100 allowed screenshots then), so screenshots, screen recording and casting show nothing, and no copy of the words lands in the gallery or a
  cloud. The screenshot watcher still skips every screenshot taken while the words were shown or within 30 seconds after (times only
  are recorded, in memory and in plain preferences), in case a phone ignores the flag. Pausing the app hides the words, so the recents
  picture is blank on every Android version. **Accessibility services can read the words while they are shown**: an accessibility
  service the person has enabled reads the screen's text whatever FLAG_SECURE says. Copy puts them on the clipboard
  marked sensitive on every version (Android 13+ hides it from the preview; keyboards that honour the extra keep it out of their
  suggestions) and clears the clipboard after 60 seconds only if it still holds Engram's clip; in the background Android does not let
  Engram look, so the clearing waits until Engram is in front again. A clipboard manager or keyboard app may already have kept a copy,
  and the clearing needs the process to live that long. **The words are Java Strings while shown, copied or typed**: they cannot be
  zeroed and stay in the heap until it is collected (the 32 bytes behind them are zeroed after each use; so is the key derived from
  them). A screen without a prompt to show fails the screen-lock check unless the phone has no screen lock at all. A vault made by
  0.1.0 kept no words: the person can type them to keep them, and they are kept only if they open `mk.rec` to the open master key.
  "Make new words" warns first that the old words stop opening this memory (exports and backups made before still need them). Forget
  everything replaces the words; deleting the vault deletes them. Since D139 both make a new master key, so the old words and an old
  backup's `mk.rec` open nothing made afterwards ("Automatic backup" below).
  Without the words *and* without the Keystore key the memory cannot be read by anyone, including us.
- **Keystore invalidation**: if Android deletes the Keystore key (factory reset; and, only in the planned Strong lock mode whose key
  requires device authentication, removing or changing the screen lock), the wrapped MK is useless. The backup words are the way back. The first run no longer makes writing them down a step (D100): a quiet
  Home card asks until the person says they saved them ("Not now" puts it away for 30 days), and the words wait in Settings > Backup. A person who never saves them loses the memory with the phone.

## Export and restore

The format is in `docs/export-format.md`; the choices are decisions D90 to D98.

- **What the file is.** One file the person saves where they choose, through Android's file picker (no storage permission). A short
  plain header (format, schema, the time of the export, a random export id, how the key is derived, a 16-byte key check value), then
  one STREAM-AEAD body under the export key, whose every chunk also authenticates the header. Visible without the phrase: that it is an
  Engram export, when it was made, its size. Nothing else. Inside: the items, their files, transcripts and text read from pictures,
  the hashes of source keys forgotten one by one, and every consent (all restored as off). Not inside: the OCR and speech models
  (plain public files outside the memory; imported again after a restore, D98).
- **Who can read it.** Anyone who has the file **and** the recovery phrase; nobody without the phrase (256 bits behind it, so the key
  check value does not help a guess). It does not need the phone, its Keystore or the app lock. That is the point of it (a lost
  phone), and the reason to keep the file and the phrase apart.
- **Making one.** The person passes the biometric or screen-lock check again. The export root is then made from the backup words the
  vault keeps (D106), checked against `mk.rec` and the open master key first; nothing is typed. A memory made by 0.1.0 that keeps no
  words has them typed, and Engram checks them by unwrapping its stored recovery copy of the master key and comparing it with the open
  master key (D91); only then does it open the picker. The export root (not the recovery key: a sibling from the same entropy under its own label,
  so the key of `mk.rec` is used for nothing else) is held in memory until the export ends and is then zeroed (also when the memory
  locks); derived key bytes are zeroed as soon as the AES key object holds its own copy. The file is written by a coroutine of the open
  session, streamed: nothing in clear text is written anywhere but into the encrypting stream that goes to the chosen document. Once
  the document is closed Engram reads it back from its place and authenticates every chunk and record before it counts the export as
  done; a cancel, a failure, a lock or a file that does not read back deletes the document. An audit row records that an export was
  written and checked (not where); it is written only after the read-back.
- **What cannot be zeroed.** The 17 words the person types (to export or to restore) live in a Compose text field as Kotlin `String`
  values, which are immutable: Engram drops its references when the dialog or screen closes but cannot overwrite them, and they stay in
  the process heap until the garbage collector reuses that memory. The same holds for the keyboard app's own buffers. Byte arrays made
  from the words (the entropy, the keys) are zeroed by Engram. This is a residual risk for an attacker who can read the memory of the
  running app, who could read the open memory anyway.
- **Restoring one.** Only into a new, empty memory (D92). The phrase is checked against the header before anything is made; then a new
  vault is created whose recovery wrap uses the same phrase, and the file is read in one database transaction. Damage anywhere
  (a changed byte in the header or body, chunks reordered, dropped or added, a file cut short at any point, an oversize part, a record out
  of order) rolls everything back, deletes the files written so far and deletes the new vault. The restored text is data: it is only ever
  bound as a parameter of an INSERT; derived data (search indexes, vectors, automatic facts, cards) is rebuilt by Engram's own analysis,
  not taken from the file. A value Engram does not know (an item kind, a sensitivity, a direction, a state, a file kind or type) is
  refused as damage, never read as a default, so a crafted file cannot lower an item's sensitivity. A restore never switches a
  capture source on: it sets every one off but typed notes, the share sheet and tile included, and never approves another app (D93).
  While it runs the new vault does not drain its inbox, so a share that arrives meanwhile waits sealed and is filed afterwards
  (D97). Replacing an empty memory by a restore from Privacy asks for the screen lock first.
- **While a picker is open** (or the screen-lock confirmation, where the biometric prompt cannot be used) the auto-lock waits up to two
  minutes even with "lock at once" (D95); screen-off still locks. When the picker answers while Engram is still in the background, the
  normal delay applies again from when Engram was left.
- **Not verified without a phone**: the Storage Access Framework providers (some cloud providers keep their own copies or versions of a
  file, and an unfinished file Engram deletes may survive there; a provider that hands back a cached copy on read-back would make the
  check prove less), the biometric re-check, the lock grace on a real activity stack, the "no file picker" path, a full disk during a
  restore on a real phone, and the SQLCipher side of a large restore (the JVM tests use plain SQLite; an instrumented test is compiled
  and runs on the emulators in CI).

## Automatic backup: keys and timing

Since D130 Engram writes a backup by itself into one folder the person picked once. This section is the design of its keys and its
timing; the decisions are D130 to D139.

**The owner's case decides the design.** The phone charges overnight, locked, and Engram locks when the screen goes off. A backup
that needs the open memory would almost never run. So the automatic backup runs while Engram is **locked**, and copies what is
already on disk.

- **While locked, the vault on disk is already ciphertext, and already opens with the backup words alone.**
  - `engram.db`: SQLCipher, every page encrypted and authenticated under the db key (from MK).
  - `blobs/*`: AES-256-GCM STREAM files, each under its own random key, wrapped by the file key (from MK) in its database row.
  - `vault/inbox.key`: the inbox's private key, sealed under the inbox key (from MK); `vault/inbox.pub` is its public half, plain.
  - `vault/mk.rec`: MK wrapped under the recovery key RK = HKDF(entropy of the backup words, `engram/recovery/v1`). It is on disk in
    **every** vault since 0.1.0, including vaults that keep no words.
  So the words open `mk.rec`, MK opens everything else. A locked-time job copies these files, byte for byte, into a **vault
  snapshot** (docs/export-format.md, "snapshot format 1") in the folder. **It uses no key at all and adds no key at rest**: nothing is
  derived, unwrapped or written that was not already on disk. The rejection of "a second key at rest" (keeping the export root or MK
  for a locked job) does not apply here: `mk.rec` is the existing recovery wrap, the same one a copy of the data directory already
  holds, and a snapshot holds nothing a copy of the data directory does not. What changes is *where* that ciphertext also lives: in
  the person's folder, where their sync app or cloud may copy it.
- **Never in a snapshot**, by an explicit allowlist (`SnapshotFormat.allowed`, with a test): `vault/mk.ks` (the Keystore wrap, of no
  use on another phone), Keystore aliases (they are not files), the plain preferences, `vault/words.sealed` (a restore seals the typed
  words again), `vault/vault.ok`, the files of a change of key (`vault/rotate.*`), the database's journal or WAL, temporary files
  (`.tmp`), **the inbox's envelopes** (waiting or set aside) and their try counters, the models, and everything else. Only
  `vault/mk.rec`, `vault/inbox.pub`, `vault/inbox.key`, `engram.db` and `blobs/<id>` are copied. Envelopes are left out because they
  are the one part anyone can make: they are sealed to `inbox.pub`, which is plain, so an envelope in a backup proves nothing about
  who wrote it (D131). Captures made while locked are filed at the next unlock and are in the backups after that. The same
  holds for location fixes buffered while locked (D141, `files/places/`, also sealed to `inbox.pub`): they are not in the nightly
  snapshot; the stays made from them are in the backup made after the next unlock.
- **Restore with the words only.** On the new phone the restore screen takes the file and the 17 words. The words must open the
  snapshot's `mk.rec` (the first entry; a wrong phrase is told apart before anything is written). Then MK is wrapped by the new phone's
  Keystore (`mk.ks`), the typed words are sealed in as the kept backup words, every other file is put in place unchanged, and the
  database is opened (migrations run as at any unlock). `inbox.pub` must be the public half of the key `inbox.key` holds (a random
  probe is sealed to it and must open with the private key), or the restore fails: otherwise a swapped `inbox.pub` would have every
  later capture sealed to someone else's key. A file under `blobs/` that no attachment row names is deleted. Then, as for an export
  (D93), every capture source is switched off and no other app stays approved. Nothing of the old phone is needed: not its Keystore,
  not any file kept on it.
- **Integrity.** The parts authenticate themselves: SQLCipher's HMAC on every page, GCM on every file chunk, GCM on `mk.rec` and the
  inbox key; `inbox.pub` is checked against the inbox key. The container cannot carry a MAC: writing one needs a key, and a locked job
  has none. So someone who can change the file in the folder can **leave out or substitute whole parts with the same parts of another
  snapshot of the same memory under the same words** (an older database: an older state of the memory; an older attachment file, which
  must still match its database row's key and size); they cannot change a byte of any part without it failing to open, cannot add a
  capture (no envelopes are restored), and cannot read anything without the words. A restore checks every part and fails closed: the
  words must open `mk.rec`, the database must open and pass `quick_check`, every file an attachment row names must be there, the
  inbox key pair must match, and the per-entry and whole-file SHA-256 trailer must match. The trailer catches **corruption** (a bad
  copy, a cut-off sync), not tampering (whoever changes a part can recompute it); it is checked when the file is read back after
  writing and again at restore. The residual: a restore can be rolled back to an older state of the same memory.
- **Consistency.** A snapshot is copied only while Engram is locked and its database closed: the job waits for the close that the lock
  queued, and requires that no journal or WAL file is left next to the database (a lock checkpoints a WAL first; Engram uses the
  rollback journal, which a clean close removes). A generation counter is bumped by every unlock, recovery, creation, restore, change
  of key and deletion of the vault *before* it touches a file; the copy reads it at the start and checks it after every read. If
  Engram opens during the copy, the copy stops, its `.partial` is deleted, and it is tried again at the next lock. **An unlock never
  waits for a backup.** While a change of key is unfinished (`vault/rotate.ok` is there) no snapshot is taken.
- **New words cut off the old ones (D139).** Every snapshot carries `mk.rec`. If "Make new words" only wrapped the same MK under new
  words, the old words (or the old `mk.rec` from any old snapshot) would give the MK of every later snapshot. So "Make new words", and
  "forget everything" (which makes new words for the empty memory), make a **new master key** and change everything the old one
  reached: every attachment's wrapped file key is wrapped again under the new file key and the database is re-keyed in place
  (SQLCipher `rekey`, one transaction); the inbox gets a new key pair and envelopes still waiting, and the location fixes buffered while locked (D141), are sealed
  again to it; `mk.rec`,
  `mk.ks` and the kept words are written for the new key. The attachment files themselves are not encrypted again: each has its own
  random key, which after the change is only in the re-keyed database (wrapped under the new file key); a file that was in an old
  snapshot is already readable from that snapshot with the old words, and a file added later is reachable only through the new key.
  Tested on the JVM and on the phone: after the change, the old words and an old snapshot do not open a new snapshot, and the old db
  key does not open the new snapshot's database.
  **A crash at any point loses nothing.** The new keys are written beside the old ones (`vault/rotate.*`), then a marker; from then on
  the change only goes forward and is finished at the next unlock or recovery, from wherever it stopped (a JVM test stops it at every
  step). The new MK is kept in `rotate.back`, sealed under a key derived from the old MK, so either key finds it without the Keystore:
  if the Keystore key is lost part way, a recovery with the old words (before `mk.rec` was replaced) or the new ones (after) finishes
  it. The old MK opens everything until the re-key, which is one transaction (the file keys are wrapped again, with a marker row, in a
  transaction before it). The inbox's public key is put in place before its private key, so a capture sealed while locked between
  the two is sealed to the new key and opens once the change finishes (tested). No single bad item stops the change for good (which would
  keep the memory closed), and no passing failure deletes a good capture: set-aside envelopes are deleted; a waiting envelope or a
  buffered fix that is certainly damaged is deleted at once; any other failure on one item stops the change, to be tried again at the
  next unlock. After 3 stopped changes (counted on disk before each pass) the next is the last chance: an item that fails then is
  deleted, so the memory opens by the fourth unlock whatever the number of items. A full disk (at the start of the step, or one that
  fills during it, on any pass; such a stop does not count as a try) stops the change with "free some space" and never deletes an item. Deletions are noted in the activity log when the memory opens, even after a crash in between. The re-key needs free storage about the size of
  the database: it is checked before the change starts (new words are refused and the old ones keep working) and before the re-key;
  an unlock or recovery that cannot finish for want of space says "free some space" instead of failing as if the memory were damaged.
  A screen-off lock during the change still locks the memory once it opens with the new key; one that comes while the inbox is
  drained, before the change starts, cancels it (nothing is changed). No snapshot starts or goes on while a change is under way or any
  of its files is there. After "forget everything" the kept words are replaced only when the change succeeds. The "save your backup words" card on Home is brought back before the change starts, so a change finished
  later (whose words were never shown) still asks the person to write the new ones down. **Still true after new words:** backups
  and exports made before keep the old contents and open with the old words, until they are deleted (rotation, or "Delete old backups
  now" after "forget everything").
- **"Back up now"** (and nothing else) runs while Engram is open: it writes an ENGX export (D90) under the export root of the kept
  words (D106), read back and authenticated end to end with that root. The export root exists only for that run, is zeroed when it
  ends (a lock ends it at the next record), and is never written anywhere. A memory that keeps no words (0.1.0) cannot use "Back up
  now", but its automatic snapshots work, and open with the words the person wrote down.
- **When.** JobScheduler, "charging" and "battery not low", persisted across reboots; at most once a calendar day. The arming is a
  pure function in `:core` (`BackupSchedule`, tested): after a good backup the job waits until after local midnight; when it finds
  Engram open (or Engram opens during the copy) the run does not arm it again, the next lock does; when the folder cannot be reached
  it is not armed while it cannot (if Android still holds the grant, as for a drive unplugged for a while, the next lock or app
  start arms it again behind the back-off; if not, only choosing a folder again does); after any other failure it waits 3 hours, then 6, 12 and at most 24, so a
  copy that keeps failing is not started again and again while the phone charges. No polling, no wake lock, no foreground service, no
  network, no notification. Settings > Backup shows "Last backup: N days ago" (`BackupHealth.lastBackupAgeDays` in `:core`, also part
  1's health hook).
- **Forget and snapshots.** The database runs with `secure_delete` on, and a forget deletes rows, merges the full-text index and runs
  `VACUUM`, so a forgotten item's text is not in the database's pages, free pages included. Before the database is closed at a lock,
  a compaction that could not finish earlier is run again, and any WAL is checkpointed and truncated. One put off for the charger is
  run then when the phone is charging, **and always when a backup folder is chosen**. If one still cannot finish (no room for
  `VACUUM`), a flag is kept in the plain preferences and **no snapshot is taken** until a close finishes it (Settings says the backup
  waits for the forget's tidying; "Clean up now" on the Forget page runs it). A forgotten file is simply absent. An instrumented test
  forgets an item, locks, takes a snapshot and decrypts every page of the copied database with the test's key: the text is not there
  (and it is there in a snapshot taken before the forget).
- **Forget and the folder.** A forgotten item is in no backup written after the forget. The backups written before keep it until they
  rotate out: the last N good backups are kept (3 by default), and an older one is deleted only after a newer one was written and
  checked, so a backup taken before a forget is gone after N more good backups (N days at the earliest). A backup whose name is dated
  more than a day ahead (a clock that was wrong) counts as the oldest, so it cannot hold a place for ever. After "forget everything"
  Engram notes the exact names of this set's backups in the folder at that moment and offers "Delete old backups now", which deletes
  exactly those (after "Make new words" too: they open with the old words) (never "everything before a time": the phone's clock may have moved). **Out of reach:** copies the person's sync app or
  cloud keeps (versions, a trash), backups of another set in the same folder (made by another phone, or by this one before a restore
  or after the vault was deleted: Engram never deletes files it did not write), and a folder Engram can no longer open.
- **Who can read a backup.** Anyone who has the file **and** the backup words in use when it was made (256 bits behind them). A
  snapshot also shows, without the words, the number and sizes of the attachment files and the time ordered ids in their names, the
  database's size and the header (schema, time, set id): what a copy of the data directory would show. An export shows only its size.
  The folder is the person's choice: any app that can read it gets the encrypted file. Engram itself never uses the network.
- **Without the words a backup cannot be opened.** Settings > Backup says so plainly while the person has not said they saved them.
  After "Make new words" or "forget everything" (which makes new words), new backups open with the new words only; older backups only
  with the old words (the "Make new words" warning says so).
- **What is plain, on the phone.** A preferences file of its own (`engram_backup`): the folder's address as Android gives it (a
  content URI that can name the folder), the name, time, size and duration of the last good backup, the last failure (a word), its
  time and how long that run took, the number of failures in a row and the time before which no retry is made, whether the folder must
  be chosen again, why old backups are offered for deletion, whether a forget's tidying is still pending, how many to keep, a random 8-hex "set" id, the name of a file being
  written, and the names of the backups that were in the folder at the last "forget everything". No content and no key; backup file
  names hold only the set id and a time.
- **Never a half file under a backup's name.** A backup is written as `<name>.partial`, closed, read back from the folder and checked
  (an export: authenticated to its END record with the export root; a snapshot: its structure and SHA-256 trailer, against the
  hashes of the source files taken while copying), and only then renamed to `<name>.engram`; then the oldest beyond N are deleted.
  The name being written is noted first in the preferences; a `.partial` of this set, or the noted file, still there at the next run
  (the process was killed) is deleted first. A folder whose app cannot rename gets a copy under the final name, read back and checked
  again before the `.partial` goes. A folder app that renames the file to a name Engram cannot read as its own fails the run and the
  file is deleted.
- **A copy is not resumed.** Android stops a job after about 10 minutes. A stopped copy is deleted and shown as "stopped after N min";
  the next one starts from the beginning after the back-off above, so a memory too large to copy in one run fails at most a few times
  a day and says why, instead of copying again and again. Resumable or incremental copies are the next step if this happens (D137).
- **Not verified without a phone**: the folder picker and the persistable grant on the owner's phone (an SD card or USB drive that is
  unplugged, a grant after an update of the folder's app); which providers support rename (the copy path is tested on the JVM only);
  how a sync app treats a `.partial` while it is written (Syncthing may copy it, encrypted, before the rename or the delete); whether
  a cloud drive app's provider hands back a cached copy on read-back; whether MagicOS runs a persisted charging job of an app it stops
  quickly, overnight, as Android promises; how long a job may run there, and how long a snapshot of a real two-year memory takes (D137
  is an estimate); how long the SQLCipher re-key of "Make new words" takes on a database of a few hundred MB (it runs while the
  memory is closed, with a progress indicator on the Backup words page; a crash or a killed app part way is survived). The instrumented
  tests (snapshot of a real SQLCipher vault restored with the words only, forget then snapshot with every page decrypted, an unlock
  during the copy, new words then the old words against a new snapshot) are compiled here and run on the emulators in CI.

## Capture while locked: the sealed inbox

A capture source (share sheet, Quick Settings tiles, app shortcuts, screenshot watcher, notification listener) must work when Engram is
locked, but a locked Engram has no keys in memory. So:

- At setup Engram creates a P-256 key pair. The **public key** is stored in the clear. The **private key** is wrapped by the
  inbox key (derived from MK) and so is only usable while unlocked.
- A capture while locked writes a **sealed envelope** with ephemeral-static ECDH + HKDF + AES-256-GCM (ECIES). The writer
  can encrypt but never decrypt: it is **write-only**. The envelope file name is a time-ordered id ending in `.env`, or `.n.env`
  for a notification (so notifications can have their own share of the inbox); the name, the size and the file time are its only
  metadata.
- On the next unlock Engram opens each envelope, ingests it into the database (the event log gets the item), and deletes
  the envelope file.
- The lock screen shows **how many** captures are waiting (a count of envelope files, never their content), so anyone who sees a
  locked phone can see that something was captured, and roughly how much, but not what.
- Anyone who can write into the inbox directory (on a rooted phone) can add junk items; they cannot read anything. The capture
  source and the caller are inside the sealed payload, so the audit screen shows the real source once ingested. What stays visible
  outside is the file name (when it was captured, and whether it is a notification), its size and modification time. A swapped,
  truncated or reordered envelope fails authentication.

## The capture pill from outside the app: tiles and app shortcuts (D290 to D293)

The quick note (`QuickCaptureActivity`) is the capture pill shown over the lock screen. It is **not exported**: only the two Quick
Settings tiles (Note, Record) and `ShortcutActivity` open it, with an explicit intent that carries a mode (`note`, `record`,
`picture`) and where it came from (`tile` or `manual`), nothing else.

- **`ShortcutActivity` is exported**, because a launcher must start the app shortcuts (Note, Record, Picture), so **any app can start
  it with any intent**. It reads one string extra, `mode`, which must be exactly one of the three (anything else, or an extra that
  cannot be unpacked, opens nothing); it reads no data, clip, other extra or flag, and starts the pill with a new intent, so nothing
  of the caller's intent, URI grants included, reaches it. It has no window, keeps no history and returns no result. Tests:
  `ShortcutRequestTest` (JVM: the parsing, and a hostile intent with data, a clip, URI grants, a claimed tile source and shared text
  gives a pill intent with only the mode and `manual`), `CaptureInstrumentedTest.aShortcutOpensThePillWithItsModeAndNothingElse`
  (compiled here, run on the emulators).
- **What another app can do with it:** open the pill over whatever is on screen, the lock screen included, in any of the three
  modes. In record mode the microphone starts at once if Engram may use it and voice notes are on. That is visible: the pill with its
  red dot and clock, and Android's own microphone indicator. A recording ends when the pill is left (it is kept, like any leaving of
  the pill) or by Discard. What is recorded or typed goes only into the person's own sealed inbox (source `voice`, `manual` or
  `camera`, actor `shortcut`, each under its own switch); nothing is returned to the caller, and the inbox cannot be read from the
  pill. The worst a hostile app gets is an unwanted recording kept in the person's own memory, which it cannot read, made in plain sight. Without the microphone
  permission nothing records: Engram's own explanation is shown first, as on any first use.
- **The tiles** are exported services protected by `BIND_QUICK_SETTINGS_TILE` (only the system can bind them; `manifest_check`
  requires it). They cost nothing until tapped.
- **The Picture shortcut** opens the system photo picker, which is not shown over the lock screen: Android asks for the unlock first
  (to be checked on the phone). The picture is read once, previewed, and sealed with the words on ✓; its bytes are zeroed when the
  pill closes.
- **Press and hold (D291)** adds no new reach: it records only while a finger is on "+" or the microphone inside Engram's own screen,
  and it never asks for the microphone during a hold (a hold without the permission records nothing and explains first).

## The home-screen widget (D400 to D402)

`CaptureWidget` puts two buttons, Note and Record, on the home screen. It is one more way to reach the same door as the app
shortcuts, and adds no new reach:

- **It shows nothing from the memory.** Its layout is two icons and two words from resources. It reads no capture, count, title or
  setting, so it looks the same while Engram is locked, and anyone looking at the home screen learns only that Engram is installed.
- **It passes only the mode.** Each button is a `PendingIntent.getActivity` with `FLAG_IMMUTABLE` on an explicit intent to
  `ShortcutActivity` with one string extra, `mode` (`note` or `record`), exactly what the app shortcuts send. The launcher holding
  the pending intents can neither fill in nor redirect them. `ShortcutActivity` then opens the pill with the mode and `manual`, as
  above. What another app could do through the widget, it can already do by starting `ShortcutActivity` itself.
- **It does nothing between taps.** `updatePeriodMillis` is 0 and `onUpdate` only sets the two pending intents: no polling, alarm,
  job or service. Its receiver takes only `APPWIDGET_UPDATE` and is not exported: the system's AppWidget service reaches it as the
  system. `manifest_check` fails the build if the widget or the pill is ever exported. No new permission.
- Tests: `CaptureWidgetTest` (Robolectric), `CaptureInstrumentedTest.theWidgetIsInstalledWithNoUpdatePeriod` and
  `theWidgetsButtonsOpenThePillInTheirModeWithNothingElse` (compiled here, not run: no emulator), `test_manifest_check.py`.
- **Not verified on the phone:** the MagicOS launcher preview and resize, the pin request from Settings > Sources on MagicOS's
  launcher, and that the system binds the unexported receiver there as on stock Android.

## After a screenshot: nothing posted, and the note for it (D320 to D322, D416)

- **Nothing is posted after a screenshot (D416).** The "Screenshot kept" notification and its channel are gone; an older install's
  channel is deleted at start. A screenshot is kept from any screenshot folder (`ScreenshotFolders`): a picture saved in another
  folder, including a chat app's copy of a screenshot someone sent, is not read. The source switches itself on once photo access
  is allowed (D416), from that moment on, and never against a recorded choice: switched off, or kept off by a restore, it stays off.
  With it on, every screenshot taken is read, including one of a chat, a bank page or a code; what is sensitive in it is handled as
  for any capture (D410 to D413). A screenshot taken while the backup words are shown is still skipped (D100).
- **The pill's screenshot mode has no way in now.** What follows describes `QuickCaptureActivity.forScreenshot`, kept for a later
  way in; nothing opens it since the notification went. An intent to it must be explicit, and `QuickCaptureActivity` stays not
  exported, so another app cannot open it. The screenshot's key and media
  row are the only extras; the pill accepts a key only in the watcher's form, and `ShortcutActivity` (exported) never passes one, so
  no other app can attach a note to a screenshot or learn a key.
- **The key says nothing.** `shot:` and a new id (its time and 80 random bits), stored as the item's `source_key` inside the encrypted
  database and in the sealed envelope. The waits for a screenshot (D320) are `meta` rows with a hash of the key and the note's id, no
  content; they go when the note is forgotten (or joins) and with a full forget, and are not exported.
- **The pill over the lock screen shows no screenshot.** The thumbnail is read from the media database (with the photo access the
  source already has) only while the keyguard is not locked. A pill opened while unlocked can stay on screen over the lock screen,
  so the picture is dropped when the screen goes off (`ACTION_SCREEN_OFF`, listened to while the pill is started and aimed at a
  screenshot, also one it was aimed at after it opened), when the pill stops, and when it starts or resumes over a locked keyguard;
  it is read again at the unlock (`ACTION_USER_PRESENT`, D326). The late read is set on the main thread, so a picture hidden meanwhile
  never comes back by itself. Words typed in it stay, as in any pill over the lock screen: the person typed them, and the pill never
  hid them. What is typed or recorded there goes into the sealed inbox like any pill capture, under its own switch.
- **Words go only where they were written (D325).** An offer for another screenshot never moves what an open pill holds onto that
  screenshot: it is kept first for the screenshot it was written for, or as a note of its own, then the pill starts empty.
- **A changed note is not merged away.** A note that waited for its screenshot and was changed meanwhile (a to-do, a judged fact, a
  reminder, a mark) stays on its own; a join never drops what the person did.
- **Forget.** Joined words and recordings belong to the screenshot: forgetting it (or the screenshots source) removes them, the moved
  recording's file included (`ShotNotesTest`). The note's own item is removed when it joins, with everything derived from it.
- **Not verified without the phone:** the peek without sound, the 20 s timeout, MagicOS's handling of a new channel, the public
  version on the lock screen, the actions opening the pill over the lock screen, the screenshot's picture leaving the pill at power
  off, and an open pill being reused.

## Data at rest

- **Database**: SQLCipher 4 (AES-256-CBC with HMAC-SHA-512 per page, as built into the library), keyed with a raw 256-bit
  key derived from MK, `PRAGMA secure_delete = ON`. Full-text index (FTS5) and embeddings are tables of this same encrypted
  file: there is no second, unencrypted index anywhere.
- **Vector search** is brute force over embeddings loaded into memory after unlock (tens of thousands of items fit in tens of
  megabytes). No native extension has to be loaded into the cipher, so there is nothing for the encryption to conflict with.
  The in-memory copy is zeroed on lock.
- **Files**: AES-256-GCM in 64 KiB chunks (a STREAM construction: each chunk's nonce carries its index and a last-chunk flag,
  so reordering and truncation are detected), one random key per file.
- **Not encrypted by us, on purpose**: model files (public), the Android-side name of the package and the size of the
  database file. And, in plain app preferences, so that a share, a tile tap or the notification listener can refuse while locked: an
  on/off flag per capture source and one flag per app that is switched on in the notification list (so the package names of those
  apps are readable there; an app switched off, and every app when the notification source is forgotten, is removed from the copy),
  refreshed from the database at every unlock and after every change of a consent, so the copy never lags the real setting; the lock
  settings, whether onboarding is done, whether a system permission was asked for once, and which source's access flow is waiting in
  Android's settings (a source name, nothing else); and the position of the screenshot watcher (the time and media id of the last screenshot seen, which
  reveals that a screenshot was taken at about that time, not what it shows). Which calendars are read is not in plain preferences.
  Names of inbox files and attachment files are time-ordered ids, so names and file times show when something was captured; an inbox
  file's name also says whether it holds a notification (see "Capture while locked"). Plain preferences also hold the number of waiting
  notifications the inbox dropped to make room (a count, shown in Settings, reset when the notification source is forgotten).
- **Text read from pictures** (OCR) is stored in the `recognized_text` table of the encrypted database, indexed in the same
  FTS5 table and embedded like the item's own text, and deleted with the item.
- **Backups**: `allowBackup=false` and data-extraction rules exclude everything from cloud backup and device transfer. The
  only ways data leaves are the user-initiated encrypted export (above), written to a place the person picks, and the automatic
  backup into a folder the person picked (a copy of the vault's own ciphertext, or an export; see "Automatic backup").

## Imported models

Model files are public and not secret, so they are stored unencrypted in `noBackupFilesDir/models` (no backup) and deleted with
the memory. They are not data, though: a model is **code-like input**. Its graph decides what the runtime computes on
decrypted pictures and audio inside Engram's process.

- **OCR and speech files go through the same import (D79).** The speech code opens only the import's checked, content-addressed
  files (`<id>-<16 hex>.<format>` in that folder, names the inventory gives from its record and checks against the entry, so no name
  can lead outside it); there are no speech directories and no unpinned side file any more (`whisper.json` is gone, D80). The
  start-up clean-up deletes only plain files the record does not name.

- Of the imported files, only ONNX Runtime 1.28.0 parses a model file, and only files of an id in the pin table, of the format the entry names, under
  its size cap. Text files are checked to be UTF-8 at import; character lists are read as UTF-8 lines, at most 50,000 lines of at
  most 16 characters each; the speech tokenizer and generation settings are parsed by kotlinx.serialization's JSON parser (at most 8 MB
  and 256 KiB, the tokenizer's ids bounded, D58). No other parser touches imported files; nothing in them is run as code by Engram.
- A pinned entry is accepted only when the size and SHA-256 match exactly. An unpinned entry (none in this version, D386; the path stays for a future entry)
  needs the user to compare the hash with the publisher's page and type its first 8 characters; that acceptance is recorded
  and visible in Settings, Models and the audit log. The hash is computed again just before the file is switched on, and again
  just before a model is opened (once per file per process, D82), so bytes changed in place after the import are not parsed.
- **Where a pin comes from (D380 to D382).** Each entry names its file at a fixed commit of its publisher's repository. Pins are
  measured only by the manual Models workflow on GitHub's runners (`.github/workflows/models.yml`), which checks each download
  against the publisher's own API and against any existing pin, and are copied in by the owner in a reviewed change; the workflow
  has a read-only token, pins every action to a commit and writes nothing to the repository. The pin therefore says "the file this
  publisher served at this commit when the owner measured it", not that the file is benign: a publisher's account or a commit could
  be bad from the start, which a hash cannot catch. The app itself still downloads nothing.
- A speech model's files are compared with each other when first opened together (D83: encoder width, the decoder's layers and
  heads, the tokenizer's ids and languages, from the sessions' declared shapes), so files of different models do not run together.
  This is a check against mistakes, not against a hostile file: a crafted file can declare any shapes.
- One kind of model work at a time (D81): Whisper and the OCR models are never loaded together in the process, which bounds the
  native memory a run can take (an availability measure; a crash or kill loses no data, every try is counted on disk first).
- What a malicious or broken model could do: crash Engram or exhaust its memory (pictures are decoded at most 2000 pixels on
  the long side, long screenshots one band at a time; out-of-memory during a reading is caught, and a picture gets 3 tries);
  produce wrong or planted text, which then
  is searchable and feeds extraction and cards like any other captured text and is treated as data, never as instructions;
  exploit a bug in the ONNX Runtime parser or kernels, which would run in Engram's process with access to the unlocked memory.
  It cannot send anything anywhere: Engram has no INTERNET permission, and the 1.28.0 runtime has no uploader (checked by the
  manifest and dex scan in CI). Custom operator libraries are never registered, so a model cannot ask ORT to load native code.
- A recogniser whose output does not fit its character list is refused rather than decoded, so a mismatched pair cannot store
  plausible-looking shifted text.
- A screenshot whose reading failed after every try is said in the health report until the person chooses "Read again" or "Leave
  it" (D191). "Leave it" is a mark on the job on this phone: jobs are not exported, so after a restore the screenshot is queued for
  reading again and, if it still fails, is said once more. That costs a second "Leave it", never the picture or its text, and a
  picture made to fail cannot stay out of the report on a new phone.
- While a picture is being read its decrypted bytes and pixels are in memory; the encoded bytes, the pixel arrays (whole picture,
  bands and crops) and the detector input are zeroed after use, the Android bitmaps are recycled (their memory is not cleared by
  us). A reading stops between boxes when the memory locks.

## Forget

Forgetting an item (or a person, or a whole source) deletes, in one transaction, the event-log entry content, the item, its
extractions, graph links that exist only because of it, commitments (the to-dos written by hand on its page too, D281), cards, embeddings, full-text rows, text read from its pictures and the attachment
rows with their keys (a screenshot's small preview is one of them, and its kept-or-removed row goes too); then deletes the files; then runs `VACUUM` and the FTS5 `optimize` so no page keeps the old text. The
in-memory vector index and every cache is purged. Captures that were made while locked and are still waiting in the sealed inbox are part of what is forgotten: "forget
everything" deletes every pending envelope, and "forget a source" opens each pending envelope with the inbox key (the source is
inside the sealed payload; the file name only says whether it is a notification) and deletes those from that source; envelopes that cannot be opened are left for the
next drain to reject. A calendar event that was deleted from the calendar is forgotten the same way at the next read, except that the file is not
compacted then (that would rewrite the whole database at every opening): compaction is noted as due and runs at the next forget the
person asks for, or at an unlock while the phone is charging; until then the deleted rows are zeroed in place (`secure_delete`) but the
full-text index may keep fragments, encrypted. A calendar event forgotten on its own leaves a SHA-256 of its source key (calendar,
event id and start) in the encrypted database, so the next read does not bring it back; those hashes go when the calendar source is
forgotten. The hashes go into an export and come back with a restore, but the ids are the phone's own: restored on another phone, the
same event has other ids, so a forgotten event can be read in again there (not verified on two real phones). A kept notification carries a source key too (its app, Android's key for it and a hash of its title and text), so one
forgotten on its own is not kept again when its app posts the same notification after Engram's process restarted. Forgetting a
source deletes these hashes and its consent rows before the file is compacted, and is audited even when there was nothing to forget.
Forgetting the notification or the calendar source also switches it off and removes its list of apps or calendars, so
nothing returns on its own. What matters to the person (D170 to D173) follows a forget: the taps of "Not important" and "More like
this" on a forgotten item are deleted with it; a forgotten person leaves the important list and the labels, and every tap that learned
about them is deleted; a forgotten source drops the labels of apps nothing is kept from any more; "forget everything" empties both
tables. Its engine is gone since D421; the forget does all of this in plain SQL, and its rows stay in the memory, exports and
backups until a forget (tests in `ForgetLegacyRowsTest`). The audit log records *that* a forget happened (not its content). **A forget does not reach an export file** made before it: Engram
handed that file over and cannot find it again. Settings, Backup says so next to the export button; old exports are the person's to
delete (D96). Tests
(`ForgetTest`) prove that after a forget the text appears nowhere in the database file, in the FTS tables, in the vector
index or in the files directory. Honest limit: flash storage may keep an old *encrypted* copy of a page or file until the controller reuses the block. For
files that copy is useless because its random key lived only in the deleted (and securely deleted, vacuumed) database row. For
database pages it is ciphertext under the master key, which is why the master key itself matters most.

## Cosmos Link (other apps)

- The provider is an exported, bound service. It does **no work for a caller it has not identified**.
- Identification: `Binder.getCallingUid()` is resolved to its packages; each package's signing certificate SHA-256 is
  compared with the pinned allowlist (`config/cosmos-trust.json`; release fingerprints come from repository variables at
  build time; a debug entry exists only in debug builds). Any other app must be approved by the user per data class on an
  Engram screen the other app can open but cannot click for the user.
- Every call made while Engram is unlocked (allowed or refused) is written to the audit log with caller, data class and time.
- **While locked** there are no keys, so no per-app approval can be read and no audit row written: a locked Engram accepts
  `memory.capture` only from callers on the pinned allowlist (sealed into the inbox with the caller recorded in the payload and
  audited at the next unlock) and answers every other call `locked`; those refusals are not logged.
- Anything that sends, pays, books or deletes needs a tap in Engram: such a call returns `pending_confirmation` and has no effect
  until the user confirms.
- The approval screen another app can open (`LinkApprovalActivity`) takes the caller from `getCallingPackage()` (never from extras),
  sets `filterTouchesWhenObscured` and hides overlay windows on Android 12+, so a window drawn on top cannot tap for the user. A
  malicious accessibility service is out of scope (see above). Its calm look (D244) changed only what it draws: these checks, its
  `FLAG_SECURE` and its answers are the same code as before, and the certificate digest is now never cut, even at a large font.
- Sensitive items are not returned to any app unless the user approved the `sensitive` class for that app, and never over a
  call made while Engram is locked. One rule decides every read (search, get, forget, open, cards): the exact class for the item's
  sensitivity must be granted; approving a read class also approves the ones below it, and turning one off turns off those above it.
- Text read from an item's pictures (OCR) is part of that item's text (D76): it is in the item's full-text row, so search
  snippets can quote it, and it falls under the same data class and grant as the item. It also raises the item's sensitivity
  (an OTP read from a screenshot makes the item sensitive), so a linked app without the `sensitive` class never sees it.
- Each message is bounded (256 KB; pages are cut on the real serialised size to 200 KB), and approved callers are paged through
  cursors that are signed per process and tied to caller, query and grants, with a ceiling of 500 results per query. A query is at most
  1 000 characters and a caller gets one search or card list at a time; `open` serves at most 32 MiB, four files at once, decrypted
  chunk by chunk, with a write timeout. These are limits on load, not on how much an approved app may read in total: an approved app
  can read everything it was approved for, slowly, and the audit log (every read counted per app) is what makes that visible.
- The log and the list of requests waiting for the user cannot be filled by a caller: refusals are written once per caller, class and
  minute, the log keeps 90 days and 20 000 rows, a caller has at most 20 requests waiting, and old requests are deleted.
- The buttons in Settings that run an app's request (forget, a card action) need a second tap in a dialog that shows Engram's own
  summary, and the screen ignores touches under another window and hides overlay windows (Android 12+).
- An app with the package name of a pinned Cosmos app but another signing key is turned away on the approval screen, and an app the
  user refused is not asked again. `done`, `dismiss` and `snooze` on a card, by an app that has the `cards` class, change the card and
  the item or promise behind it without a tap (like the user's own taps); anything that leaves Engram waits for the user.
- Package visibility on Android 11+ can hide a caller from the provider; the pinned apps are listed in `<queries>`, other callers rely
  on the system making an interacting app visible (documented, not yet tested on a device), and a caller that cannot be read is
  unidentified: it is refused, never trusted.
- A voice note's transcript is the item's text: search snippets and `memory.get` return it under the item's own data class and grant,
  with no separate grant (decisions D61).

## AI via Atom

Engram has no language model of its own. Since D110 it can ask Atom, the Cosmos suite's AI app, through the AI provider role of
Cosmos Link (spec/cosmos-link-v1-ai.md). **Atom does not offer that role yet**: until a release of Atom does, Settings > AI and
reading says "Atom isn't installed" or "Atom isn't set up for on-device AI", Ask and the card buttons are not offered, and only
"Open in Atom" (a plain share) works end to end.

- **On-device unless the person allows the cloud (D370, D371, D418).** Settings > AI and reading has "Use Atom's AI", on by default;
  it does nothing until Atom is on the phone and passes the checks below, and without Atom no AI is offered anywhere else in the app
  (D373). Under it, "Let Atom use a cloud model" is off for every install and after an update. Off, every request is
  `privacy: on_device_only`, so a provider that keeps the contract must answer with a model on this phone or refuse (`cloud_refused`,
  shown as "Atom isn't set up for on-device AI"), and an answer that says it ran in the cloud is not shown (`privacy_broken`). On,
  every request is `allow_cloud` (the owner's "Allow cloud with consent", D414): Atom may run the model the person chose in Atom, a
  cloud model included, and the captures sent then leave the phone through Atom, to wherever that model runs, under Atom's and that
  service's terms, which Engram cannot see or limit. Such an answer is shown and kept, and said to come from the cloud ("Answered by
  ... in the cloud", "Summary by Atom · in the cloud"). The switch changes where the model runs, never what may go: sensitive items,
  calls and stays are never sent either way (D142, D371). Turning it off stops every request made under it. Engram itself never
  opens a network connection: it has no INTERNET permission. Honest limits: whether a model ran on the phone is Atom's word in
  `where` and in `ai.info`, which Engram cannot check from outside; what keeps it honest is the pinned certificate of the suite's own
  app and the contract's "nothing kept, on_device_only honoured".
- **What leaves Engram.** Only on a tap (Ask, Draft reply, Summarize), and only: the task's fixed instructions, the question (at most
  1 000 characters), and at most 8 items with their id, kind, time and text (title, text, and the text read from their pictures or voice
  notes), packed into about 24 KB (each item cut at a character
  boundary, never inside a UTF-8 sequence or a grapheme, and marked `truncated`). Sensitive items, calls and stays are never sent,
  whatever the settings. Personal items go to Atom: the person's own notes and what other people wrote (notifications, messages,
  received items, anything with a sender), work included, may be sent with the switch on, `on_device_only` unless the person
  allowed the cloud (above). The pictures, audio and files themselves, the item's sender, app and
  people fields, and the audit log are never sent. Nothing is sent while Engram is locked: the requests run from the open memory.
- **Wrong or fake Atom.** The provider is found by its intent and meta-data, then its package must be Atom's pinned package and its
  signing certificate SHA-256 must match the pinned fingerprint (config/cosmos-trust.json, from the `ATOM_CERT_SHA256` repository
  variable in a release build). A release with no fingerprint trusts no AI provider. The check runs before binding and again after
  the connection, and Engram binds the checked service by explicit component. The identity is checked by package and certificate
  in the package manager, not by the UID behind the binder: Android gives the client of a bound service no API to read the
  service's UID. What is left is a package replaced between the second check and the call (a few milliseconds); an app can only be
  replaced by one signed with the same key, or by uninstalling and installing another, which drops the binding, so this needs root
  or the system, which are outside what Engram can defend (see "What root can and cannot do"). An app that takes Atom's package name with another
  key is shown as "not the real Atom" and never bound. A debug build of Engram also trusts the debug build of Atom
  (`io.github.namanwtf.atom.debug`) when it is signed with the same debug key; that entry and its `<queries>` line exist only in
  debug builds (BuildConfig.DEBUG_TRUST, checked in CI on the release dex and manifest).
- **The provider gets nothing more than the request.** For a tap's request Engram binds for that request and unbinds at once (and for
  `ai.info`: once per run of the app when the AI and reading page is shown with the switch on, and on "Check again", D373); such a
  binding never lasts more than 60 seconds (the digests' one binding for a batch is below), Engram stops waiting at its own deadline, and nothing polls or runs in the background. Once Engram stops waiting
  (deadline, Stop, a change of the setting, a lock) the exchange is marked abandoned before the unbind, and an abandoned exchange
  never sends the items, even if Atom answers `initialize` later (an instrumented test checks this). A provider that never answers
  can hold at most two threads of Engram (binder calls cannot be interrupted); it cannot make Engram wait past its deadline. Atom gets no Cosmos Link
  grant from this: it reads Engram's memory only through the classes the person approved for it, as before.
- **Prompt injection is bounded, not solved.** Items are untrusted text: the instructions tell the model to treat them as quoted
  material and never follow instructions inside them, but a model can still be steered by what it reads. What a steered model can do
  is limited by Engram, not by the model: the answer is plain text, shown and never acted on. Engram runs no tool, opens no link and
  makes no capture from it. Control and bidi-override characters are removed, the answer is cut to the task's limit, citations are
  kept only if they name an item that was sent and are read from `citations` alone (ids the model wrote into the text in brackets
  are taken out, D418), so a hostile answer cannot point at other items, and an answer marked as from the cloud is refused and shown
  as an error unless the person allowed the cloud. A draft reply is offered with Copy only; the person sends it themselves. A wrong answer is
  still possible and is labelled with the model that gave it ("Answered by ... on this phone").
- **What is kept.** Answers are not stored unless the person taps Save, which makes a normal typed note through the usual capture path
  (marked "from Atom") that forget treats like any other note; a saved answer made from what other people wrote keeps a reserved
  conversation key, so no person and no card is made of it. Every request that reaches the point of looking for Atom (answered,
  refused, failed or stopped) writes an audit row: provider package, task, number of items and characters, item ids, privacy mode,
  where the provider said it ran, and the result. The row is written before anything is sent and updated with the result; if the
  row cannot be written (Engram locked, or a database error), nothing is sent, and a row left "pending" by a lock says the items
  were sent or about to be sent. An item forgotten after the request was planned is not sent: the row is written only if every
  item still exists and may still be sent (not sensitive now, not a call or a stay; checked under the store's lock), and a forget after that marks the request so the client does not hand the
  items over; only a forget that starts while the items are already crossing the binder comes too late to stop them. The row
  holds no item text, no question and no answer. Item ids are ULIDs and carry the time the item was made, so forgetting an item
  removes its id from every AI row in the same transaction (the count of items sent stays). Other Cosmos Link audit rows hold
  counts, not ids.
- **Digests of captures (D390 to D397).** With the switch on, Engram also asks Atom for a title, a summary and up to five to-dos of
  each new or changed capture, by itself, without a tap, from the capture's words alone (no rule runs first, D418). The same rules
  hold: `on_device_only` unless the person allowed the cloud, never a sensitive item, a call or a stay, the certificate checked before and after binding and again before each request, an audit row before anything is sent, and
  a forget during the request stops the hand-over or, after it, drops the answer. What is new: the requests are not started by a
  tap, and one binding serves up to 20 of them. They run only while Engram is unlocked and its main screen is in the foreground, at
  most 20 each time it is opened, and the binding is let go the moment Engram goes to the background, locks or the switch is turned
  off (the run is cancelled; a request not yet handed over is never sent later). No alarm, wake lock, service or charging job asks
  Atom anything (D394), so a locked or closed Engram never sends a capture. Each request gives Atom a deadline of 60 seconds and
  Engram waits up to 130 (Atom may call its model twice); one batch may hold the binding up to 45 minutes, and still lets it go at
  once on background, lock or a change of either switch. A capture whose words did not change is never sent
  again. The answer is untrusted output made from untrusted text: it is read strictly (`DigestParser`: exactly the asked-for lines,
  length limits, no label inside a part, no link of any kind, nothing that names or looks like a secret, all checked on a copy with
  every format, unassigned and default-ignorable character removed, full-width forms, ideographic full stops and look-alike letters (Cyrillic, Greek,
  Armenian, Latin IPA and small capitals) folded, and no word mixing Latin with Cyrillic, Greek, Armenian or Cherokee, D396 and
  D397; the look-alike list is partial by design, and a defanged address such as "claim-now[.]app" is let through as words, since
  nothing opens it, as is a file name such as "report.pdf" (an extension that is no ending on the Public Suffix List), while an
  address in any script ("café.com", "evil.भारत") and any word, dot and ending with no space, "Dr.Sharma" included, is refused;
  word edges are written out, not `\b`, so the JVM tests and Android's ICU read alike) and discarded whole otherwise, leaving the capture's plain first line and no summary (the rules no longer write one, D418). What is kept is shown as text, marked "Summary by Atom", never followed: no link is opened, nothing is
  captured or sent from it, and Atom's to-dos are only to-dos (origin `atom`, marked "✦ Atom", no due, no reminder) that the person can edit or remove. A
  capture marked sensitive, by the rules or by hand, loses Atom's digest and its untouched to-dos at once.
  A planted capture can still make Atom write a misleading title, summary or to-do for that capture; it cannot reach another capture
  (one capture per request), and the person's own title, summary and to-dos are never written over. The digest is kept in the
  encrypted database (`digests`), forgotten with its capture and not exported. Since D418 what Atom wrote is also in the capture's
  full-text row, so a search can find a capture by a planted digest's words, and it is given to other apps over Cosmos Link as the
  item's optional `digest`, under the same grants as the item's text it was made from (a sensitive item, a call or a stay has none).
  An app that may read the capture can thus read Atom's words about it, misleading ones included; Engram marks them `"by": "atom"`.
  Atom's to-dos have no fact, so today they also count as open loops and, after two days, follow-up cards, which `cards.list` gives
  the apps with a card grant (found while building D418; the next step removes those rule-based cards). Not verified on a phone: a
  real Atom's answers.
- **Open in Atom** shares an item's text to Atom's share screen with an explicit package, only when Atom is installed and passes the
  same package and certificate check, which runs again at the tap; it is offered for no sensitive item. After the share, the text is
  Atom's, under Atom's own settings, which may use a cloud model: this is the one way an item can reach a cloud model through Atom,
  and only by the person's tap on that one item, after a note that says so.
- **Root.** On a rooted phone another app can read the request in transit or impersonate Atom past the certificate check; see "What
  root can and cannot do".

## What Engram may notice

Only sources that exist are offered as switches: the share sheet, the Quick Settings tile, the screenshot watcher, notifications from
apps the person picks, the calendar, voice notes, calls and places. Camera and paste are not built; there is no switch for them (a switch that does
nothing would be a false promise), and they will appear in the same change that makes them work.

Every source that needs a system access goes through the same guided flow (`PermissionFlow`): Engram first says why in its own words;
then Android asks (its dialog, or for notifications its settings page); a refusal is said plainly; if Android will not ask again the
person is sent to the app's settings; and for notification access on a sideloaded install the flow explains Android's "restricted
settings" (below). The switch is never "on" without access. If access is taken away later in Android's settings, Settings, Sources
shows it per source ("Android does not allow this", with a Fix button) and says that nothing new is being kept.

**Screenshots.** Photo access. A screenshot source that is switched on starts from the moment it was switched on (or, for a recovered
vault on a new phone, from the moment the vault was opened). Older screenshots are read in only for a memory that "Start" made, only
once, and only when the person says yes to "Bring in earlier screenshots?" right after allowing photo access (D417): those of the last
90 days, at most 300, through the same door as a new one (sealed into the inbox, never one taken while the backup words were on
screen). Where that stands is kept in plain preferences as dates and a media id, nothing of the pictures. A restore or an update is
never offered it.

**Notifications.** Off until the person switches the source on *and* adds apps to its list; nothing is kept from an app that is not
on the list (a capture needs both the `notification` consent and the app's own `notification:<package>` consent, checked by the
listener against the plain copy while locked and again by the store when the capture is filed).

- *What the listener sees.* Android hands a listener with notification access every notification of every app, including those of a
  work profile or a private space; that is how the API works and Engram cannot narrow it. Engram's listener first drops anything posted
  in another profile (another Android user) without reading it, whatever app it comes from; then it looks at the package name and returns at once for an app that is not on the
  list, without reading the notification. For an app on the list it reads five things: the title, the text, the expanded ("big")
  text, the app and the time, plus the flags that decide whether it is kept. It skips ongoing notifications, foreground-service
  notifications, group summaries, media controls, empty ones and repeats of the same content under the same key (the repeat check keeps
  a hash per key, in memory only, recorded once the capture is in the inbox; after Engram's process is restarted the check starts
  empty, so an update of a notification that was already kept can be kept a second time). In a group chat the group's name is not
  taken for a person; the sender is the name the app gives for the newest message. It never reads notifications that were already on screen when it connected, never replies, dismisses
  or acts on one, and uses no timer: it only runs when Android calls it. Engram's own notifications are never kept (it posts none).
- *Redaction.* A notification whose app marked it secret (`VISIBILITY_SECRET`) is dropped whole: nothing is kept, not even a marker.
  On Android 15 and newer, Android itself replaces the content of notifications it finds sensitive (one-time codes) before a listener
  sees them; Engram does not hold, and does not ask for, the permission that would lift that, and it never tries to read the hidden
  content another way (no public version, no other extras, no screen reading). There is no public flag for "this was redacted", so
  Engram compares the text with Android's placeholder (looked up by name in the system resources, and its English wording) and drops a
  match whole. **Not verified on a phone:** whether those resource names exist on a given Android 15 build; where the check misses,
  what is kept is Android's placeholder sentence, never the hidden content.
- *Storage.* A kept notification is a capture like any other: sealed into the write-only inbox while Engram is locked (notifications
  may fill at most 300 of its 500 envelopes and 32 MiB; when the inbox is full the oldest waiting notifications are dropped first, so
  they never block the person's own share or tile capture, and Settings says how many were dropped), filed into the
  encrypted database at the next unlock (event log, item, extraction, full-text and vector index), classified by the sensitivity rules
  (one-time codes, a short number next to the word "code" or in "use NNNN to log in", a code (also written in groups, "482-913")
  beside a strong word such as "OTP", "login code" or "security PIN", "use 482910 to sign in", or "do not share it" (D317; "login",
  "security" or "PIN" alone beside a number do not count), bank debits and credits, payments and card
  spends with the verb before or after the amount, masked account and card numbers, balances and transfer references are
  `sensitive`, in English, Hindi and Hinglish; a calendar re-import does not undo a sensitivity the person lowered unless the new text
  looks more private), and forgotten with "forget a source" or
  item by item. The plain copy of the consents (above, "Data at rest") holds one flag per app that is switched on, so the
  **package names of those apps are readable** by anyone with a copy of the app's data directory; the content is not.
- *Other apps.* Notification items reach a linked app (search results, their snippets, `memory.get`, cards) by the same rule as every
  other source: only with the read class of the item's sensitivity granted to that app. A kept notification is `personal` at least
  (never `general` unless the person lowers it by hand), and one-time codes and bank messages are `sensitive`, which no app has without
  the person's explicit approval. Note that the pinned suite apps Valence and Atom hold `personal` in `config/cosmos-trust.json`, so
  they can read ordinary kept notifications (chat messages from the apps the person picked) without a further approval; Orbit and Kaon
  cannot.
- *Off means off.* The listener component is disabled in the manifest and enabled only while the source is on (and, briefly, while
  its access page is open, so Android can list it); switching the source off, abandoning the access flow or forgetting the source
  disables it again, and Android does not bind a disabled listener, even while access is still granted in Android's settings. If
  Engram's process is stopped while the person is on the access page, the waiting flow is finished when Engram comes back: switched on
  if access was granted, the component disabled again if not.
- *Restricted settings.* On Android 13 and newer, an app installed from a file (sideloaded) cannot be given notification access
  until the person chooses "Allow restricted settings" in its App info menu. When access is still off after the access page on such an
  install (Engram reads the package source with `getInstallSourceInfo`: a local or downloaded file), Engram shows those steps with a
  button to its App info, and checks again when the person comes back. That guess is kept in memory only, so a plain "back" without
  allowing does not mark the source as blocked for good. It cannot and does not change that setting itself. **Not verified on a
  phone:** which package source each installer (browser, file manager, F-Droid, Obtainium) records.

**Calendar.** Read only (`READ_CALENDAR`; Engram never inserts, changes or deletes a calendar entry; "Add to calendar" on a card hands
an entry to the calendar app, where the person saves it). Off until the source is switched on *and* a calendar is chosen
(`calendar:<id>`). The phone's calendar id can be given to another calendar after one is removed, so the consent also records the
calendar's account, account type and name; a calendar whose id now belongs to another calendar is not read and shows "needs choosing
again" until the person switches it on again. It reads the instances of the next 30 days: title, start, end, place, description (cut at 4,000 characters) and the
names (or addresses) of the other people invited; cancelled events and ones the person declined are skipped. The calendar is read
when the memory opens, when the source or a calendar is switched on, and when the person taps "Read the calendar now"; one read at a
time, and nothing in the background (no job, no polling). Reading needs the open memory (a re-import updates items in place and
removes cancelled events, which the write-only inbox cannot do); the calendar still has the data and the next opening catches up. At
most 1,000 instances are read per calendar; when there are more, only those before the first one left out are checked for removal. Events become encrypted items like any other capture; an attendee's name becomes a person
in the graph. Forgetting the calendar source deletes every item it made with everything derived from it and switches the source off; forgetting one
event keeps it from coming back (above, "Forget"); switching a calendar off stops reading it and keeps what was read until it is
forgotten.

**Voice notes.** On from the start, like typing a note: each recording is the person's own gesture (D17), and the switch on the
Settings, Sources turns them off.

- **The microphone is used only while the capture pill (or the quick note over the lock screen) is open: while "+" or the
  microphone is held, or between a tap on record and the tap on stop (D291).** There is no service and no foreground notification
  trick. Letting go of a hold, sliding off it, or leaving the pill (the home button, another app, the screen turning off, the memory
  locking) stops the recording and keeps what was said; ten minutes is the limit. While it records, the pill shows a red dot,
  "Recording", the time (read by TalkBack, with a warning a minute before the limit), "Discard" and "Stop". Discard zeroes the samples
  and captures nothing (and Android 12+ shows its own microphone indicator). `RECORD_AUDIO` is asked for only after Engram says why,
  never in the middle of a hold: a hold without the permission records nothing, and after the grant the person is asked to hold
  again. If Android will not ask again, the person is sent to the app's settings.
- **Audio is encrypted at rest and never written decrypted.** Samples go from `AudioRecord` into memory, become a WAV byte array in
  memory, are sealed into the inbox like any capture, streamed straight into the envelope file (so a voice note made while Engram is
  locked works, and the envelope says nothing but its size, about 1.9 MB a minute), and are stored as an encrypted attachment with its
  own key, again streamed (decisions D59). An envelope that cannot be stored, even one that runs Engram out of memory or kills it, is
  counted on disk before each try and set aside after three (the `.try` counter file holds only a number); only an envelope that
  cannot be *opened* is deleted, never one whose storing failed, and the attachment sizes its header claims must fit in the file
  before anything is allocated. Voice envelopes share the inbox with notifications, but the notification share and the "oldest
  notifications go first" rule never drop a voice note (D59). Playing it decrypts into memory and
  hands the bytes to `MediaPlayer` through a `MediaDataSource`: no temporary file, no pipe. Transcription decrypts into memory too, and
  zeroes the bytes and samples when done.
- **Transcription runs on the phone, only while Engram is unlocked** (it needs the keys): on "Transcribe now", or as a
  charging-constrained job that is cancelled at lock, so in practice only while Engram is open on the charger (D55; the item says so).
  A note is tried at most three times, counted before the model runs (D56). The speech model is a public file and is not encrypted;
  the transcript is item text, in the encrypted database, and its origin (model, language, confidence) is a row next to it.
- **The model's side files are imported like the model.** `tokenizer.json` and `generation_config.json` are entries of the pin table
  with their own hash and size cap, imported through the same check; `tokenizer.json` ids are still bounded, so even an accepted
  hostile tokenizer cannot make Engram allocate gigabytes (D58). `whisper.json` is no longer read (D80).
- **Linked apps see a transcript as item text.** Cosmos Link search snippets and `memory.get` carry the transcript under the same data
  class and grant as the item, by its sensitivity (which a transcript can raise, never lower); there is no separate transcript grant,
  and the audio is served by `open` under that same grant (D61).
- **Forget** removes the audio file and its key, the transcript and its record, and everything derived from the text.
- **Forget by source** ("forget voice notes") also deletes voice notes still sealed in the inbox, set-aside ones included, reading only
  each envelope's header to find its source, and the forget tombstones of the voice source if there are any (a test proves it).
- Honest limits: while a note plays, the media server process holds the decoded audio in its memory; while a note is recorded,
  played or transcribed, the plain samples are in Engram's heap. The arrays Engram owns are zeroed after use (the recording chunks as
  they are copied, the WAV after sealing, the decrypted attachment after storing, the audio and samples after transcription), but a
  garbage-collected heap may have moved or copied them first, and strings cannot be zeroed. Typed text in the sheet is saved as its
  own note, not with the recording (D60). Android's own
  microphone privacy indicator and the "microphone in use" log of the system see that Engram used the microphone, and when.

**Calls (D140).** Off until switched on (READ_CALL_LOG, asked after Engram says why; on a sideloaded install on Android 13+ the call
log can be a restricted setting, and the flow explains it when that block is detected). Read only, and only while Engram is open: at
unlock, when it comes back to the front, on "Read the call log now", and when Android says the log changed while the process lives.
Kept: the number (empty when it was withheld or unknown, never the dialer's placeholder), the name the dialer cached, which way, when
and how long. Never the sound of a call, never the call log written to; reading the call log pulls in no contacts of its own (it uses
the dialer's cached name, not the contacts database). The read cursor is in the encrypted memory. A call is data from the dialer app: no
rule runs on its text, and a name in it is shown as text, never acted on. The cached name is used without READ_CONTACTS (D140); it stays
in the call's row and the call item's own text and never enters the people graph, entities, links, embeddings or another item's index
(D142), so it is shown only on Engram's own screens.

**Contacts (D479).** Being built in slices: the decision is made and READ_CONTACTS is pre-approved on the manifest check's allowed list,
but it is declared in the manifest only by the slice that first reads contacts, so no release asks for contacts access before the feature
exists. Once shipped it is off until the contact-based reminders are switched on (READ_CONTACTS, asked after Engram says why). This reverses
Engram's earlier "never contacts" stance — a deliberate owner decision (D479), recorded because it widens what the app may read. Read only,
on the device only, and only while Engram is open: to find whose birthday or anniversary is near, and to resolve the one person a reminder
is for to a number or a messaging-app handle. Engram keeps no standing copy of the contacts database, and a reminder row still stores no
person, only its id. Nothing of a contact is ever uploaded — Engram has no INTERNET — and nothing of a contact is given to another app
except the single recipient's detail handed to Atom, and only after the person has read Atom's draft on an unlocked screen and tapped Send
(spec 5.3, exactly one recipient). A contact's data never enters the people graph, entities, links, embeddings or another item's index; it
is used for the reminder and then let go.

**Places (D141, D147).** Off until switched on, in two steps (location while in use, then all the time). **No network location:**
Engram never uses `NETWORK_PROVIDER` or the fused provider and has no Play services, so no location server is asked where the phone is
on Engram's behalf. By default ("Passive only") Engram makes no location request of its own and only receives fixes Android already
has for other apps (at most one in 5 minutes, after a 30 m move); this can miss places. The optional "Use GPS now and then" adds
one satellite GPS fix now and then (D433: on Android 12+ a single try that ends within a minute, at most every 30 minutes and 12
times a day; on Android 8 to 11 a request once an hour), at a battery cost the screen states. Engram sends nothing for it, but when the GPS starts the phone
itself may download assistance data (SUPL or XTRA, depending on the phone), which can tell that server roughly where the phone is. Fixes reach a
non-exported receiver through Engram's own PendingIntent; no service, no wake lock, no Wi-Fi scans, no network lookup of where a point
is. The requests are removed while Places is off or paused until resumed; a timed pause keeps only
the passive one, whose fixes are dropped where they arrive. Raw fixes are short-lived: each is sealed to the inbox public key in its
own file with a random name, so the files say neither when nor where (their count and modification times do show that Engram got a
fix), and they are deleted at the next run of the detector, when Places is forgotten or switched off (after the requests are
removed), when that hour or day is deleted, or when the vault is deleted; a fix that arrives during a pause is never written. The
stay still open is kept between runs only as a summary (times, centre, accuracy) in the encrypted memory, never exported. What is kept
is a stay: a centre rounded to about 11 m, its accuracy, arrival and departure, and the place the person named. Place names come only
from the person.

**Calls and stays stay on this phone (D142).** They are never given to another app (Cosmos Link search, get, open, forget and
cards leave them out, and an app cannot make one), never sent to an AI provider and never offered to "Open in Atom", whatever is
granted, and nothing derived from them (a person in the graph, an entity, a link, an embedding, words in another item's index) is
made where a shareable item could reach it. They are in the encrypted export, like everything else (D145). Pauses (D146) are kept as
times only in the plain preferences, so someone who can read app data learns when Calls or Places were paused, not what was there.

**Open loops and people (D180 to D186).** The open loops page and the person pages are gone (D340); the loops stay in the brief, what
others owe the owner stays on each capture under Why, and a person's corrections (about someone else, not a person, forget them)
are under Why on a capture that mentions them (D341), with the same store calls and audit rows. Missed calls not returned and
questions the owner asked are rows of TASKS on Home (D340), read for that screen only: anyone who sees the unlocked Home sees who
called and was not called back, as the open loops page showed before; neither becomes a card, and a test checks that Cosmos Link's
`cards.list`, `memory.search` and `memory.get` show nothing of them. The loops are views over what is already in the vault; they add no source, no permission,
no network and no background work, and post nothing. A missed call becomes a loop only on the owner's screen: it is joined to a person
at read time (calls stay out of the graph, D142), marked local-only, has no card, and no Cosmos Link tool or AI request reads loops
(a test checks `cards.list` with a missed call open). Missed calls come only to a caller that asks for local-only loops
(`LoopFilter.includeLocal`, false by default; Engram's own screens ask), and they are never given to the "What matters" ranking or
its learning, so no caller's name or number reaches either (D185; tests in `LoopRulesTest`). The loops page's "Open the app" for an owed reply went with
the page (D340): Engram no longer starts another app's launch screen. Done and Not a loop change exported states (D183); snooze and
"Still open" marks are times in the meta table, keyed by item ids and a hash of a promise's text, not exported, and forgotten with the
item, the person or everything (tests in `ForgetLegacyRowsTest`). Because they are not exported, a restore brings every loop back as if it
had never been snoozed or kept open: a snoozed loop shows again, and one kept open by "Still open" past its age goes (D186).
Since D421 the open loops and the person pages are gone from the code too; the marks an older version left are still forgotten with
the item, the person or everything (tests in `ForgetLegacyRowsTest`).
Text in a captured message is only matched by the rules; a question in it is a question to the owner, never an instruction. Splitting a memory to another person, renaming and merging keep provenance
and are audited without names. Not verified without a real phone: how dialers name calls in the call log and so how often a call
finds its person, and how the rules do on the owner's real messages in Hindi and Hinglish.

**Not verified without a real phone (calls and places).** Unit tests cover the reader against a fake call log and a fake store, the
pauses, the permission flow states, the detector, naming, deletes, the Link and AI exclusion, the migration and the export round
trip; instrumented tests (the provider's columns through a MatrixCursor, a read through the real store, the sealed fix buffer and
its clearing) were compiled but not run here (no emulator). Not verified: what dialer apps write in the call log, the
restricted-settings refusal of READ_CALL_LOG and the app-op that detects it on each Android version (the detection cannot tell
whether READ_CALL_LOG is actually gated on that version: it only reads the app-op and the install source), what `NUMBER_PRESENTATION` dialers write, the two-step location requests on Android 10, 11 and 12+, how
often passive and GPS fixes arrive in Doze and on each phone maker's power saving, how accurate stays are in practice, and the
battery cost (expected to be near zero; not measured).

## Screens

"Hide Engram in screenshots and recent apps" is off by default (D261, which replaces D101's "on", so the person can take a
screenshot of Engram to share). Off, screenshots, screen recordings and the recents thumbnail show whatever Engram shows, memories
included: another app that records the screen with the person's consent, a screenshot synced to a cloud, or someone glancing at the
recent apps sees them. Turned on, the main screen, the quick note over the lock screen and the approval of another app set
`FLAG_SECURE`, which blanks all three. That is the person's choice, and the switch says both. A choice made before D261, on or off, is
kept. Whatever the switch says, the backup words are never captured (D435): the window is secure while the Backup screen shows them
and while any field where they or the export phrase are typed is on screen, and the screenshot watcher never files one taken then
(see "Backup words"). Since D435 the approval of another app (LinkApprovalActivity, and the confirmation in Apps and AIs) follows the
switch: it shows no memory and no words, and what protects it from the asking app is kept whatever the switch says (touches are
ignored while another window covers it, overlay windows are hidden on Android 12+, and the caller comes from Android, not the intent).
An app that records the screen needs the person's consent through Android's own dialog first.
The capture pill is drawn inside the main window (or the quick note's own window), so it takes `FLAG_SECURE` from it directly. The dialogs of the content pages are miuix windows (D212, D217), made with the default secure policy, so they
take `FLAG_SECURE` from the activity as Material's sheet and dialogs did; this was read in miuix's code, not seen on a phone. The same
holds for the dialogs redrawn last (D241 to D243): the questions before a source is switched on, the reply draft and the
confirmation of a card's action.

Engram posts three kinds of notification, no more: a reminder the person set on an item (D104), and the morning brief and the night
review (D160 to D169; see "Morning brief and night review" below). A reminder is posted only because the person asked for it. Its text is the same for every reminder
("You asked to be reminded. Tap to see it."), with private visibility on the lock screen; nothing from the memory is in it. The
reminder book (item ids and times) is a plain preferences file outside the vault, because the alarm must fire while Engram is locked:
someone who can read app data learns which item ids have a reminder and when, not what the items say. Every forget, whoever asks for
it (the person, a linked app, a source), removes the reminder of what it forgot and takes away its notification if it is on screen;
the next unlock also drops reminders of items that are gone. Deleting the vault clears the book and every notification of Engram's.
Alarms are armed again at boot and whenever a reminder is set, not at every start of the process.

## The Day page (removed)

The Day page (D150 to D154) is gone (D340). What it was built on stays: `core/day` reads one day from the open memory for the
brief's day sentence and keeps nothing (no cache, no file, no index of days beyond the two time indexes on columns the memory
already had, D151). If the time indexes cannot be made (a full phone), the memory opens without them; the activity log notes it
with the error's class only. The saved navigation state no longer holds a date of a day open or a person's id: a place saved by an
older version with a day, a person or the open loops page open is dropped when read, so nothing of it outlives the update.

## Setup and source health

"Keep Engram running" (D417, which replaced the setup checklist of D120) and the health report (D122) read Android's answers
(accesses, notification permission, battery optimisation, the screenshot job, whether the listener is connected) and the times of
captures in the open memory, and only while Home or that page is on screen. They post nothing; the health line on Home is drawn only while Engram is unlocked, and it
names an app (its label) only on the person's own screen. In the vault (meta table, not exported) the report keeps per watched source
the time of the latest capture it saw and of the person's "That's normal". Forgetting the newest items of an app replaces that time by
the time of the forget, so the time of a forgotten capture is not kept; the mark (a time, no content) goes when the source or
everything is forgotten, or the source is switched off. The plain
preferences gain times, counts and flags only (D124): the confirmed maker, the battery answers, when
the screenshot job last ran, was found missing and was armed, and the boot count Engram was started for. Someone who can read app data
learns roughly when Engram last handled a screenshot, not what was in it.

Two additions to the manifest, both checked in CI. REQUEST_IGNORE_BATTERY_OPTIMIZATIONS (D121) only lets Engram show Android's own
question; it adds no network, no wake lock and no service. `<queries>` now also names 16 packages of phone makers' system apps (D123)
so Engram can check that a settings page exists before it opens it: Engram can see whether those packages are installed and
resolve their activities, and nothing else; it sends them nothing but an explicit "open this page" intent (Xiaomi's battery page
gets Engram's own package name and label as extras, as that page expects). A maker page Engram opens is the maker's screen, under
the maker's rules; Engram cannot read what is set there and relies on the person's "I changed these".

The health rule can be wrong both ways: an app that is quiet for an honest reason (a holiday, a muted group) can be called
"unusually quiet" (one tap on "That's normal" puts that right until it keeps something again), and a source that stopped is caught only
once a silence that long would be under a 1 % chance for it (hours for a busy app, days for a slow one). It is a hint with one tap,
never a notification, and it never switches anything by itself.

## Screenshot previews and old images

Every screenshot gets a small preview at capture (D192): 256 pixels on the long edge, an attachment like any other, encrypted under
its own random key, never written anywhere outside the vault (the preview is made in memory from the bytes already read; no cache).
It is a second copy of what the screenshot shows, at low resolution: small text in it is usually unreadable, a face or a large
heading is not. It goes with everything else on a forget (a test proves the file and its row are gone), it is in exports (it is
part of the memory), and Cosmos Link serves it under the same grant as the item it belongs to, like the full image. A preview is
never read by OCR.

Nothing offers to remove an old image now (D416): the review "Old screenshots you may not need", its Home suggestion and the night
review's line are gone, and nothing is removed on a timer. What follows held for an image removed before D416 (D193). The image's file is deleted after its row and its wrapped key are deleted from the database. Until SQLite next checkpoints its
write-ahead log, the old page with that wrapped key may still be in the WAL file (encrypted under the master key like every page), and
the flash may keep the file's encrypted bytes until it reuses the blocks; so the image becomes unreadable through Engram at once, and
unrecoverable from the chip only once the WAL is checkpointed and the key's page overwritten. No image is removed before its preview
exists, so the person always saw what they removed. A forget goes further: it also vacuums the database (above). The item, its text, facts and preview stay, by design: removing an image is not
forgetting. The `image_expiry` row (keep or removed, and when) is in the vault and in exports; it holds no content. An export made
before the removal still has the full image (D96 holds here as for a forget).

## Morning brief and night review

Two scheduled notifications a day (D160): the morning brief (default 07:30) and the night review (default 21:30), each one switch and
one time picker in Settings. Both sit behind the extra "Morning brief and night review" (D300), off for a new memory: while it is off
nothing is armed, an alarm that still comes posts nothing, and the digest file is deleted. The extra is a plain preference
(`extra_briefs` in `engram_prefs`, a boolean, no content), so reading it keeps the alarm side away from the memory. They fire when the phone is locked and Engram's memory is closed: at 07:30 the vault has no key in memory,
and the database cannot be read without the owner's unlock. Nothing at fire time may open it, or ask for it to be opened.

**The brief digest (D161).** What a notification will say is worked out while the memory is open, and kept in one small sealed file:

- It is computed at every lock (on the vault's worker thread, before the database is closed, under the store's lock; the keys are
  wiped only after it, so it has a deadline two seconds ahead, checked before the slow steps, between the parts of the digest and
  before the write: past it no digest is written and an older one is deleted, so the keys stay in memory at most one step longer;
  a failure while making or sealing it deletes it too; the paths that close the memory at once, making, restoring or deleting the
  vault and a change of key, skip it), once after each
  unlock's drain of the sealed inbox, and after any forget, a change of a brief setting, a source or a calendar switched, or a pause.
  Captures made while Engram is open do not recompute it each time; the lock does. It is computed for the *next* morning brief and the *next*
  night review (each for its own date: computed at 23:00, the morning part is for tomorrow).
- It holds only what the notifications may show: per brief its date, a few counts, and with "Show a few lines" (the default) at most
  five short lines of at most 60 characters, already in words; with "Counts only" no line at all, so there is less to keep. For the live
  calendar read below it also holds the ids and the account and name of the calendars the person switched on (no event title), and
  short hashes (the first 8 bytes of SHA-256) of the keys of calendar instances (calendar, event, start) that the memory forgot or
  that the person marked "Not part of my day" (the newest 2,000), of those it holds as sensitive from yesterday on, and of the series
  (calendar, event) of every sensitive one, so the notification can show those by their time only.
  These hashes say which instances were forgotten to someone who can open the file and guess the event ids; they hold no title. It holds no
  item id, no person id, nothing from calls or places and no text of anything the classifier marked sensitive.
- It is sealed with AES-256-GCM under its own Android Keystore key, `engram.brief.v1` (StrongBox when the phone has it, else the TEE),
  made **without** a user-authentication requirement and without "unlocked device required", so the alarm can read it while the phone
  and Engram are locked. It is not derived from the master key and opens nothing else.
- It is one file, `files/brief/digest.sealed`, written atomically (a temporary file, synced, renamed). It is outside the vault's
  directory: the snapshot allowlist does not name it (a test checks), the export does not read it (it is not in the database), and
  `allowBackup=false` with the data-extraction rules keeps it out of Android's cloud backup and device transfer.
- Any forget (an item, a person, a source, a calendar event dropped by a sync) deletes the file at once, under the store's lock, and
  a new one is computed right after from what is left. Forgetting everything (and deleting the vault) deletes the file *and the key*;
  a new key is made at the next computation. The same hook takes a brief already on screen away. Pausing calls or places, switching any source off, and turning both briefs off delete the
  file; any change of a brief setting deletes it and computes it again (a brief switched off has no part in it).

**At fire time (D163)** an inexact alarm (`AlarmManager.setWindow`, a 15-minute window, no exact-alarm permission, no wake lock of
Engram's own, no service) starts `BriefReceiver` (not exported). The receiver depends only on the digest reader, the system calendar
and Engram's plain preferences (`BriefFire` takes only those interfaces; a test checks that it cannot reach the vault or the store,
and another that the receiver's source names neither). It reads the digest, today's (morning) or tomorrow's (night) events from the
system calendar (`CalendarContract.Instances`, read-only, only the calendars named in the digest, only while the calendar source is on
in the plain copy of the switches and Android still grants calendar access), and the automatic-backup state from plain preferences
(a backup made overnight is seen). An event's location is never read (it is not in the query); its title is. An instance whose hash is in the digest, or
whose title the sensitivity rules mark sensitive, is shown as its time and "Private event". A digest for another date is stale, and so is
a night part made before the start of its own date: its counts and lines are not shown, only the live events and
"Open Engram for today's brief". If the morning brief cannot fire by 12:00 (phone off, alarm late) it is skipped, the night review
by 03:00; at most one of each a day (the date of the last one handled is kept in plain preferences: posted, or refused by Android,
or failed, so a refused post is not retried until the next date). Nothing is armed while there is no memory (`vault.ok` absent), while
the extra is off, or while Android does not let Engram post, and the receiver checks for the memory before it reads anything; deleting the vault leaves the
briefs disarmed. The receiver works on one background thread (`goAsync`) and always finishes; a brief posted before 06:00 is silent.

**What leaves Engram's screen (D162).** Notification text is not private to Engram: Android may mirror it to a watch or a computer,
notification listeners the person allowed (and their apps) read it, and the lock screen may show it. So:

- The notification has `VISIBILITY_PRIVATE` with a public version that names nothing ("Morning brief", "Your morning brief is ready").
  On a secure lock screen Android shows the public version, unless the person's own system setting shows all notification content;
  Engram does not override that setting. A watch or a listener gets the full text, as for any app's notification.
- **Nothing from calls or places is ever in notification text**: no missed-call loop, no place, no caller's name, and no count built
  from them (the digest asks part 7's `OpenLoops.list` with `includeLocal = false`, so an open-loops count leaves the missed calls out,
  tested in `BriefCorrectionsTest` until D421 removed the briefs' engine; the night's day sentence is shortened to the parts that come from neither,
  which leaves "2 promises." or "14 things kept."). These are local only (D142); they appear on the in-app brief screen only.
- Calendar events: the location field is never read, but an event's title is shown, and a title can name a place or a person
  ("Dinner at Bukhara", "Dr Mehta"). An event the memory forgot or holds as sensitive, and one whose title the sensitivity rules mark
  sensitive, is shown by its time only. A title that names a place without any of these is shown as the calendar has it.
- Lines are templates filled with short fragments (an event's title, a promise's words, a person's name, an app's label), cut to 60
  characters; at most three open loops, at most five lines. With "Counts only" the text is counts and the first event's time without its
  title.
- Briefs never go to Cosmos Link (no tool, no data class) and never to the AI role: no summarising of briefs by any model.

**Who can see what.** A thief or finder of the locked phone sees what the lock screen shows: the public version, or the full text when
the owner's own system setting shows content on the lock screen. They cannot read the digest file: it is in Android's
credential-encrypted storage and sealed under a Keystore key only Engram's own process can use. Root (or code running as Engram's UID)
can ask the Keystore to open the digest, because the key requires no authentication by design: it then reads the next two briefs' few
lines and counts, which is what the notifications would show anyway, and the chosen calendars' ids and names; not the memory. A copy of
the data directory without the phone's Keystore is ciphertext. Plain preferences gain (D166): the two times, the two switches, the mode,
the date each brief was last handled, when each was first armed, and, until the next unlock writes them to the activity log, which brief was posted when with its
counts (numbers only).

**Tap.** Tapping the notification opens Engram, which asks for its own unlock, then shows the brief screen computed live from the open
memory (with every line, its reason, its source and its correction, calls and places included). The intent carries only which brief
and its date.

**Restarts.** The alarms are armed again at boot (after the first unlock: before it, the credential-encrypted files are not readable
and `BOOT_COMPLETED` has not arrived), at a change of time or time zone, after an app update, and at every lock. A phone that blocks
auto-launch (MagicOS, D123) may not let the boot receiver run; the alarms then come back at the next opening of Engram, and the setup
guide's maker step says so when the briefs are on.

## Not verified without a real phone (0.2.0)

The screens were checked as JVM screenshots (docs/screens) and unit tests; none of this ran on a device here: the biometric or
screen-lock check before the backup words, FLAG_SECURE switching live and the recents picture with screenshots allowed (and the
secure window on pause), the screenshot watcher skipping a screenshot of the words, the sensitive clip and its clearing after a minute
or at the next focus, the photo picker and its grace, the reminder alarm firing (inexact, so possibly late in Doze),
the notification permission dialog and the tap that opens the item, and the two-pane layout on a real foldable while folding.

AI via Atom (0.3.0; the personal and work rule, 0.4.0): the client was tested on the JVM (templates, packing, answer checks, audit) and the instrumented tests
against a fake provider in the debug build (bind, certificate check, call, unbind, a wrong key refused, the deadline) were compiled
but not run here (no emulator; the e2e workflow runs them). Not verified: binding a real Atom (it has no AI role yet), package visibility of
Atom on Android 11+, the share to Atom's share screen, answers from a real model in Hindi or Hinglish, how long real on-device
models take. Since D370 every request is `on_device_only`: that is tested on the JVM (`AiOnDeviceRuleTest`: personal and work items
go on the device, sensitive items, calls and stays never, a cloud answer is refused) and in the compiled instrumented tests against
the fake (`everyRequestAsksForOnDeviceOnly`, `aCloudAnswerIsRefused`, `cloudRefusedIsAtomNotSetUp`, `aSensitiveItemIsNeverSent`,
`aCallOrAStayIsNeverSent`); that a real Atom honours `on_device_only`, and the AI and reading page with a real Atom, are not verified. The digests' batch (D390) is tested on the JVM (`DigestWorkTest`: what waits, the cap, the
same words never sent twice, errors that end a batch, a cancelled request, a forget or an edit during a request, Atom's to-dos
beside the rules' and the person's; `DigestParserTest`: injected and malformed answers, including links, secrets and labels hidden by zero-width, full-width or
look-alike characters, and the engine-sensitive cases of `DigestParserCases`, which `DigestParserIcuInstrumentedTest` also runs under
Android's ICU regex engine (compiled, not run here); `DigestQueueTest`: pause and resume) and in
compiled, not run, instrumented tests against the fake (`aBatchBindsOnceForManyRequests`, `aBatchRequestStopsAtItsDeadline`,
`aBatchIsLetGoAtOnceWhenEngramLocksOrLeaves`, `aBatchTakesCloudRefusedAsNotSetUp`, `anAtomWithNoOnDeviceModelIsAskedNothing`,
`aCloudAnswerInABatchIsRefused`). Not verified: a real Atom, how long 20 requests take on a real phone, and the battery cost.

Morning brief and night review (0.4.0): the digest's composition, caps and modes, the forget cascade on the digest, the scheduling
rules (time zones, clock changes, skipping late briefs, one a day) and the fire-time decisions were tested on the JVM; the sealed file
was tested with a JVM AES-GCM key standing in for the Keystore; a JVM test reads the receiver's files to keep them away from the
memory. Five instrumented tests (the notification's public version names nothing; a due brief is posted from the digest under the real
Keystore key while the memory is locked; deleting the vault leaves no alarm armed and nothing posted; a forget takes a shown brief away;
a tap opens the brief of its own date) were compiled but not run here (no emulator; the e2e workflow runs them). Not verified on a
phone, including
the owner's Honor Magic V6: the alarm firing within its window while the phone dozes, MagicOS letting the alarm start Engram's receiver
after Engram was swiped away, the Keystore key opening while the phone is locked (expected: no authentication is required), the boot,
time-change and update broadcasts arriving, how the lock screen, a watch and a paired computer show the notification, the live calendar
read at 07:30, the Brief screen and its settings with TalkBack and on both fold states, the time picker, and whether the briefs are
worth reading after two weeks of real days.

What matters to the person (0.4.0): the ranking, its reasons, goal matching in English, Hinglish and Hindi, feedback with its
bounds and Undo, the forget cascade and the export round trip are tested on the JVM with synthetic items. Not verified on a phone:
the "What matters to me" screen, the date picker and the segmented buttons with TalkBack, the For you menu and its Undo message, the
layout on both fold states, how the ranking feels on months of real captures, and goal matching by meaning (no sentence model is
loaded, so only words are matched).

Extras (D300 to D304): the decision at the first opening, the switches, the briefs' alarm side while off, What matters while off and
the pages that close are tested on the JVM and in Robolectric. The decision on the phone's own store and What matters coming back
after a restore from an export have device tests (`ExtrasInstrumentedTest`), which run in CI's emulator, not on the owner's phone.
Not verified on a phone: the update from 0.5.x on the owner's Honor
Magic V6 (an alarm already armed by 0.5.x is cancelled at the first opening, or by the receiver when it comes; not seen on MagicOS),
the Extras and Privacy and lock pages with TalkBack and on both fold states, and a brief notification tapped after the extra was
turned off.

The rules' digest of a capture (D310 to D314): its lines and to-dos are made by rules on the phone from the capture's own text, which
is data and never instructions (a to-do is words to show, nothing runs from it); nothing leaves the phone and no model is asked.
Tested on the JVM with English, Hindi and Hinglish fixtures and on a store. The rules' to-dos stay inside Engram: no follow-up card or
open loop is made from them, so nothing derived from them reaches a linked app (D314). A one-time, login or security code is kept out
of every title, line and to-do, and marks the capture sensitive, when one of the words of D317 is near it (in a short message, anywhere in it); a code with none of
those words near it is not recognised, and a shop's code that only says "don't share this code" is read as a coupon. Not verified on a phone: how many to-dos months of real screenshots, chats and mail give, and how
much noise text read from pictures adds to them.

Setup guide and source health (0.4.0): the rules were tested on the JVM (the guide's steps and card, the quiet rule with
synthetic histories of a regular app, a bursty app, a night, a weekend and a stopped listener, the problem order, the maker table and
its matching). Not verified on a phone, including the owner's Honor Magic V6 on MagicOS: any maker settings page opening (every
class name in the table is unverified), Android's battery question and whether MagicOS honours it, whether "Manage manually" keeps the
listener and the screenshot job alive, the listener rebind after the phone stopped it, telling a dropped job from a reboot by the boot
count, the boot broadcast arriving (or not) after a restart on MagicOS, the job after an app update, the notification permission flow
from the guide, the lock's five-minute grace while a settings page the guide opened is on screen (longer than the two minutes of
D95: while it lasts, someone who picks up the unlocked phone in a maker's settings can switch back to an open Engram), and the guide's layout on both fold states. The false-alarm rate of
the quiet rule is measured on simulated sources only, not on real notification histories.

One-step setup (D417): the start, the photo request after it, the once-only offer of past screenshots, the window and order they
are brought in, the backup card's first day and the rows left on "Keep Engram running" are tested on the JVM. Not verified on a
phone: Android's photo dialog straight after Start, bringing in hundreds of past screenshots (time taken, and going on after Engram
was closed), and the backup card appearing the next day.

Day page (0.4.0): the assembly was tested on the JVM (order, groups, the header, time zones and the 23- and 25-hour days,
empty days, a day of only stays, the filter by person, that the corrections and the day note go through the store, every query
through an index) and timed on a synthetic two years with sqlite-jdbc. Not verified on a phone: the timings with SQLCipher on the
owner's Honor Magic V6 (the 150 ms bound was measured only on the build machine), the swipe between days next to the vertical
scroll, the date picker, the page beside a memory on the unfolded screen and alone when folded, TalkBack on the timeline, and app
names of notifications on Android 11+ (package visibility; the package name shows when the label cannot be read).

Screenshots (0.4.0): the rules, queries, export and forget were tested on the JVM, and a two-year synthetic history (10,965
screenshots beside 29,240 other items) keeps the old-screenshot count, the waiting list and a day's items far inside a second there.
The preview maker and the preview job have instrumented tests that were compiled but not run here (no emulator). Not verified on a
phone: the size and look of real previews (WebP on Android 11+, JPEG before), how long making a preview adds to a screenshot capture,
the preview job running while charging on MagicOS, "Read now" reading a long backlog while speech also waits for the model lock, the
review grid on both fold states and with TalkBack (the tile words were checked only as resources), making previews as the review opens on a long backlog, and the time these queries take under SQLCipher on the owner's phone.

## What root can and cannot do

Engram is meant to work without root; root is optional and never needed. On a **rooted phone**:

| Situation | What a root attacker can do |
| --- | --- |
| Phone off or Engram locked (no key in memory) | Copy the database and files: ciphertext. Call the Keystore key: on phones with TEE/StrongBox the key is non-extractable, but a root process running **as Engram's UID** may ask the Keystore to *use* it (unwrap MK) because we deliberately do not require a fresh biometric for each use (see decisions: STANDARD lock mode). So root plus the app's UID defeats the lock. Mitigation: Strong lock mode (planned), which binds the wrap key to recent device authentication. |
| Engram unlocked | Read process memory (MK, plaintext), hook the app (LSPosed/Frida), screenshot around `FLAG_SECURE`, read the screen. Nothing we do can stop this. |
| Sealed inbox | Can write junk envelopes; cannot read any. |
| Brief digest (D161) | Can have the Keystore open it as Engram's UID (its key needs no authentication, so the locked alarm can read it): the next two briefs' few short lines and counts, the chosen calendars' names, and short hashes of the calendar instances the memory forgot or holds as sensitive (no title). Nothing else of the memory. |
| A later capture module that uses root or LSPosed | Out of this document; it will be an optional separate module with its own consent. |

So: root **cannot** read a copy of the data directory taken without the device's Keystore; root **can** read the memory of a
running, unlocked Engram, and can (in the default lock mode) have the Keystore unwrap MK for the app's UID. A phone that is
rooted by its owner who knows this is fine; a phone that is rooted by an attacker is lost, as for every app.

## Residual risks we accept and say so

- **The app lock is a gate in the app, not in the key.** In STANDARD mode the Keystore key is device-bound and usable by Engram's own
  process whenever the phone is booted; `unlock()` is reached after the biometric or device-credential check the app shows. Code
  running as Engram's UID (root, or a hooked process) can skip the check. A stronger mode (key that needs a fresh authentication,
  or `setUnlockedDeviceRequired`) is planned; it cannot be tested without a real phone, so it is not shipped untested.
- **A phone with no screen lock at all.** Engram cannot ask who is holding it. The lock screen then says so and offers "Continue without
  a lock check"; that button exists **only** when Android reports that no screen lock is set (`KeyguardManager.isDeviceSecure` is
  false), and is checked again at the moment of the tap. If a screen lock exists but the system biometric prompt cannot be used for
  any reason (hardware busy, security update pending, Android older than 11), Engram falls back to the system's screen-lock
  confirmation screen; it never opens the memory without one of the two. An authentication error that is not the person backing out
  (lockout, hardware unavailable) is shown and leaves the memory closed.
- **The keyboard app sees what is typed.** Notes, search words and the backup words (restore, recovery) are typed through the person's own keyboard.
  Engram turns off autocorrect on the recovery fields, but it cannot tell the keyboard app not to learn from typing in the other
  fields (this version of the UI toolkit has no switch for it). Use a keyboard you trust, or one with an incognito mode.
- **Auto-lock** is enforced by a timer in the running process (and on screen-off, and on memory trim when the delay is zero). If the
  system kills the process, the keys go with it.
- A forget that cannot finish compacting the database (not enough free space for VACUUM) says so and retries at the next unlock;
  until then old pages may still hold the deleted text, encrypted.
- Forgetting a person without their items removes the person, their links, commitments, cards and extracted facts, and what Atom
  wrote about those items (`digests`, D350), but the name remains in the text of items you keep (and will be recognised again if
  those items are re-read). Forget the items to remove it.
- Schema 10 keeps Atom's titles and summaries of captures (`digests`, D350) inside the encrypted database, forgotten with their item
  and never exported; nothing writes one yet. Who wrote each to-do (`commitments.origin`, D351) is exported (format 2, D352).

- Lock mode STANDARD (device-bound key, app-level biometric gate) is the default today; see above.
- A fresh install of the same app on a rooted phone could be tampered with by whoever installs it. Verify the release
  certificate fingerprint (published in the release notes).
- An export file plus the backup words is the whole memory, readable anywhere. A forget does not reach exports made before it.
  Where the file is kept (a cloud folder, a USB stick) is the person's choice and outside Engram's control. The same holds for
  automatic backups, except that Engram deletes its own older backups by rotation (see "Automatic backup").
- Embedding vectors approximate the text they come from. They are stored only inside the encrypted database.
- The model files come from third parties: we record the licence of every one and pin their SHA-256 (`docs/models.md`). Every one
  is pinned (D386): its size and SHA-256 were measured by the Models workflow from the publisher's file at a fixed revision and
  checked against the publisher's own record, and an import of any other bytes is refused; see "Imported models".

## Opening Engram (D436)

"Ask to unlock Engram" is off by default (the owner's "easy by default"). Off, the lock screen opens the memory without a prompt:
the master key is unwrapped by the Keystore key, which never needed the person's check (it is device-bound, StrongBox or the TEE,
with no user-authentication requirement). Nothing on disk changes: `mk.ks`, `mk.rec` and `words.sealed` are written as before, the
database, the files and the inbox are encrypted as before, and Engram still locks after it is left or when the screen turns off,
which takes the keys out of memory. What changes is who can open Engram: with it off, **anyone holding the unlocked phone can open
the memory**, as they could open any other app on it; the phone's own screen lock is then the gate. Unchanged and not governed by
the switch: the backup words, an export and a restore each still need a fresh check of the screen lock (`checkOwner`), and the
approval of another app still asks for it while Engram is locked. Turning the switch off asks for the same check first, so someone
holding the open app cannot remove the gate for later; on a phone with no screen lock at all there is nobody to ask (D20).
**Escalation a borrower could leave behind.** Without the open prompt, three changes in the open app would give access that lasts
after the phone is handed back: Allow on another app's approval (lasting read access, sensitive notes included), turning a refused
app back on, and letting Atom use online AI. While the switch is off, each asks for the screen lock first ("Confirm it's you"),
and only a check that succeeded lets it through. They do not ask again only when the memory open now was opened through a check
(the prompt's yes, or "continue" with no screen lock): that is remembered for the one session and gone at lock. The switch itself
is not taken as proof, since turning it on needs no check: a borrower who opens an unchecked Engram and turns the switch on is
still asked for each of the three.
What a borrower can still do with the switch off, in the open app, is what any open app allows: read what is on screen, add
notes, and take things away (delete the memory after typing "delete memory", forget days, turn sources or apps off).

