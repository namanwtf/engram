# Engram export format, versions 1 and 2

An export is one file that holds a whole memory: the event log, the items with their files, the people and places with the
corrections the person made, what they did with cards, and which capture sources they switched off. It is written by
`core/.../export/Exporter.kt` and read by `core/.../export/Restorer.kt`; `core/.../export/ExportFormat.kt` holds the constants and
the record codec. This document is the contract: a file that follows it restores; anything else is refused.

Automatic backups (decisions D130 to D139) are named `engram-backup-<set>-<UTC time>.engram` in the folder the person picked. One
made with "Back up now" is an export in this format; the nightly one, made while Engram is locked, is a vault snapshot in **snapshot
format 1** (the last section below). The restore screen tells them apart by their first four bytes (`ENGX` or `ENGS`).

Engram writes **format 2** (database schema 16) and reads formats 1 and 2. Format 2 is format 1 with one more field at the end of
a commitment's record, who wrote it (`origin`, D352), and, from schema 11, one more at the end of an item's record, whether the person
pinned it (`pinned`, D419); schema 12 only allows a place the label `hotel` (D424); schema 13 adds two more at the end of an item's
record, its type and who gave it (`type`, `type_by`, D425); schema 14 adds table 19, where each note's thing lives (`origins`,
D426); schema 15 adds tables 20 and 21, what Engram knows about the person (`facts`) and the hashes of what they said is not
true (`fact_rejections`, D439); schema 16 adds five more at the end of a commitment's record, who sent it over the Link, the
label it gave, its reminder, when it was ticked off and when it last changed (`author`, `label`, `remind_at`, `done_at`,
`updated_at`, D441). Everything else below holds for both. An older Engram, which reads
format 1 only, refuses a format 2 file as made by a newer Engram, and one that reads format 2 up to schema 10, 11, 12, 13, 14 or 15 only refuses a
file of a later schema the same way.

The format is meant to be reused later (a sync between two phones of the same person would send the same records). Nothing in this
version talks to a network: Engram has no network permission.

## Layout

```
"ENGX"                      4 bytes, ASCII
format                      1 byte  = 2 (1 in files of schemas 5 to 9)
header length               2 bytes, big endian, at most 4096
header                      UTF-8 text, "key=value\n" lines in the fixed order below
body                        one STREAM-AEAD stream (docs/threat-model.md, "Files"): "ENGF" | 1 | 16 | salt (16) | chunks
```

### Header

Exactly these lines, in this order, each ending in `\n`. A reader refuses a missing, extra or reordered line.

| Key | Value |
| --- | --- |
| `engram-export` | `1` |
| `format` | `2` (the same as the format byte); `1` in a format 1 file |
| `schema` | the database schema the file holds: `12` when written (`ExportFormat.SCHEMA`). A reader accepts `10` to `12` in format 2 and `5` to `9` in format 1 (`FORMAT1_MIN_SCHEMA` to `FORMAT1_SCHEMA`) and refuses any other value, as older or newer |
| `created` | milliseconds since 1970 (UTC) when the export started |
| `export_id` | 16 random bytes, hex: names this export, and salts its key |
| `kdf` | `hkdf-sha256` |
| `key` | `recovery-phrase`: the key is derived from the entropy of the recovery phrase |
| `root_info` | `engram/export-root/v1`: the HKDF label of the export root |
| `info` | `engram/export/v1`: the HKDF label of the export key |
| `chunk` | `65536`: the plaintext chunk size of the body |
| `check` | 16 bytes, hex: `HKDF-SHA-256(export key, no salt, "engram/export/check/v1", 16)` |

The header is plain on purpose (a person or a later tool can see what the file is, when it was made and with which format). It
holds no content and no key. It does show the time of the export, the size of the file and that it is an Engram export.

### Keys

```
entropy      = the 256 bits behind the 17-word recovery phrase (core/.../crypto/Recovery.kt)
export root  = HKDF-SHA-256(entropy, no salt, "engram/export-root/v1")
export key   = HKDF-SHA-256(export root, salt = export_id, "engram/export/v1")
chunk key    = HKDF-SHA-256(export key, salt = stream salt, "engram/stream/v1")  (inside StreamAead, as for every file)

(for comparison, not used by an export:
recovery key = HKDF-SHA-256(entropy, no salt, "engram/recovery/v1")          the AES-GCM key of the vault's recovery wrap, mk.rec)
```

The export root and the recovery key are siblings: both come straight from the entropy under their own labels, so neither is
derived from the other and an export key says nothing about the key that wraps the master key in `mk.rec`. The export key is never
the database key or the file key, and it is different for every export (the export id is random). The vault
keeps neither the phrase nor the recovery key (decisions D23), so the person types the phrase when exporting; Engram checks it by
unwrapping its stored recovery copy of the master key and comparing with the open master key before writing anything (D91).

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
| 3 | FILE_DATA | raw bytes of the file: the record length is the number of bytes, 1 to 65,536 (the writer fills each piece up to 65,536 as far as the stored file gives them, so pieces may be shorter; a reader takes any length in that range) |
| 4 | FILE_END | empty |
| 127 | END | fields: one integer, the number of ROW and FILE_BEGIN records |

A record is at most 4 MiB (an item's text is at most 256,000 characters); FILE_DATA at most 64 KiB. A longer length is refused as
`TOO_LARGE` before anything is allocated. A file declares its size and must have exactly that many bytes (at most 4 GiB).

**Fields**: a 2-byte count, then per field a tag and a value: `0` null; `1` signed 64-bit integer (big endian); `2` IEEE double
(big endian bits); `3` text as a 4-byte length and UTF-8 bytes. The count and every type must match the column list below
exactly; anything else is damage.

**Known values**: a reader refuses (as damage, never by falling back to a default) an item `kind` other than `note, message,
screenshot, photo, voice, web, event, other`; a `sensitivity` (items and events) other than `general, personal, sensitive`; a
`direction` other than `incoming, outgoing, self`; an item `state` other than `active, done, archived`; a file `kind` other than
`image, audio, file, thumb` (`thumb` only in a file of schema 8 or later); a `mime` that is not `type/subtype` of letters, digits and `!#$&^_.+-` (at most 127 characters); an `image`
file or a `thumb` whose mime is not `image/...` or an `audio` file whose mime is not `audio/...`; a `thumb` (the small preview of a
screenshot, D192) larger than 256 KiB (`TOO_LARGE`), of an item that is not a screenshot, or a second one for one item; an
`image_expiry` row in a file of schema 5, 6 or 7, with a `state` other than `keep, removed`, a time that is not positive, or for an item that is
not a screenshot, and (checked at END) a `removed` row whose item came with its full image; an item `source` or a consent key whose source
(the part before `:`) is not a capture source of this build; a `source_hash` or `key_hash` that is not 64 lower-case hex digits; a
`recognized_text.kind` other than `ocr`; a confidence outside 0 to 1; a `model_id` longer than 100 characters or a transcript
`language` longer than 40; a `sender`, `app`, `thread`, source key or consent identity longer than 1000 characters (capture keeps
them within that: a longer source key is cut and ends with the SHA-256 of the whole key); a transcript or a reading for an item that
is not in the export, or (checked at END) for a file that did not come with its item. A transcript whose `attachment_id` is empty is
the person's own words on a voice note with no audio: it is kept when that item has no audio file, and is damage when it has one.
Ids are checked in events, items, entities, aliases, facts, links (`id`, `src_id`, `dst_id`, `item_id`, `extraction_id`), promises
(`id`, `item_id`, `extraction_id`, `entity_id`), transcripts and readings. A consent row for `manual` (a note typed in Engram, which
has no switch) is skipped. Two items with the same `source` and `source_key` are damage too (the unique index). A sensitivity is
never lowered by a restore.

**Order**: ROW records in ascending table code, rows of one table in the writer's insertion order; then the files, each as
FILE_BEGIN, its FILE_DATA pieces in order, FILE_END; then END; then the end of the stream. Anything out of order, a FILE_DATA outside
a file, a row after the first file, a file for an item that is not in the export, a second END or data after END is refused.

### Tables of formats 1 and 2

| Code | Table | Columns (in order) | What the writer puts in |
| --- | --- | --- | --- |
| 1 | events | seq, id, ts, source, kind, sensitivity, consent, app?, item_id? | all |
| 2 | items | id, kind, source, created_at, updated_at, title, text, due_at?, sensitivity, direction, sender?, app?, thread?, event_id, state, source_key?, source_hash?, summary?, pinned (schema 11 on: 0 or 1), type, type_by (both schema 13 on) | all. `type` is one of `note`, `journal`, `topic`, `learned`, `highlight`, `skill`, `code`, `ai_session`, `screenshot`, `photo`, `video`, `voice`, `link`, `document`, `message`, `event`, `call`, `place`; `type_by` is `capture` or `person`, and a `person` type is never `call` or `place` (D425) |
| 3 | entities | id, type, name, norm, created_at, user_state | all (names, renames, merges, rejections) |
| 4 | entity_aliases | entity_id, alias_norm | all |
| 5 | extractions | id, item_id, kind, value, span_start, span_end, confidence (double), extractor, epoch_ms?, attrs, user_state, created_at | all except what the rules found and nobody judged (`user_state = 'auto' AND extractor LIKE 'extractor:%'`): so the person's confirmed, corrected and rejected facts, and the facts a source stated (a calendar event's time, place, attendees: extractor `source:calendar`), and the rules' fact of a promise the person judged (`kind = 'promise'` that a commitment with `user_state != 'auto'` points at). The restore keeps such a promise fact only until the analysis, which keeps its id when it finds it again and deletes it when it does not, so a promise in the person's own words stays tied to it and is not made a second time; an older Engram drops it, as it always did |
| 6 | links | id, src_type, src_id, rel, dst_type, dst_id, confidence (double), item_id?, extraction_id?, how, created_at, user_state | all except automatic extractor links |
| 7 | commitments | id, item_id, extraction_id?, direction, entity_id?, what, due_at?, state, confidence (double), created_at, user_state, origin (format 2 only), author?, label?, remind_at?, done_at?, updated_at? (schema 16) | judged by the user (among them the to-dos written by hand, `kept`, schema 9), written or edited by the person (`origin = 'person'`), sent by another app (`origin = 'app'`, schema 16), or no longer open. `origin` is `rules`, `atom` or `person` (schema 10, D351), or `app` (schema 16, D441); a `kept` row is always `person`, a `person` row is never `auto`, and an `app` row always has its `author` (1 to 200 characters). `label` is 1 to 40 characters; the three times are not negative; `done_at` only on a row that is `done` |
| 8 | capture_consents | source, enabled, updated_at, detail, identity? | all (per source, per app `notification:<package>`, per calendar `calendar:<id>` with the identity it was given for) |
| 9 | source_tombstones | source, key_hash, created_at | all: the SHA-256 (hex) of the source key of each item forgotten on its own |
| 10 | transcripts | item_id, attachment_id, model_id, language, confidence (double), created_at, updated_at, user_state | all |
| 11 | recognized_text | id, item_id, attachment_id?, kind, text, confidence (double), model_id, created_at | all, with a blank `text` for a picture read that held no text (so it is not read again) |
| 12 | card states | kind, item_id, anchor, state, created_at, shown_at?, acted_at?, snooze_until? | every card with an anchor (below) |
| 13 | calls | item_id, number, name?, type, started_at, duration_s, presentation, name_by_user | all (schema 6, D140) |
| 14 | places | id, name, label, lat (double), lon (double), radius_m (double), state, created_at, updated_at | all: named places and the ones the person asked not to be asked about, or left a one-time question about unanswered (D424) (schema 6, D143). `label` is empty, `home`, `work`, `gym`, or `hotel` (schema 12 on, D424) |
| 15 | stays | item_id, lat (double), lon (double), accuracy_m (double), arrived_at, left_at, place_id? | all (schema 6, D141) |
| 16 | matters | id, kind, target, name, value, entity_id?, ends_at?, created_at, updated_at | all: important people (`person`, target the normalized name), goals (`goal`, target the id), work and personal labels (`label`, target `app:<package>`, `person:<normalized name>` or `item:<item id>`, value `work` or `personal`; an `item:` label has an empty name and no entity, and its item must be in the file) (schema 7, D170, D172) |
| 17 | feedback | id, ts, signal, item_id, shown, person?, app?, goal_id?, off | all: each "Not important" (`less`) and "More like this" (`more`) tap, what it was shown as, the features it teaches, and the features undone (`off`, a comma list) (schema 7, D173) |
| 18 | image_expiry | item_id, state, at | all (schema 8): per screenshot, `keep` (the person keeps its full image) or `removed` (its full image was removed at `at`; its text, facts and preview stay) (D190, D193) |
| 19 | origins | item_id, kind, url?, app?, location?, label?, at, how | all (schema 14, D426): at most one per note, where its thing lives. `kind` is `web` (an http or https `url`), `file` (a `content://` `location` that is not the gallery's, and its file name as `label`), `calendar` (an event id of 1 to 19 digits as `location`) or `app` (only `app`, a package or an app's name, and the time); `how` is `capture`, `screen` (a web address read from a screenshot; `web` only) or `backfill`. `at` is positive. Only for a note from a share, a screenshot, a notification, the calendar or another app over Cosmos Link that is not a call or a stay, and its item must be in the file. `gallery` (the person's own photos and videos) is kept for a later schema and is damage here |
| 20 | facts | id, type, text, norm, about?, valid_from, valid_to?, superseded_by?, origin, confidence (double)?, gated, seen_days, source, author, note_id?, sensitive?, in_profile, pinned, created_at, updated_at | all (schema 15, D439): what Engram knows about the person, one line each. `id` is `f_` and 1 to 64 letters or digits; `type` is `fact`, `pref` or `lesson`; `text` is 1 to 300 characters as Engram cleans them; `norm`, its compared form, is worked out again from it at restore; `about` at most 80; `valid_to`, if any, not before `valid_from`; `superseded_by` a fact id; `origin` is `user`, `extracted` or `inferred`; `confidence` 0 to 1; `gated` 1 only for `inferred`; `seen_days` at most 3 local epoch days, comma-separated; `source` 1 to 80 and `author` 1 to 200 characters; `note_id` an item in the file; `sensitive` one of `health`, `money`, `identity`, `beliefs`, `intimate`, `location`, `legal`; `in_profile` and `pinned` 0 or 1 |
| 21 | fact_rejections | hash, created_at | all (schema 15, D439): the SHA-256 (64 lower-case hex characters) of the compared form of each text the person marked "Not true", never its words; each once |

Format 1 is written at database schema 9 (`FORMAT1_SCHEMA`) and read at schemas 5 to 9 (`FORMAT1_MIN_SCHEMA` to `FORMAT1_SCHEMA`):
a reader refuses any other value as an unsupported version, saying whether the file is older (an earlier schema) or newer. Schema 6
only added tables 13 to 15 (calls, places, stays, D145), which come after all the others; each table knows the schema it came with,
so a schema 5 file is read as it is (it has none of them) and a schema 5 file that holds one is refused as damaged. Schema 7 only
added tables 16 and 17 (what matters to the person, D170 and D173) in the same way: a file of schema 5 or 6 has none of them. The
restore checks every row of them (known kinds, signals and features, a normalized person, a goal whose target is its id, a label's
target form, the feedback's item and goal in the file). Schema 8 only added table 18 and the file kind `thumb` (the small preview of a
screenshot, D192, D193), in the same way: each file kind also knows the schema it came with (`FILE_KINDS_SINCE`), so a file of an
earlier schema that holds either is refused as damaged. Schema 9 changed no table: it only allowed the user state `kept` on a
commitment (a to-do the person wrote by hand, D281, D285), so a file of an earlier schema that holds one is refused as damaged, and
an older Engram refuses a schema 9 file as made by a newer Engram rather than calling it damaged. Schema 10 added a column to a
table, which format 1 cannot carry, so it is format 2 (D352): a commitment's record ends with `origin`, and a reader decodes a
record with the columns of the file's own schema (`Col.since`), so a format 1 record has eleven fields and a format 2 record twelve;
any other count is damage. A commitment from a format 1 file is restored with origin `person` when it is a hand-written to-do
(`kept`) and `rules` otherwise, as the migration to schema 10 sets them; a to-do the person reworded before schema 10 (`corrected`)
is the rules' there too, since nothing then said who wrote its words. Schema 10's other table, `digests` (what Atom's on-device
model made of a capture, D350), is not exported: it is made again from the text after a restore, as the rules' titles are. Schema
11 (D419) added `items.pinned`, the note the person pinned on the Note screen; format 2 holds schemas 10 and 11, an item's record of
a schema 11 file has nineteen fields (eighteen at schema 10), its last only 0 or 1 (anything else, or a missing field, is damage), and
an item from a schema 10 or format 1 file is restored unpinned. Schema 12 (D424) changed no table: it only allowed the place label
`hotel`, so a file of an earlier schema that holds one is damaged, and an older Engram refuses a schema 12 file as made by a newer
Engram rather than calling it damaged (as schema 9 did). Schema 13 (D425) added `items.type` and `items.type_by`: an item's record of
a schema 13 file has twenty-one fields; a type outside the list above, a `type_by` other than `capture` or `person` (`ai` is kept for
a later schema), a `person` type of `call` or `place`, or a missing field is damage. An item from a file of an earlier schema is
restored with `type_by = capture` and the type the migration to schema 13 gives it, worked out from its source, kind and the types
of its files (other than a screenshot's preview) once all its files are in: by source (`screenshot`, `call_log`, `places`,
`calendar`, `notification`, `day_page`: screenshot, call, place, event, message, journal), else by kind (`screenshot`, `voice`,
`call`, `stay`, `event`, `message`, `web`: screenshot, voice, call, place, event, message, link), else by its files (any `video/`:
video, else any `image/`: photo, else any `audio/`: voice, else any file: document), else `photo` for kind `photo`, else `note`.
Schema 16 (D441) added five fields at the end of a commitment's record (`author`, `label`, `remind_at`, `done_at`, `updated_at`)
and the origin `app`. A commitment of a file of an earlier schema is restored with none of them; such a file that holds an `app`
row is damaged. Every `app` row is written, open or not: no analysis finds it again.
Schema 15 (D439) only added tables 20 and 21, `facts` and `fact_rejections`, after the others with their `since` set, so format 2
holds them as it held schema 14's: a file of an earlier schema that holds either is damaged, and one without them restores none.
Schema 14 (D426) only added table 19, `origins`, after the others with its `since` set, so format 2 holds it: a file of an earlier
schema that holds an origin is damaged. At the end of restoring a file of an earlier schema, every note it may have one for gets
the origin its own content allows, as the app does after an unlock: a calendar event's id from its source key, the first web
address in what was shared or sent, the address a screenshot's read text shows, else the app a notification came from (or none)
and the time, all with `how = backfill`. A shared file's address was never kept before, so such a note gets the app and time only.
Source keys and consent identities
came with schema 2, transcripts with 3, read text with 4, the person's own summary (`items.summary`) with 5; tables 9 to 11, the last three columns of `items` and the last two of `capture_consents`
were added to format 1 before it shipped, so format 1 has them all. The codes are in ascending order of the body.
A test walks every table and column of a migrated database and fails unless each is exported or on a list of what is left out on
purpose (the schema version and the vault's other meta rows, among them the snooze and still-open marks of open loops (D186: after a restore a snoozed loop shows again and a loop kept open past its age is gone), vectors, the full-text tables, jobs, the audit log, approvals and requests of other apps, counters, the
forget lock, `items.rid`, the title and summary the rules make (`auto_title`, `auto_summary`, `gist_v`: made again by analysis), Atom's digests (`digests`), where and under which key a file is stored, and the parts of a card that are made again), so a migration
cannot drop data from exports without anyone deciding it. A new schema that stores more needs a new format.

`?` marks a column that may be null. Integers are milliseconds since 1970 where they are times. Ids are the 26-character ids Engram
makes; a reader refuses an id that is not 1 to 64 letters and digits.

**Card anchors.** Cards are made again after a restore, and the facts behind them get new ids, so a card is identified by what it is
about: `reply_owed` by its item (anchor empty); `follow_up` by its promise, anchor = `direction + "\n" + what`; `travel` by its
booking, anchor = `value + "\n" + span_start`.

## What a restore does with it (formats 1 and 2)

Restore goes into a **new, empty memory only** (D92); it never merges and never replaces. It runs in one database transaction:

1. Read and check the header; derive the key from the typed phrase and compare the check value (before any vault is made).
2. Insert events, items (with their source keys), entities, aliases; insert only the extractions, links and commitments the person
   made or judged, or a source stated (a commitment with who wrote it: from a format 1 file, `person` for a `kept` one, `rules` for
   the others) (derived rows found in a file are skipped, whoever wrote them, except an automatic promise fact, which the analysis in
   step 3 keeps under its id only if it finds it again); insert the forgotten keys, the
   transcripts and the text read from pictures as they are.
3. Before the first card state (or file, or END): run the same analysis as at capture on every item (facts, links, promises,
   full-text rows, vectors), drop people nothing refers to, and recompute the cards. Imported derived data is never trusted. The
   analysis and the full-text rows read the item's text (for a voice note, its transcript) and the text read from its pictures.
4. Apply each card state to the recomputed card with the same anchor (a card that is not made again, for example because its
   promise is done, is not brought back).
   Then the calls, places and stays (schema 6) as they are, each checked (the item exists with the right kind and source, a known
   call type, a known presentation (`""`, `hidden`, `unknown`, `payphone`) with an empty number unless it is `""`, `name_by_user`
   0 or 1, lengths, coordinates, radius, accuracy, a stay of at most 7 days whose place is in the file); nothing is derived from
   these rows, so the analysis before does not need them. The call log's read cursor is set to the newest call restored, so the
   first read on the new phone does not bring back calls that were forgotten before the export (their tombstones came back too).
   Then what matters to the person and the feedback (schema 7) as they are, each checked; the ranking reads them as they come, so
   nothing is derived from them. Their entity ids still name the same people, whose ids come back as they were; a row whose
   person is gone is read by its name. The same kind and target twice, or `matters` or `feedback` rows in a file of schema 5 or 6,
   make the file damaged.
   Then the origins (schema 14, D426) as they are, each checked (a known kind other than `gallery`, a known `how`, the fields that
   kind needs and no others, an item in the file from a source that can have one and not a call or a stay, one per note).
   Then the facts and the rejections (schema 15, D439) as they are, each checked as table 20 and 21 say; one id or one hash twice
   makes the file damaged.
5. Store each file under a new random key and a new name (its id stays, so transcripts and readings still point at it), encrypting
   it while it is read. Only what was never done waits for a model again: a voice note with no text and no transcript is queued for
   transcription; a picture with no reading (of that picture, or of the whole item) is queued for OCR, even when the person typed
   text next to it. One job per item and kind. A preview (`thumb`) is never read; a screenshot whose full image was removed keeps
   its reading and is not queued.
6. Consents: nothing is switched **on**. Every consent row comes back **off**: each source, each app's notifications, each calendar
   (with the identity it was given for, so it is still listed and can be switched on again). Every capture source except a note
   typed in Engram itself is also set **off** at the end, whatever the export says (the share sheet, the tile, notifications, the
   calendar and voice notes too, so the restore screen's "every way of capturing starts off" is true). Approvals of other apps
   (Cosmos Link) are not in the file. (D93)
7. On END: check the record count, then read to the end of the stream (this authenticates the last chunk). A file of a schema
   before 14 then gets the origins its notes allow (above, D426). Write an audit row.

While a restore runs the new vault holds its sealed inbox, so nothing is filed into the memory half-way. A capture that arrives
meanwhile (a share from another app) is refused, not filed later: when the inbox is opened after the restore, the restore has just
switched the share sheet off, so the store turns the capture away and its envelope is deleted. The person shares it again once they
have switched sharing back on.

If any step fails (wrong phrase, damage, truncation, oversize, out of order, cancel, the memory locking) the transaction is rolled
back, the files written so far are deleted, and on the phone the new vault is deleted too. The reasons are kept apart: the file
could not be read (`UNREADABLE`), the phone could not store the result, most often for lack of room (`NO_ROOM`), the file is damaged
(`DAMAGED`), and so on; the restore screen says which.

## What an export does after writing (format 2)

1. Write the file to the document the person chose and close it. Progress counts steps: `total` = the rows to write (per table, with
   the same filters as the writer) + one per file + the number of 64 KiB pieces the files take (`ceil(sum of sizes / 65,536)`);
   `done` counts the same steps, so it reaches `total` at END.
2. Open the document again and read it back (`Exporter.verify`): the header must carry the export id just written, the key check
   must match, every chunk must authenticate in order, every record must be well formed up to END with the right count, and nothing
   may follow. Progress is the bytes read back against the bytes written.
3. Only then write the audit row and show the export as done ("read back and checked"). If any step fails or is cancelled, the
   document is deleted again.

A file kept in the memory that cannot be read back while exporting is reported apart (`STORED_DAMAGED`), not as a failure to write
the target.

Not in the file: the models (OCR and speech files, kept outside the database in `noBackupFilesDir/models`): they are imported again
on the new phone, and the Privacy and restore screens say so; what they already read or transcribed is in the file. Also not in
the file: Atom's digests of captures (made again from the text), the audit log and the counters (they describe this phone), Cosmos Link approvals, pending confirmations, jobs, the
search indexes, vectors, automatic facts and cards (all made again), keys, and captures still waiting in the sealed inbox (they are
filed at unlock, normally within seconds; one that arrives during an export is in the next one). The full image of a screenshot the person removed
is not in the file because it no longer exists anywhere; its text, facts and small preview are, and its `image_expiry` row says when
it went.

## Bounded memory

Both sides stream. The writer reads rows 64 at a time (keyset paging on rowid) and files 64 KiB at a time; the encrypting stream
holds one chunk back to know which chunk is the last. The reader holds at most two ciphertext chunks and one record. A test
(`ExportMemoryTest`) streams a 24 MiB file out and back and checks that the bytes taken in and handed on never differ by more
than 1 MiB.

## Versioning

A change to the layout, the header keys, the key derivation, the record types or a table's columns is a new format number (byte 5
and the `format` line both change). Format 2 is written at schema 15 and read at schemas 10 to 15; format 1 is read at schemas 5 to 9: a
reader refuses any other `format` or `schema` (`UNSUPPORTED_VERSION`, with older and newer told apart so the screen can say which).
A schema change that only adds tables (or file kinds) may stay in the current format, with the new tables after the others and
their `since` set (as schemas 6, 7 and 8 did in format 1, D145, D170 and D193, and schemas 14 and 15 in format 2, D426 and D439); any other change, or one that stores what the format
cannot carry, is a new format number (as schema 10's `origin` column made format 2, D352). Within format 2, a column added at the
end of a record with its `since` set (schema 11's `pinned`, schema 13's `type` and `type_by`) stays in the format: a record is read
with the columns of the file's own schema, and the restore fills in what an older file lacks as the migration does. A later build must keep reading every
older format's records into its own tables; the schema guard test fails until that is decided.

## Snapshot format 1 (vault snapshots)

A vault snapshot is a copy of the files of a **locked** vault, which are ciphertext already, in one container. It is written by
`core/.../backup/VaultSnapshot.kt` with no key at all, and restored with the backup words alone (threat model, "Automatic backup:
keys and timing"; decisions D130 to D139).

```
"ENGS"                      4 bytes, ASCII
format                      1 byte  = 2 (1 in files of schemas 5 to 9)
header length               2 bytes, big endian, at most 4096
header                      UTF-8 text, the lines below in this order, each "key=value\n"
entries                     each: 1 (1 byte) | path length (2 bytes) | path (UTF-8, at most 160 bytes) | size (8 bytes) | bytes
end                         127 (1 byte) | entry count (4 bytes) | count x 32-byte SHA-256 of each entry's bytes, in order
whole                       32-byte SHA-256 of every byte of the file before it
```

All integers are big endian. Header lines:

| key | value |
|---|---|
| `engram-snapshot` | `1` |
| `format` | `1` |
| `schema` | the database's schema version when it was last opened (a locked database cannot be read) |
| `created` | milliseconds since 1970 UTC |
| `set` | 8 lowercase hex digits: the backup set of the memory |
| `key` | `recovery-phrase`: opened with the backup words |
| `wrap` | `vault/mk.rec`: the entry that holds the master key wrapped under the recovery key |

**The allowlist.** Paths are relative to the app's files directory, and only these are allowed, each at most once, in this order:
`vault/mk.rec` (always first), `vault/inbox.pub`, `vault/inbox.key`, `engram.db` (all four required), then `blobs/<id>` sorted by name
(`<id>` is 1 to 64 letters and digits). Nothing else is ever written or accepted: not `vault/mk.ks` (the Keystore wrap),
`vault/words.sealed`, `vault/vault.ok`, the files of an unfinished change of key (`vault/rotate.*`; no snapshot is taken while one is
under way), the database's journal or WAL, `.tmp` files, the inbox's envelopes (`inbox/*`: anyone can seal one to the plain
`inbox.pub`, so a snapshot never carries captures; D131), preferences or models. A path with `..`, a leading `/` or any other directory is
refused.

**The parts.** `vault/mk.rec` is the master key sealed with AES-256-GCM under the recovery key (RK = HKDF of the words' entropy,
label `engram/recovery/v1`; associated data `engram/mk-recovery/v1`). `engram.db` is the SQLCipher 4 database under the raw key
derived from the master key (`engram/db/v1`). `blobs/*` are the attachment files (STREAM AEAD, each under its own key, wrapped in its
database row). `vault/inbox.pub` is the inbox's public key, plain; `vault/inbox.key` is its private half sealed under the inbox key
(`engram/inbox/v1`, associated data `engram/inbox-key/v1`). These are the same bytes as on the phone.

**Integrity.** The container has no MAC: a locked job holds no key. Every part authenticates itself when it is opened. The trailer's
hashes catch corruption, not tampering: someone who can change the file can leave out or substitute whole parts with those of another
snapshot of the same memory under the same words (and recompute the trailer), so at worst restore an older state; never change a part
unnoticed, add a capture, or read a part without the words. A reader must refuse (and keep nothing of) a file with: an
unknown format, a header out of order, a schema newer than it knows, a path not allowed or out of order or twice, a missing required
part, an entry or header larger than the limits, a hash or the whole-file hash that does not match, or anything after the end. The
words must open `vault/mk.rec` before any other entry is read.

**Restore.** The master key from `mk.rec` is wrapped by the new phone's Keystore; every other part is put in place unchanged; the
database must open, migrate and pass `quick_check`, with every attachment file its rows name; `inbox.pub` must be the public half of
the key in `inbox.key` (a random probe sealed to it must open with the private key); a `blobs/` file no row names is deleted; then every capture source is set off and no other app stays approved (as after an export, D93), and the typed
words are kept sealed in the vault.

