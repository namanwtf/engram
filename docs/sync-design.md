# Sync design (draft for review)

**Status: draft / request for comments. No code, no network, nothing decided.** This document works out *how* Engram might sync a
memory between a person's own devices. It changes no behaviour: Engram still ships with no `INTERNET` permission
(`tools/ci/manifest_check.py`, D11), and nothing here is built until the owner has read it and chosen among the open questions in the
last section. It is written to be read top to bottom once, then argued with.

The *whether* and the *shape* are already set (see "What the owner has said"); the *how* is open. Where this document states a
constraint as the owner's, that was **relayed second-hand and still needs the owner's confirmation** — it is written down so a wrong
assumption is easy to spot and correct, not treated as settled.

## What the owner has said (to confirm)

These came relayed, not first-hand, so please correct any that are wrong:

- Sync is **end-to-end encrypted** and **peer-to-peer, with no server in the middle**. Anything in the middle sees only scrambled
  data and never the keys (plan.md: "The relay in the middle holds only scrambled data and never the keys").
- The key exchange **resists future quantum computers**: classical **plus ML-KEM** (a hybrid, so it is at least as strong as today's
  best even if ML-KEM were later broken) (plan.md).
- **Engram runs it itself**, the way a notes app syncs — not a feature bolted onto someone else's cloud account.
- It must reach **iOS, Android, Windows, Mac and Linux**.
- **Syncthing-like** options are worth considering.
- The owner **does not use Google Drive**; they use **iCloud** and **Proton**.
- Secrets never leave the device, in every case (plan.md). Calls and places never leave the phone (D142) — so they never sync either.

## What the owner decided (this session)

Settled with the owner directly, in plain terms; the rest of the open questions can wait.

- **Speed: within seconds.** Notes should appear on the other devices in seconds, not minutes — so devices sync **directly** with each
  other (fastest on the same network). This makes direct device-to-device (transport option A) the target, not a late phase, and
  carries a consequence to face when building: Engram would need to use the network, a change from today's **no `INTERNET`
  permission**. The encrypted folder carrier (option C) can still serve as an offline/when-apart fallback, but it is no longer the whole
  of v1.
- **Lost device: can be cut off.** The owner wants to remove a lost or retired device so it stops receiving notes. That settles the key
  model in favour of **per-device keys wrapping a rotatable data key** (model (b)): revoke = stop wrapping to it and rotate, so it is
  genuinely cut off, not merely asked to leave.
- **Deleting: archive, not erase.** A normal delete moves a note to an **archive** rather than wiping it, and **editing it again brings
  it back** (the archive action kept in history). This is gentler than both options first drafted and dissolves the sync conflict
  entirely: because a delete loses nothing, a concurrent edit on another device simply un-archives — no device ever loses what the
  person wrote. This is distinct from **forget**, which stays the deliberate, permanent wipe (plan.md) and still propagates as a durable
  tombstone.

## Goals and non-goals

**Goals**
- One memory, the same on every device the person owns, kept in step without a service in the middle that could read it.
- Confidentiality and integrity end to end: a relay, a cloud drive, or a thief of the transport sees only ciphertext.
- Works offline and catches up later; no account, no sign-in, no phone-home.
- Survives a lost device without losing the memory, and lets a lost device be cut off.
- Reaches the five platforms, eventually — honestly phased, because four of them have no Engram today.

**Non-goals**
- No central server that stores or routes plaintext. (A *relay* that only forwards ciphertext for NAT traversal is not that, and is
  optional — see transports.)
- No new always-on background network service beyond what each platform cleanly allows.
- Not multi-user or shared-with-others sync: this is one person's own devices only. Sharing a note with another person is a separate,
  later question and out of scope here.
- Not a replacement for the encrypted folder backup; sync can *reuse* it (see "The folder backup as a carrier").

## Where Engram is today (the honest starting point)

- Engram is **Android/Kotlin only**. There is no iOS, Windows, Mac or Linux client. "Reach five platforms" is therefore mostly a
  *client-does-not-exist-yet* problem, not a protocol problem. The protocol should be defined so a second, non-Android client can
  implement it from this document alone.
- The memory is an **encrypted SQLite vault**. Writes already flow through an **append-only event log** (the thing the export writes
  first); items, people, places, cards, to-dos, facts and roll-ups are projections the app rebuilds. This is the single most useful
  fact for sync: an append-only log of intent is far easier to merge than mutable rows.
- Keys today (docs/export-format.md): a **17-word recovery phrase** → 256 bits of entropy → `HKDF-SHA-256` under separate labels →
  the **recovery key** (wraps the master key) and the **export root** (encrypts an export). They are siblings; neither is derived from
  the other; Engram keeps neither the phrase nor the recovery key at rest (D23). An export/backup is one `STREAM-AEAD` body under the
  export root — i.e. **already fully encrypted end to end**, which the folder-carrier idea leans on.
- An **encrypted folder backup already exists**: `SafBackupFolder` writes `.engram` files to any folder the person picks through the
  system folder picker (phone, SD card, USB, or a folder inside their own iCloud/Proton/other drive app). Engram talks only to the
  folder's app on the phone, never to a network (D131). Automatic backups run while locked (D130–D139).

## The pieces

### 1. Pairing (how two devices come to trust each other)

A device is admitted to the "device set" by an existing member, in person, over a short-lived channel — no server account.

- **Introducer and joiner.** The joiner shows a code; an already-trusted device scans or reads it. The code carries the joiner's
  **device public keys** (identity + a KEM public key) and a nonce.
- **Short authentication string (SAS).** After the first key agreement, both screens show the same short number/word string derived
  from the transcript; the person confirms they match. This defeats a man-in-the-middle on the pairing channel without a trusted
  server. (Same idea as Signal's safety numbers / Syncthing's device IDs shown for comparison.)
- **Admission.** The introducer signs the joiner into the device set (a signed membership record in the event log — see below), and
  hands over the material the joiner needs to derive the vault keys. Two candidate models for that hand-over, for the owner to choose:
  - **(a) Shared recovery phrase.** Every device holds the same 17-word phrase (entered once, or transferred during pairing). Simple;
    matches today's recovery model; but the phrase is the whole memory, so transferring it over the pairing channel must be done with
    care (it is encrypted to the joiner's KEM public key, never shown to the relay).
  - **(b) Per-device keys wrapping a shared data key.** A single symmetric **memory data key** encrypts syncable content; each device
    has its own identity keypair; the data key is wrapped to each admitted device's public key. Revoking a device stops wrapping to it
    and (ideally) rotates the data key. More moving parts, but revocation is cleaner and no device-to-device phrase transfer is needed.
- **Recommendation to debate:** (b), because device revocation (below) is a stated need and (a) makes revocation mostly theatre (a
  removed device still knows the phrase). (a) is the smaller first step if v1 is Android↔Android only.

### 2. Device keys and identity

- Each device generates, on first run, a long-lived **identity signing keypair** (Ed25519) and a **KEM keypair** for the hybrid
  exchange (X25519 **+ ML-KEM-768**, combined so the session key needs both secrets — a standard hybrid KEM construction).
- A device's **ID** is a hash of its identity public key (shown for the SAS and in a "your devices" screen).
- The **device set** is the list of admitted devices, each as a signed record: who admitted it, when, its public keys. It lives in the
  event log and syncs like everything else, so every device converges on the same roster.
- **Session keys** are per-link and ephemeral (forward secrecy): the hybrid KEM establishes a fresh session key for each connection or
  each re-key interval; long-lived keys authenticate, they do not encrypt bulk data.

### 3. What crosses the wire

- **Encrypted event-log deltas**, never plaintext, never whole decrypted notes. Each device keeps a vector of "how far I've seen each
  device's log"; it requests and sends only the records past the other side's watermark.
- **Attachments** (images, audio) as separate **encrypted blobs**, content-addressed by a hash of the ciphertext, fetched on demand so
  a text sync is not blocked by a large file.
- **Never:** secrets (codes, passwords, cards, bank, health — they never leave the device at all), and **calls and places** (D142:
  local-only; they are not in the event log's syncable set and must be excluded explicitly, with a test, exactly as the export and the
  Link already exclude them).
- **Metadata exposure:** even with ciphertext payloads, a transport can see *that* two devices sync, roughly *when*, and *how much*.
  The design should minimise this (padding, batching) and the owner should say how much metadata leakage to a relay is tolerable —
  this is a real decision, not a detail.

### 4. The conflict model (notes and edits)

Lean on the append-only log. Each record is `(device_id, lamport_counter, payload)`; the pair `(device_id, counter)` is a total order
per device and a stable global id. Merging is "union the logs, then re-project." The open choice is how concurrent *edits to the same
thing* resolve:

- **Append-only facts (most of the memory).** Captures, AI sessions, to-do state changes, forgets, people/place corrections,
  card actions — these are **events**, not mutable rows. Two devices adding events concurrently just interleave; no conflict. This is
  already how Engram records intent, so most of the memory needs no conflict resolution at all.
- **Fields that are genuinely mutable** (a note's title/body if edited on two devices at once, a to-do toggled open/done on both):
  - **Last-writer-wins per field**, ordered by a **hybrid logical clock** — a per-device counter is the primary order and a coarse
    wall-clock value only breaks a tie — is the simple choice and is almost always right for a single person who rarely edits the same
    note on two offline devices at the same second. The counter being primary matters: a device with a wrong clock cannot win every
    conflict, which it could if wall-clock time decided.
  - **A text CRDT** (e.g. RGA/Yjs-style) for note bodies would merge concurrent edits character-wise instead of dropping one side.
    Heavier; probably overkill for personal notes but worth naming.
  - **Recommendation to debate:** per-field LWW for v1, with the event log preserving the losing edit so nothing is ever truly lost
    (the "overwritten" text stays in history and could be surfaced). Revisit a text CRDT only if real conflicts show up.
- **Forgetting / deletion.** A forget is already an event that wipes rows and "synced copies" (plan.md). It must propagate as a
  **tombstone** that every device applies and that is durable, so a device offline during the forget still forgets on catch-up. The
  open question — and it belongs to the owner, because it is about what Engram *is* — is how a forget races a concurrent *edit* on
  another device:
  - **Delete-wins:** the tombstone beats the edit; the note stays gone. Simple and unambiguous, but on a memory app it can silently
    swallow an edit the person made and meant to keep.
  - **Edit-after-delete revives:** an edit whose logical clock is *after* the forget brings the note back, with the forget kept in
    history. This fits Engram's whole reason to exist — forgetting is deliberate, and losing an edit you just made is worse than a note
    you thought gone coming back — at the cost of a note occasionally reappearing after a delete-then-edit race.
  - A **true concurrent** race (edit and forget neither after the other) still needs a rule; delete-wins is the safe default there,
    with the losing edit preserved in history either way.
  - **Recommendation to debate:** edit-after-delete revives (Engram's bias is against losing what the person made), delete-wins only
    for genuinely concurrent races. This goes to the owner as one of the decisions below.

### 5. Transports (the main trade-off)

Three families, not mutually exclusive — v1 can pick one and leave the protocol open to the others.

| Option | How it reaches devices | Pros | Cons / cost |
| --- | --- | --- | --- |
| **A. Direct P2P** | LAN discovery (mDNS/DNS-SD) for same-network; a **relay** (TURN-like, ciphertext-only) + hole-punching for different networks | True "no server"; low latency; the relay never holds data at rest | Engram must run/pay-or-self-host a relay for NAT traversal; iOS background networking is restricted; most new code |
| **B. Embed a Syncthing-like engine** | Reuse an existing block-exchange protocol + global/local discovery + community relays | Proven P2P, cross-platform libraries exist, solves discovery+relay+NAT | Large dependency and threat surface; must still encrypt *above* it (its model is folder-trust, not per-record E2E); licensing/footprint; mobile background limits remain |
| **C. Folder carrier** (see next section) | Write encrypted deltas into the existing backup folder, which the person already syncs via **their own** iCloud/Proton/other drive | **Zero new network code**, no relay, no manifest change; rides a channel the person already trusts; naturally cross-platform; async-offline by nature | Not real-time (depends on the drive's own sync cadence); the drive provider sees file sizes/timing (ciphertext only); needs careful concurrent-writer handling in the folder |

iOS/desktop background execution is a cross-cutting constraint: A needs long-lived sockets iOS resists; C needs only "write a file when
something changes, read files when they appear," which every platform allows. That alone makes C the most portable starting point.

**Latency and "realtime" (to confirm).** The owner is said to want sync to feel realtime. The folder carrier (C) cannot promise
that: iCloud and Proton move files on their own schedule, minutes rather than seconds. So C is right for a first version that is
correct, private and portable — but **direct LAN/P2P (A) is the step straight after v1**, not a distant one, whenever both devices are
on and reachable (especially on the same network, where no relay is even needed). The two compose: the same signed records flow either
way, so a pair of devices can go fast over the LAN and fall back to the carrier when apart. Where realtime sits against breadth of
platforms is a priority call for the owner (see decisions).

### 6. The folder backup as a carrier (the pragmatic v1)

Engram already writes **fully end-to-end-encrypted** `.engram` files to a user-chosen folder, and that folder can live inside the
person's **own iCloud or Proton drive**, which already syncs across their devices. Sync can ride that exact channel:

- Instead of (or alongside) whole snapshots, each device writes **incremental encrypted delta files** — its new event-log records
  since its last write — named by `(device_id, range)`, into an agreed subfolder.
- Every device reads the deltas the others wrote (the drive having carried them), applies the ones past its watermark, and writes its
  own.
- The drive provider (Apple, Proton) is exactly the "relay that holds only scrambled data": the payload is already encrypted under the
  memory keys, not the drive's. No Engram relay to run; no `INTERNET` permission needed on Android (the drive's own app moves the
  bytes); naturally offline-tolerant.
- Concurrency in a shared folder is handled by **append-only, device-scoped filenames** (no two devices write the same file) plus a
  periodic compaction a single device performs and signs.
- **Half-synced files are expected, not an error.** A drive can expose a delta file while it is still uploading, so a reader must never
  apply a partial one: a device **publishes atomically** (write to a temporary name, then rename into place) and each file **ends with
  its length and a signature** the reader checks before applying — a file that does not yet verify is simply skipped and retried on the
  next pass. Because files are device-scoped and append-only, two devices writing at once never corrupt each other; the worst case is a
  reader waits a cycle for a file to finish arriving.
- **Limits to state plainly:** latency is the drive's, not ours (minutes, not seconds); it leans on the person having a drive they
  sync; and it is a carrier, not a protocol — the pairing, keys, deltas and conflict model above still apply on top of it.

This is attractive as **v1** precisely because it is the smallest safe step: it reuses shipped, audited encryption and a shipped
folder mechanism, needs no relay and no network permission, and is portable to any platform that can read and write files in a synced
folder. True P2P (option A) can come later for low latency, using the same records and keys.

### 7. Cross-platform reality

- "Reach iOS/Android/Windows/Mac/Linux" means **new clients**, which is the large part of the work, not the protocol.
- Two routes, for the owner to weigh:
  - **Native clients per platform** — most work, best fit, biggest maintenance surface.
  - **The step-7 "computer companion"** already on the roadmap (plan.md: "a small companion that serves memory to desktop AI apps with
    no cloud in between") could double as the **desktop sync node** for Windows/Mac/Linux, leaving only iOS as a separate mobile
    client. This folds sync and the companion into one effort and is likely the cheaper path.
- Whichever route, this document's protocol (records, keys, conflict rules, carrier) is the shared contract every client implements —
  so it should be written as carefully as the Cosmos Link spec, versioned, and live under `spec/` once the owner settles the how.

### 8. Threat model additions

New surfaces sync introduces, to fold into `docs/threat-model.md` when built:

- **A compromised relay or drive provider.** Mitigated by end-to-end encryption of every payload; the provider never holds keys.
  Residual: metadata (who/when/how-much) — minimise and disclose.
- **A malicious or stolen paired device.** It already holds the memory, so the defence is **revocation**: remove it from the device
  set, stop wrapping the data key to it, **rotate** the data key so future content is unreadable to it. Past content it already synced
  is, honestly, already on it — say so.
- **Pairing man-in-the-middle.** Defeated by the SAS confirmation; never auto-trust a device without it.
- **Rollback / replay on the carrier.** A dropped or replayed delta file must not corrupt state: records are idempotent by
  `(device_id, counter)`, signed, and a device rejects a gap it cannot bridge until the missing range arrives.
- **Quantum "harvest now, decrypt later."** The hybrid X25519+ML-KEM exchange is specifically to blunt this for the key agreement; the
  data-at-rest keys and the recovery phrase's entropy budget should be reviewed against the same bar.
- The **no-`INTERNET`-permission** invariant: option C keeps it; options A and B break it, and `tools/ci/manifest_check.py` and D11
  would need a deliberate, documented change (plan.md already anticipates "D5's `ACCESS_NETWORK_STATE` clause rewritten").

## A phased proposal (to react to, not a commitment)

Updated for the owner's choices: speed first (direct device-to-device), per-device revocable keys, delete-archives. The phases below
put direct sync at the centre; the carrier is a fallback, not the main road.

1. **v0 — this document.** Agree the records, keys and rules on paper.
2. **v1 — direct Android↔Android sync.** Pairing (introducer/joiner + a short check string); per-device keys wrapping a rotatable data
   key; encrypted event-log deltas over the local network when devices are together (seconds); delete-archives + revive; forget as a
   durable tombstone. The encrypted folder carrier rides alongside as the when-apart/offline fallback. This is where the no-`INTERNET`
   exception gets designed and scoped tightly (sync only).
3. **v2 — away-from-home reach:** a ciphertext-only relay for when the two devices are on different networks and not both reachable
   directly, so "within seconds" holds beyond the same Wi-Fi.
4. **v3 — the desktop companion as a sync node** (Windows/Mac/Linux), reusing the same records and keys.
5. **v4 — iOS client.**

## Decisions needed from the owner

The owner settled speed, lost-device and deleting this session (see "What the owner decided"); those three are marked **DECIDED** below.
The rest still wait.

1. **Confirm the shape** relayed above (E2E + P2P-no-server, hybrid PQ key exchange, five platforms, Syncthing-like considered,
   iCloud/Proton not Google Drive). Correct anything wrong.
2. **Transport:** **DECIDED — direct device-to-device (option A) is the target**, for the within-seconds speed the owner chose; the
   encrypted folder carrier (C) stays as the when-apart/offline fallback. Still open: whether a v1 starts carrier-first to prove the
   protocol, or goes straight to direct sync.
3. **Key/pairing model:** **DECIDED — per-device keys wrapping a rotatable data key (b)**, so a lost device can be truly cut off.
4. **Speed vs. breadth:** **DECIDED — speed (within seconds) is the priority**, so direct sync comes before reaching more platforms.
5. **Platforms and the desktop route:** Android first (confirmed by the speed choice). Still open: build native desktop clients, or make
   the step-7 computer companion the desktop sync node?
6. **Conflict policy (edits):** per-field last-writer-wins with history kept (recommended), or invest in a text CRDT for note bodies?
   (Deleting is already decided — archive + revive — so this is only about two devices editing the *same* note at once.)
7. **Deleting:** **DECIDED — delete archives (recoverable), editing revives; forget stays the permanent wipe.**
8. **Metadata tolerance:** how much may a relay or drive provider learn (that sync happens, when, how much)?
9. **Dependencies:** acceptable to embed a third-party sync/crypto library (for ML-KEM, for example), or keep it all first-party?
10. **The `INTERNET`-permission line:** the within-seconds choice means Engram will need network access, so the long-standing
   no-`INTERNET` rule (D11, `tools/ci/manifest_check.py`) will need a deliberate, documented exception. Still open: how tightly to scope
   it (only sync, only to paired devices/relay) so nothing else can reach the network.

---

*This is a design note for discussion. It commits Engram to nothing and must not be merged as a contract; once the owner settles the
open questions, the agreed protocol graduates to a versioned spec under `spec/` and the threat model is updated to match.*
