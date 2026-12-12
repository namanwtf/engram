# Architecture

> **Status:** design, being built in small pull requests; see the status table in the README.

```
 capture sources ──► sealed inbox (public-key, write-only) ──► [unlock] ──► ingest ──► event log + items
 share, tile, screenshots,                                                       │
 notifications, voice, typed                                                     ├─► extraction jobs (rules now; OCR / speech when a model is present)
                                                                                 ├─► graph (entities, links, commitments)  provenance + confidence
                                                                                 ├─► indexes (FTS5, vectors)
                                                                                 └─► cards (reply_owed, follow_up, travel)
 UI (Home, Timeline, Search, People, Item, Privacy)  ◄──────── MemoryStore ────────┘
 Cosmos Link provider  ◄────────── same MemoryStore, behind trust + consent + audit
```

## Modules

- `:core` is plain Kotlin. It has no Android types, so it runs in JVM unit tests.
  - `crypto/` AEAD file format (STREAM, 64 KiB chunks), HKDF, sealed box (ECIES P-256), recovery phrase, export format.
  - `db/` `SqlDb` interface, schema and migrations.
  - `store/` `MemoryStore`: capture, event log, items, graph, corrections, forget, audit, metrics.
  - `extract/` rules (dates in English/Hindi/Hinglish, promises, questions, bookings, people, amounts).
  - `search/` tokenizer, hashing embedder, vector index, hybrid ranking (full text + vectors + recency + graph).
  - `cards/` card generation with reasons.
  - `link/` Cosmos Link JSON-RPC handler, trust policy, tools.
- `:app` is Android: Keystore wrap, SQLCipher `SqlDb`, encrypted file store, capture sources, job scheduling, Compose UI, the
  bound provider service.

## Data model (v1)

`events` (append-only), `items`, `attachments`, `extractions`, `entities`, `entity_aliases`, `links`, `commitments`,
`embeddings`, `items_fts`, `cards`, `audit`, `capture_consents`, `link_consents`, `metrics`, `jobs`, `meta`. Every derived row
points back to the event or item it came from (`provenance`) with a `confidence` and a `user_state`
(`auto | confirmed | corrected | rejected`), so a correction survives re-extraction and a rejected fact stays rejected.

## Ingest and extraction pipeline

1. A source writes a sealed envelope (works locked). 2. On unlock, the envelope is opened and an `events` row plus an item
are written in one transaction. 3. A job queue (`jobs` table) holds work: `extract` (rules, immediate), `ocr`, `transcribe`,
`embed`. Heavy jobs run on demand or while charging, and only while unlocked. 4. Extraction output are rows with provenance;
the graph and cards are recomputed from them.

## Search

Candidates: FTS5 (BM25, unicode61 with diacritics removed, plus a trigram-ish prefix match for Hinglish spelling variants) and
cosine similarity over in-memory vectors. Fusion: reciprocal rank fusion, then a recency boost and a boost for items linked to
entities named in the query. Each result carries a snippet and the reason it matched.

## Attention budget

No notification is posted for activity. Cards live on Home and in Cosmos Link `cards.list`. Low-priority items (below a
threshold) are grouped in a "later" list. Counters of cards shown, acted on, dismissed and prepared-while-quiet are kept per
day and shown on the Privacy screen.

## Autonomy ladder

Suggest (a card with a reason), draft (text prepared inside Engram), act with one tap (an action that hands off to the system:
share sheet, calendar insert; the user taps send in the target app). The fourth step, acting alone under a user rule with undo
and a log, is not built.
