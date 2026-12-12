# Engram threat model

Engram keeps what the user chooses to keep (and what the user lets it see) in one encrypted memory on the phone. This
document is written before the code it constrains. If the code and this text disagree, one of them is a bug.

## What is protected

| Asset | Where it lives | Sensitivity |
| --- | --- | --- |
| Item text, titles, transcripts, OCR text | encrypted database | high |
| Original files (screenshots, photos, voice notes) | encrypted files | high |
| Graph of people, places, commitments, with provenance | encrypted database | high |
| Search indexes (full text, vectors) | inside the encrypted database; vectors also in memory while unlocked | high: an embedding can leak its text |
| Audit log, consents, usage counters | encrypted database | medium |
| The master key | in memory only while unlocked; at rest wrapped (Keystore, recovery phrase) | critical |
| Models (OCR, speech, embeddings) | plain files, SHA-256 checked | public |

## Who we defend against

1. **A thief or finder of a locked phone.** Disk is encrypted by Android; Engram adds its own layer so that unlocking the
   phone's screen is not enough to read memories without Engram's own unlock.
2. **Someone who borrows the unlocked phone.** App lock (biometric or device PIN), auto-lock, no content in the recents
   preview, `FLAG_SECURE` on screens that show memory.
3. **Another app on the phone.** No exported component serves data without a check of the caller's UID, package and
   signing certificate (Cosmos Link), and nothing at all is world-readable. No clipboard reads in the background.
4. **A copy of the app's data directory** (a backup, a forensic image of a powered-off phone, `adb` on a device with
   debugging allowed but a locked screen). Database and files are ciphertext; the keys are wrapped by the Android Keystore
   and cannot be extracted from that copy.
5. **The network.** Engram has no `INTERNET` permission. CI fails the build if the merged manifest of any APK declares it, or
   any permission that reads network state, or any network class in the dex. There is no analytics, ad or crash-reporting SDK.
6. **Mistakes in our own code** that would turn captured text into commands. Captured text is data. It is never put into a
   prompt as an instruction, never executed, never used to choose a tool. (Any future language model sees it inside a
   clearly delimited data block and its output is only ever a *suggestion* that needs a tap.)
7. **Loss of the phone or its keystore** (reset, new phone, lock-screen change). A user-held recovery phrase and an
   encrypted export restore the memory on another phone.

## Out of scope

- **A rooted or otherwise compromised phone while Engram is unlocked.** See "What root can and cannot do" below.
- **Android, the kernel, the TEE/StrongBox firmware and the hardware.** We rely on them.
- **The user's own screenshots of Engram**, and anything the user shares out of it.
- **Other Cosmos apps** after the user has approved them for a data class: they get what was approved.
- **Notifications Android redacts.** Android hides the content of sensitive notifications (one-time codes, hidden lock-screen
  content) from listeners. Engram does not try to defeat that and discards notifications whose content is redacted.
- Side channels (timing, battery use, file sizes).

## Key hierarchy

```
 Android Keystore key "engram.wrap.v1" (AES-256-GCM, StrongBox when the phone has it, else TEE; never leaves the secure hardware)
        │ wraps
        ▼
 Master key MK (256 bit random, created on this phone)  ──wrapped also by──►  Recovery key RK (from the 24-word phrase)
        │ HKDF-SHA-256, one label per use
        ├── db key      → SQLCipher raw key (the database file is ciphertext, page by page)
        ├── file key    → wraps each file's own random 256-bit key (the key itself sits in the database row)
        ├── inbox key   → wraps the private half of the sealed-inbox key pair
        ├── export key  → (the export file uses RK instead, so a new phone can read it)
        └── index key   → reserved for on-disk caches (none today: caches are memory only)
```

- **The master key is never stored in the clear.** At rest it exists only wrapped by the Keystore key and wrapped by the
  recovery key.
- **Unlock** = the user passes biometric or device-credential authentication (androidx.biometric), the app unwraps MK,
  derives the sub-keys, opens the database. **Lock** = zero the keys, close the database, drop the in-memory indexes. Lock
  happens by user action, on screen-off, and after the auto-lock delay (default 1 minute in the background).
- **Per-file random keys** mean that forgetting a file is a *crypto-erase* too: deleting the database row deletes the only
  copy of the key that opens the (already deleted) ciphertext, which matters on flash storage where a delete does not
  overwrite.
- **Recovery phrase**: 24 words encoding 256 random bits plus a checksum (BIP-39 word list, MIT licence). It is shown once,
  the user is asked to confirm three words, and Engram stores only the wrapped MK, never the phrase. Without the phrase
  *and* without the Keystore key the memory cannot be read by anyone, including us.
- **Keystore invalidation**: if Android deletes the Keystore key (factory reset; lock screen removed on some phones), the
  wrapped MK is useless. The recovery phrase is the way back. The onboarding makes writing it down a step, not an option
  buried in settings.

## Capture while locked: the sealed inbox

A capture source (share sheet, Quick Settings tile, screenshot watcher, notification listener) must work when Engram is
locked, but a locked Engram has no keys in memory. So:

- At setup Engram creates a P-256 key pair. The **public key** is stored in the clear. The **private key** is wrapped by the
  inbox key (derived from MK) and so is only usable while unlocked.
- A capture while locked writes a **sealed envelope** with ephemeral-static ECDH + HKDF + AES-256-GCM (ECIES). The writer
  can encrypt but never decrypt: it is **write-only**. The envelope file name is a random id; its size is the only metadata.
- On the next unlock Engram opens each envelope, ingests it into the database (the event log gets the item), and deletes
  the envelope file.
- Anyone who can write into the inbox directory (on a rooted phone) can add junk items; they cannot read anything, and
  items arriving from the inbox are marked `source=inbox` with the real capture source in the envelope header, so the audit
  screen shows them. Envelopes carry a sequence number and an AEAD tag over their header, so a swapped or truncated
  envelope is rejected.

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
  database file. Nothing else.
- **Backups**: `allowBackup=false` and data-extraction rules exclude everything from cloud backup and device transfer. The
  only way data leaves is the user-initiated encrypted export.

## Forget

Forgetting an item (or a person, or a whole source) deletes, in one transaction, the event-log entry content, the item, its
extractions, graph links that exist only because of it, commitments, cards, embeddings, full-text rows and the attachment
rows with their keys; then deletes the files; then runs `VACUUM` and the FTS5 `optimize` so no page keeps the old text. The
in-memory vector index and every cache is purged. The audit log records *that* a forget happened (not its content). Tests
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
- Every call (allowed or refused) is written to the audit log with caller, data class and time.
- Anything that sends, pays, books or deletes needs a tap in Engram: `cards.act` returns `needsConfirm` actions as a pending
  prompt, never as an effect.
- Sensitive items are not returned to any app unless the user approved the `sensitive` class for that app, and never over a
  call made while Engram is locked.
- Results are bounded (256 KB per message), so one call cannot bulk-export the memory.

## Screens

Screens that show memory set `FLAG_SECURE`, which blanks screenshots, screen recording and the recents thumbnail. Engram never
puts memory content in a notification it posts. (By default it posts none; see the attention budget in the README.)

## What root can and cannot do

Engram is meant to work without root; root is optional and never needed. On a **rooted phone**:

| Situation | What a root attacker can do |
| --- | --- |
| Phone off or Engram locked (no key in memory) | Copy the database and files: ciphertext. Call the Keystore key: on phones with TEE/StrongBox the key is non-extractable, but a root process running **as Engram's UID** may ask the Keystore to *use* it (unwrap MK) because we deliberately do not require a fresh biometric for each use (see decisions: STANDARD lock mode). So root plus the app's UID defeats the lock. Mitigation: Strong lock mode (planned), which binds the wrap key to recent device authentication. |
| Engram unlocked | Read process memory (MK, plaintext), hook the app (LSPosed/Frida), screenshot around `FLAG_SECURE`, read the screen. Nothing we do can stop this. |
| Sealed inbox | Can write junk envelopes; cannot read any. |
| A later capture module that uses root or LSPosed | Out of this document; it will be an optional separate module with its own consent. |

So: root **cannot** read a copy of the data directory taken without the device's Keystore; root **can** read the memory of a
running, unlocked Engram, and can (in the default lock mode) have the Keystore unwrap MK for the app's UID. A phone that is
rooted by its owner who knows this is fine; a phone that is rooted by an attacker is lost, as for every app.

## Residual risks we accept and say so

- Lock mode STANDARD (device-bound key, app-level biometric gate) is the default today; see above.
- A fresh install of the same app on a rooted phone could be tampered with by whoever installs it. Verify the release
  certificate fingerprint (published in the release notes).
- Embedding vectors approximate the text they come from. They are stored only inside the encrypted database.
- The model files come from third parties: we pin their SHA-256 and the licence of every one (`docs/models.md`).
