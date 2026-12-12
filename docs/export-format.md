# Engram export format, version 1

An export is one file that holds a whole memory: the event log, the items with their files, the people and places with the
corrections the person made, what they did with cards, and which capture sources they switched off. It is written by
`core/.../export/Exporter.kt` and read by `core/.../export/Restorer.kt`; `core/.../export/ExportFormat.kt` holds the constants and
the record codec. This document is the contract: a file that follows it restores; anything else is refused.

The format is meant to be reused later (a sync between two phones of the same person would send the same records). Nothing in this
version talks to a network: Engram has no network permission.

## Layout

```
"ENGX"                      4 bytes, ASCII
format                      1 byte  = 1
header length               2 bytes, big endian, at most 4096
header                      UTF-8 text, "key=value\n" lines in the fixed order below
body                        one STREAM-AEAD stream (docs/threat-model.md, "Files"): "ENGF" | 1 | 16 | salt (16) | chunks
```

### Header

Exactly these lines, in this order, each ending in `\n`. A reader refuses a missing, extra or reordered line.

| Key | Value |
| --- | --- |
| `engram-export` | `1` |
| `format` | `1` (the same as the format byte) |
| `schema` | the database schema version of the writer (`core/.../db/Schema.kt`); a reader refuses a schema newer than its own |
| `created` | milliseconds since 1970 (UTC) when the export started |
| `export_id` | 16 random bytes, hex: names this export, and salts its key |
| `kdf` | `hkdf-sha256` |
| `key` | `recovery`: the key is derived from the recovery key |
| `info` | `engram/export/v1`: the HKDF label |
| `chunk` | `65536`: the plaintext chunk size of the body |
| `check` | 16 bytes, hex: `HKDF-SHA-256(export key, no salt, "engram/export/check/v1", 16)` |

The header is plain on purpose (a person or a later tool can see what the file is, when it was made and with which format). It
holds no content and no key. It does show the time of the export, the size of the file and that it is an Engram export.

### Keys

```
entropy      = the 256 bits behind the 17-word recovery phrase (core/.../crypto/Recovery.kt)
recovery key = HKDF-SHA-256(entropy, no salt, "engram/recovery/v1")          (the key that also wraps the master key)
export key   = HKDF-SHA-256(recovery key, salt = export_id, "engram/export/v1")
chunk key    = HKDF-SHA-256(export key, salt = stream salt, "engram/stream/v1")  (inside StreamAead, as for every file)
```

The export key is never the database key or the file key, and it is different for every export (the export id is random). The vault
keeps neither the phrase nor the recovery key (decisions D23), so the person types the phrase when exporting; Engram checks it by
unwrapping its stored recovery copy of the master key and comparing with the open master key before writing anything (D41).

The `check` value lets a reader tell "wrong phrase" from "damaged file" before it reads any of the body: a phrase that is not a
phrase at all (wrong number of words, a word that cannot be one, a wrong check word) is `BAD_PHRASE`; a phrase that is valid but
gives another check value is `WRONG_PHRASE`. With 256 bits behind the phrase, the check value does not help anyone guess it.

### Body encryption

The body is the existing chunked AES-256-GCM format (64 KiB plaintext chunks; each nonce holds the chunk index and a last-chunk
flag). The associated data of **every** chunk is the stream's own 22-byte header followed by **all bytes of the export from `ENGX`
to the end of the header text**. So:

- any change to the header (a digit of `created`, the schema, the id) makes the first chunk fail;
- reordering, dropping or repeating chunks fails (index in the nonce);
- cutting the file anywhere fails: before the last chunk is authenticated with its last flag, the reader has not reached the end,
  and a restore only counts once it has read the end;
- appending anything after the last chunk fails.

### Records

The decrypted body is a sequence of records:

```
type (1 byte) | length (4 bytes, big endian) | payload (length bytes)
```

| Type | Name | Payload |
| --- | --- | --- |
| 1 | ROW | table code (1 byte), then fields |
| 2 | FILE_BEGIN | fields: `id, item_id, kind, mime, size, created_at` |
| 3 | FILE_DATA | raw bytes of the file, 1 to 65,536 |
| 4 | FILE_END | empty |
| 127 | END | fields: one integer, the number of ROW and FILE_BEGIN records |

A record is at most 4 MiB (an item's text is at most 256,000 characters); FILE_DATA at most 64 KiB. A longer length is refused as
`TOO_LARGE` before anything is allocated. A file declares its size and must have exactly that many bytes (at most 4 GiB).

**Fields**: a 2-byte count, then per field a tag and a value: `0` null; `1` signed 64-bit integer (big endian); `2` IEEE double
(big endian bits); `3` text as a 4-byte length and UTF-8 bytes. The count and every type must match the column list below
exactly; anything else is damage.

**Order**: ROW records in ascending table code, rows of one table in the writer's insertion order; then the files, each as
FILE_BEGIN, its FILE_DATA pieces in order, FILE_END; then END; then the end of the stream. Anything out of order, a FILE_DATA outside
a file, a row after the first file, a file for an item that is not in the export, a second END or data after END is refused.

### Tables of format 1

| Code | Table | Columns (in order) | What the writer puts in |
| --- | --- | --- | --- |
| 1 | events | seq, id, ts, source, kind, sensitivity, consent, app?, item_id? | all |
| 2 | items | id, kind, source, created_at, updated_at, title, text, due_at?, sensitivity, direction, sender?, app?, thread?, event_id, state | all |
| 3 | entities | id, type, name, norm, created_at, user_state | all (names, renames, merges, rejections) |
| 4 | entity_aliases | entity_id, alias_norm | all |
| 5 | extractions | id, item_id, kind, value, span_start, span_end, confidence (double), extractor, epoch_ms?, attrs, user_state, created_at | only `user_state != 'auto'` (confirmed, corrected, rejected) |
| 6 | links | id, src_type, src_id, rel, dst_type, dst_id, confidence (double), item_id?, extraction_id?, how, created_at, user_state | all except automatic extractor links |
| 7 | commitments | id, item_id, extraction_id?, direction, entity_id?, what, due_at?, state, confidence (double), created_at, user_state | judged by the user, or no longer open |
| 8 | capture_consents | source, enabled, updated_at, detail | all |
| 9 | card states | kind, item_id, anchor, state, created_at, shown_at?, acted_at?, snooze_until? | every card with an anchor (below) |

`?` marks a column that may be null. Integers are milliseconds since 1970 where they are times. Ids are the 26-character ids Engram
makes; a reader refuses an id that is not 1 to 64 letters and digits.

**Card anchors.** Cards are made again after a restore, and the facts behind them get new ids, so a card is identified by what it is
about: `reply_owed` by its item (anchor empty); `follow_up` by its promise, anchor = `direction + "\n" + what`; `travel` by its
booking, anchor = `value + "\n" + span_start`.

## What a restore does with it (format 1)

Restore goes into a **new, empty memory only** (D42); it never merges and never replaces. It runs in one database transaction:

1. Read and check the header; derive the key from the typed phrase and compare the check value (before any vault is made).
2. Insert events, items, entities, aliases; insert only the extractions, links and commitments the person made or judged (derived
   rows found in a file are skipped, whoever wrote them).
3. Before the first card state (or file, or END): run the same analysis as at capture on every item (facts, links, promises,
   full-text rows, vectors), drop people nothing refers to, and recompute the cards. Imported derived data is never trusted.
4. Apply each card state to the recomputed card with the same anchor (a card that is not made again, for example because its
   promise is done, is not brought back).
5. Store each file under a new random key and a new name, encrypting it while it is read. A picture or voice note without text is
   queued for OCR or transcription again.
6. Consents: a source that was **off** in the export stays off. Nothing is switched **on**: every other source starts at a new
   memory's default (sources that act without a gesture are off). Approvals of other apps (Cosmos Link) are not in the file. (D43)
7. On END: check the record count, then read to the end of the stream (this authenticates the last chunk). Write an audit row.

If any step fails (wrong phrase, damage, truncation, oversize, out of order, cancel, the memory locking) the transaction is rolled
back, the files written so far are deleted, and on the phone the new vault is deleted too.

Not in the file: the audit log and the counters (they describe this phone), Cosmos Link approvals, pending confirmations, jobs, the
search indexes, vectors, automatic facts and cards (all made again), keys, and captures still waiting in the sealed inbox (they are
filed at unlock, normally within seconds; one that arrives during an export is in the next one).

## Bounded memory

Both sides stream. The writer reads rows 64 at a time (keyset paging on rowid) and files 64 KiB at a time; the encrypting stream
holds one chunk back to know which chunk is the last. The reader holds at most two ciphertext chunks and one record. A test
(`ExportMemoryTest`) streams a 24 MiB file out and back and checks that the bytes taken in and handed on never differ by more
than 1 MiB.

## Versioning

A change to the layout, the header keys, the key derivation, the record types or a table's columns is a new format number (byte 5
and the `format` line both change). A new database schema that still fits these records only changes the `schema` line; a reader
refuses an export whose schema is newer than its own (`UNSUPPORTED_VERSION`). A later build that changes the schema must keep
reading format 1 records into its own tables, or move to a new format number.
