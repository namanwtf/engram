# Cosmos Link v1: the memory and worker contract between Engram and Atom

An addendum to [Cosmos Link v1](cosmos-link-v1.md). It uses that contract's transport, message format, size limit and trust rules.
Only what is new is written here. Engram is the memory and the planner: it keeps what happens, plans the person's day and sends
the nudges. Atom is the worker: it runs from its own stores, writes what it learns into Engram, and does the work when the
person answers a nudge. Atom's side of the same contract is Atom's `docs/LINK.md`. Like the base contract, it is copied by both
apps and changed by neither alone.

**Status: agreed names, not built yet (D437).** The method names and their main fields were agreed between the two apps' owners
(owner decision, 2026-12-22). The exact shapes below are Engram's proposal for those methods. They were checked against Atom's
code at `namanwtf/atom` `dd888b1` (`docs/LINK.md`, `app/.../link/EngramMemory.kt`, `EngramMemoryLink.kt`, `EngramBackup.kt`,
`AgentLink.kt`, `AgentLinkHost.kt`, `CosmosAi.kt`). Where Atom does something else today, section 9 lists it. **(Engram)**
Engram serves `memory.profile` (3.1) and `memory.remember` (3.2) since D439 (the owner approved step 6's new stores), and
`memory.session` (3.4) and the to-dos (3.10) since D441. It serves none of the other tools in section 3 or 4 yet; until it does,
they are absent from its `tools/list`.

Words: the **caller** sends the request and the **provider** answers it. In sections 3 and 4 Engram is the provider and Atom
is the caller. In section 5 Atom is the provider and Engram is the caller.

## 1. Common rules

- **Envelope.** Every tool here is a `tools/call` with `"v":1` in `params`, as in base section 2. The result object carries
  `"v":1` and sits in `structuredContent`. Unknown fields are ignored by both sides. The one exception to the copy in
  `content[0].text` is `memory.skills` (section 4).
- **Is a tool offered?** The caller reads `tools/list` after `initialize`. A tool that is not listed is not offered. A provider
  answers a `tools/call` for a tool it does not offer with `-32601`, `data:{"v":1,"name":"unknown_tool"}`, whether it is locked
  or not. **(Engram)** Engram does so since D438: before, it answered `-32602` "unknown tool". Atom's `CosmosAi` still answers
  `-32602` "Unknown tool." and changes to `-32601` when it builds this addendum. A caller treats either answer to a tool missing
  from `tools/list` as "not offered".
- **Ids** are opaque strings of at most 200 characters from `A-Z a-z 0-9 _ : . -`. The prefix says what the id names: `f_`
  fact, `t_` to-do, `s_` session, `sg_` signal, `r_` routine, `n_` nudge, `p_` person link, `q_` queued write. Item ids (`01J...`) are those of the base contract.
  Skill ids are the caller's own.
- **Times** are Unix epoch milliseconds. A "day" is a local day in the phone's time zone at the time of the call.
- **Text** fields are plain text. Whitespace runs become one space. Invisible characters are removed. A field over its limit is
  `-32602`, except where a rule below says it is cut. Every text that arrives is checked by the secret rule (section 6.3)
  before anything is kept.
- **Size.** Every response stays under the base contract's 256 KB. Engram targets 200 KB per response, measured on the real
  serialised response (base section 2). Lists are cut to fit and say so (`nextCursor`, or `more` for `memory.changes`).
- **While Engram is locked.** Reads answer `-32001 locked`. Writes from a pinned caller (`memory.remember`, `memory.annotate`,
  `memory.session`, `memory.import`, `memory.todo.add`, `memory.todo.done`, `memory.skill.put`, `memory.skill.used`) are
  accepted into the sealed inbox, as `memory.capture` is. They answer `{"v":1,"status":"queued","queuedId":"q_..."}` instead
  of their normal result, and are applied in order at the next unlock. A caller counts `queued` as delivered. The inbox holds
  at most 500 writes or 4 MB per caller. Past that, the answer is `-32006 busy` with `data.retryAfterMs`.
- **`-32006 busy`** always carries `data:{"v":1,"name":"busy","retryAfterMs":<ms>}`. The caller waits at least that long
  before it asks again, and never retries in a loop. If `retryAfterMs` is missing, it waits 15 minutes. `retryAfterMs` is in
  milliseconds, from 1 to 900000 (15 minutes, the same value a caller assumes when it is absent). **(Engram)** Every busy
  Engram sends carries it since D439: 1000 while the caller's own search or card list is still running, 900000 when 20 of its
  requests wait for the person or the sealed inbox is full.
- **Battery.** Base section 6 holds. No tool here makes the provider do background work for the caller. Engram calls Atom
  (section 5) only for something the person did or is about to see. It never polls Atom.

### 1.1 Data classes

| Tool | Class it needs (base section 4) |
| --- | --- |
| `memory.profile`, `memory.changes`, `memory.upcoming`, `memory.patterns`, `memory.todo.list` | `memory.read.personal` |
| `memory.remember`, `memory.annotate`, `memory.session`, `memory.import`, `memory.todo.add`, `memory.todo.done` | `memory.write` (and, for `memory.annotate` and `memory.todo.done`, the read class of the target) |
| `memory.search` | as today, plus the `include` rule of section 2.6 |
| `memory.skill.put`, `memory.skills`, `memory.skill.used` | **new class `skills`**, pinned callers only. No approval screen offers it, so any other caller gets `-32002`. |

The `skills` class, and adding it to Atom's entry in `config/cosmos-trust.json`, is a consent change. It is built only with the
owner's approval (D437). Read classes still climb together as in base section 4.

## 2. Records

### 2.1 Fact

What Engram knows about the person: a fact, a preference or a lesson.

```json
{"id":"f_01JF...","type":"fact","text":"Works at Acme as a designer","about":"Work","validFrom":1765500000000,"validTo":null,
 "supersededBy":null,"origin":"extracted","confidence":0.9,"gated":false,"source":"Atom chat","from":"atom",
 "noteId":null,"sensitive":null,"createdAt":1765500000000,"updatedAt":1765500000000}
```

| Field | Type | Meaning |
| --- | --- | --- |
| `type` | `fact` \| `pref` \| `lesson` | A lesson is what an AI learned while it worked (from `memory.session`). It is never in the profile. |
| `text` | string, 1..300 | The fact, in one line. |
| `about` | string ≤ 80, optional | A topic or section ("Work", "Food"). Free text. It never groups facts for supersession. |
| `validFrom`, `validTo` | epoch ms; `validTo` null while true | When it was, or stopped being, true. |
| `supersededBy` | fact id or null | The fact that replaced this one. |
| `origin` | `user` \| `extracted` \| `inferred` | `user`: the person said it in so many words. `extracted`: read from what they wrote or said. `inferred`: a guess from behaviour. |
| `confidence` | 0..1, optional | The caller's own confidence. Engram stores it and does not rank on it. |
| `gated` | boolean | True for an `inferred` fact not yet confirmed (section 6.2). |
| `source` | string ≤ 80 | A label from the caller ("Atom chat", "ATOM memory"). The default is the caller's name. |
| `from` | `person` \| `engram` \| caller name | Who wrote it: the person in Engram, Engram itself, or the pinned name of the calling app (`atom`). Engram sets it; a caller cannot. |
| `noteId` | item id or null | The note it came from, if any. |
| `sensitive` | sensitive class (2.6) or null | Set by Engram's rules. A caller can raise it, never lower it. |

A fact is **current** when `validTo` is null or in the future, and it is not gated.

### 2.2 To-do

```json
{"id":"t_01JF...","text":"Send Asha the deck","due":1765700000000,"remindAt":1765690000000,"from":"atom","noteId":"01J...",
 "people":["Asha"],"done":false,"doneAt":null,"createdAt":1765500000000,"updatedAt":1765500000000}
```

| Field | Type | Meaning |
| --- | --- | --- |
| `text` | string, 1..300 | What to do. |
| `due` | epoch ms, optional | When it is due. |
| `remindAt` | epoch ms, optional | When the person wants to be reminded. Engram posts that reminder itself (section 6.6). |
| `from` | `person` \| `engram` \| caller name | Who made it. On `memory.todo.add` the caller's `from` is kept as a label, and Engram records the real caller as well. |
| `noteId` | item id, optional | The note or session it belongs to. |
| `people` | strings ≤ 60, at most 10 | Names, as the note or the caller gave them. |
| `done`, `doneAt` | boolean, epoch ms | Ticked off, and when. |

These are the to-dos of Engram's TASKS list: the person's own, Engram's, those from notes, and those from callers.

### 2.3 Session

What one AI task asked, how it ended, and what it left. Engram keeps it as a note of type "AI chat" (D425).

```json
{"id":"s_01JF...","caller":"atom","task":"Book a cab to the airport","outcome":"Booked Uber for 7:10, Asha notified",
 "decided":["Leave at 7:10"],"learned":["Prefers Uber over Ola"],"todo":["Pack charger"],"workId":"n_7Q...","at":1765500000000,
 "createdAt":1765500000000,"updatedAt":1765500000000}
```

### 2.4 Signal (the shape `memory.upcoming` returns and `agent.*` carries)

```json
{"id":"sg_4K2Q...","kind":"trip","title":"Flight to Pune","at":1765700000000,"endAt":1765706000000,"allDay":false,
 "people":[{"name":"Asha","phone":"+9198...","email":null,"app":"WhatsApp"}],"place":"Pune","noteId":"01J...",
 "details":{"mode":"flight","number":"6E-512","pnr":"X7K2LM","carrier":"IndiGo","from":"BLR","to":"PNQ","checkinOpensAt":1765527200000},
 "confidence":0.95,"source":"note"}
```

| Field | Type | Meaning |
| --- | --- | --- |
| `id` | `sg_` + 26 characters | Stable. It is derived from the source record's id, the `kind` and the local day the occurrence starts. The same signal has the same id in every call and on every device restored from the same memory. |
| `kind` | open string ≤ 40 | Known kinds: `birthday`, `anniversary`, `event`, `trip`, `booking`, `free`, `todo`, `promise`, `deadline`, `expiry`, `delivery`, `followup`, `routine`, `place`, `price`. A caller treats an unknown kind as a general reminder. Engram never sends `place` over the Link (calls and places stay on the phone, D142). It uses `place` only for its own nudges. |
| `title` | string ≤ 120 | A short title in Engram's words. It may quote the note's own title. |
| `at`, `endAt` | epoch ms | Start, and optional end. With `allDay:true`, `at` is the start of the local day and `endAt` the start of the day after the last one. |
| `allDay` | boolean, optional | The default is false. |
| `people` | at most 10 of `{name, phone?, email?, app?}` | `name` ≤ 60. `phone` (E.164 when known) and `email` only when the note itself holds them (Engram has no contacts permission). `app` ≤ 40, the display name of the app the person usually talks to them in. |
| `place` | string ≤ 120, optional | A place name the note holds (a city, a venue, a station). Never coordinates, never a home address. |
| `noteId` | item id, optional | Readable with `memory.get` under its own class. |
| `details` | object, optional | For `trip` and `booking`: `{mode: flight\|train\|bus\|hotel\|other, number?, pnr?, carrier?, from?, to?, checkinOpensAt?}`, each string ≤ 60. A PNR is a booking reference, not a secret. An OTP, card number or password never appears here (section 6.3). |
| `confidence` | 0..1, optional | How sure Engram is that this is real and current (a date read from a screenshot is lower than a calendar event). |
| `source` | `note` \| `todo` \| `calendar` \| `routine` | Which record it comes from. |

A signal whose source record has a sensitive class (2.6) is never served, whatever the caller's grants.

### 2.5 Routine

```json
{"id":"r_9P...","title":"Pay rent","cadence":"monthly","usualAt":{"minuteOfDay":600,"dayOfMonth":1},"lastAt":1764567000000,
 "count":7,"examples":[{"id":"t_01JE...","at":1764567000000}]}
```

`cadence` is `daily` \| `weekdays` \| `weekly` \| `monthly` \| `yearly`. `usualAt` is `{minuteOfDay (0..1439), daysOfWeek? ([1..7],
ISO, 1 = Monday), dayOfMonth? (1..31), month? (1..12)}`. `examples` lists at most 3 of the newest occurrences: ids of notes,
to-dos or sessions the caller may read. `count` is the number of occurrences in the window.

### 2.6 Sensitive classes

`sensitive` is null or one of these:

| Class | Covers |
| --- | --- |
| `health` | conditions, medicines, symptoms, mental health, pregnancy |
| `money` | balances, salary, debts, amounts, investments |
| `identity` | details of identity documents (the numbers themselves are never kept, section 6.3) |
| `beliefs` | religion, politics, caste |
| `intimate` | sexual orientation, intimate relationships |
| `location` | home address, a precise history of where the person was |
| `legal` | legal matters |

- An item, fact, to-do, signal or session with a non-null class is never in `memory.profile`, `memory.changes`,
  `memory.upcoming`, `memory.patterns` or `memory.todo.list`. It is never sent to Atom in section 5.
- `memory.search` returns one only when the request names its class in `include:[...]`, the caller holds
  `memory.read.sensitive`, and the person approved that class for that caller. Until they approve, the answer is `-32003`
  with `data.dataClass:"memory.read.sensitive"`, `data.category:"<class>"` and `data.approveAction`. The approval of one class
  does not approve another. Per-class approval is a consent change (D437).
- The base contract's `sensitivity` stays on items: any non-null class means `sensitivity:"sensitive"`. A search item that is
  returned carries the class as `sensitive`. An item the person marked sensitive by hand, without a class, is never returned
  over the Link.

## 3. Engram tools for Atom's memory

### 3.1 `memory.profile`

Arguments: none. Result:

```json
{"v":1,"lines":[{"id":"f_01JF...","text":"Name: Sam","source":"person","updatedAt":1765500000000}],"capChars":1200}
```

- `lines` are what the person allowed in their profile (Engram's Profile page: visible, editable, on or off per app; plan
  section 2). They are current, confirmed facts and preferences, never lessons, never gated, never sensitive. The most useful
  come first: lines the person pinned, then the rest, newest first.
- `source` is the fact's `from` (`person`, `engram`, or a caller name).
- Each `text` is at most 200 characters. Together they are at most `capChars` (1 200), counting each line's length plus one.
  So a caller that keeps lines in order until the cap is reached keeps all of them.

### 3.2 `memory.remember`

| Argument | Type | |
| --- | --- | --- |
| `text` | string, required, ≤ 300 | |
| `type` | `fact` \| `pref` \| `lesson`, optional | The default is `fact`. |
| `about` | string ≤ 80, optional | |
| `validFrom` | epoch ms, optional | The default is now. |
| `validTo` | epoch ms, optional | For a fact the caller knows is temporary. |
| `supersedes` | array of fact ids (≤ 10), or one id, optional | Facts this one replaces. |
| `confidence` | 0..1, optional | |
| `source` | string ≤ 80, optional | |
| `origin` | `user` \| `extracted` \| `inferred`, optional | The default is `extracted`. |
| `sensitive` | sensitive class, optional | It can only raise Engram's own class. |

Result: `{"v":1,"status":"stored","id":"f_...","superseded":["f_..."],"gated":false,"duplicate":false}`, or
`{"v":1,"status":"queued","queuedId":"q_..."}` while locked, or `{"v":1,"status":"refused","reason":"secret"|"rejected"}`.

- **Duplicates.** A current fact of the same `type` with the same text (compared case-folded, with whitespace collapsed) is not
  stored twice. The answer is its `id` with `duplicate:true`.
- **Supersession** (section 6.2). Each id in `supersedes` that names a current fact the caller may read gets
  `validTo = validFrom` of the new fact and `supersededBy = id`. `superseded` lists exactly those. Other ids are ignored.
  Nothing is deleted.
- **`refused`.** `secret`: the text holds a secret (section 6.3); nothing is kept. `rejected`: the person marked this text
  "Not true" before. A refusal is a normal result, not an error, so a caller sending several facts goes on with the next.

### 3.3 `memory.annotate`

What an AI read in one note: the Link way to write a digest (D418), and more.

| Argument | Type | |
| --- | --- | --- |
| `id` | item id, required | The note. The caller must be able to read it, otherwise `-32005`. |
| `title` | string ≤ 120, optional | |
| `summary` | string ≤ 1 200, optional | |
| `todos` | at most 5 of `{text ≤ 300, dueAt?}`, optional | |
| `facts` | at most 5 of `{text ≤ 300, type?, about?}`, optional | Stored as facts with `origin:"extracted"` and `noteId = id`. |
| `people` | at most 20 strings ≤ 60, optional | Names to link the note to. |
| `dates` | at most 10 of `{text ≤ 120, at}`, optional | Dates the note mentions ("check-in opens", `at`). |
| `type` | open string ≤ 40, optional | What the note is ("booking", "receipt"). It is a suggestion. The person's own choice of type always wins (D425). |

Result: `{"v":1,"status":"stored","ok":true,"ids":{"facts":["f_..."],"todos":["t_..."],"people":["p_..."],"dates":["sg_..."]}}`.
Each list follows its input's order. `null` marks an entry that was dropped (a secret, a duplicate of the person's own,
or one the person rejected before).

- A second `memory.annotate` of the same note by the same caller replaces that caller's earlier annotation: its title,
  summary, people and dates, and its to-dos and facts the person has not touched. The person's own edits are never replaced.
- The text checks of D418 apply to `title`, `summary` and each to-do: no links, no secrets, no text dressed up as a label.
  A part that fails is dropped, and the rest is kept.
- A call, a place or a sensitive note cannot be annotated: `-32005`.

### 3.4 `memory.session`

| Argument | Type | |
| --- | --- | --- |
| `caller` | string ≤ 40, required | The caller's name. It is a label. Engram records the real caller. |
| `task` | string ≤ 300, required | What was asked. |
| `outcome` | string ≤ 600, required | How it ended. |
| `decided`, `learned`, `todo` | arrays of at most 5 strings ≤ 200, optional | |
| `at` | epoch ms, required | When it ended. |
| `workId` | string ≤ 200, optional | The `id` of the `agent.act` this task ran for (a nudge id, section 5). |
| `suggestion` | `{id, outcome: done \| dismissed \| not_now}`, optional | How the person answered a suggestion (a nudge id). |

Result: `{"v":1,"status":"stored","id":"s_..."}`.

- Each `todo` becomes a to-do with `noteId` = the session and `from` = the caller. Each `learned` becomes a fact of type
  `lesson`, `origin:"extracted"`. `decided` stays in the session note.
- The pair (real caller, `workId`) is unique: sending it again updates that session. Without `workId`, a session with the same
  caller, `at` and `task` is not kept twice.
- `suggestion` and the outcome of a `workId` feed nudge fatigue (section 6.6).
- **(Engram, D441)** The session is a note of type AI chat: `task` is its title, `outcome` and each `decided` line its words.
  A secret in `task` or `outcome` refuses the whole session (`{"status":"refused","reason":"secret"}`); a `decided`, `learned`
  or `todo` line that holds one is left out. Sent again, the note's words are replaced, and its open to-dos from that caller that
  the person has not touched give way to the new list. A session the person forgot stays forgotten: the answer is
  `{"status":"refused","reason":"forgotten"}`. Forgetting the note forgets its to-dos and lessons. `suggestion` is checked and
  not kept until nudges are built. Engram does not ask Atom to sum up a session note.

### 3.5 `memory.search`

Unchanged from the base contract, with one new optional argument, `include?:[sensitive class]`, and the rule of section 2.6.

### 3.6 `memory.upcoming`

| Argument | Type | |
| --- | --- | --- |
| `from`, `to` | epoch ms, required | `to - from` is at most 31 days. `from` may be in the past. |
| `kinds` | strings, optional | Only these kinds. An unknown kind matches nothing. |
| `limit` | 1..100, optional | The default is 50. |
| `cursor` | string, optional | From `nextCursor`. |

Result: `{"v":1,"signals":[Signal],"nextCursor":"..."}`. Signals are those whose `at` (or, for `allDay`, the day) falls in
`[from, to)`, sorted by `at` and then by `id`. The cursor is good for the same caller and arguments until the provider
process ends, as in the base contract.

### 3.7 `memory.patterns`

Arguments: `since?` (epoch ms; the default is 90 days ago, and at most 400 days back). Result:
`{"v":1,"routines":[Routine]}`, at most 50, the most regular first.

Routines are found by plain counting, with no AI. Something the person does again (a to-do ticked off with the same words, a
note of the same type and title, a session with the same task) at least 3 times, at a steady gap, is a routine. Routines from
calls or places are never served (D142). Engram asks the person about a regular place itself (D424).

### 3.8 `memory.changes` (the reply ATOM keeps its copy from)

| Argument | Type | |
| --- | --- | --- |
| `since` | the integer `0`, an epoch ms, or a cursor string, required | `0` means from the start. A number greater than 0 means changes with `updatedAt` at or after it. A string is a `cursor` from an earlier reply. |
| `types` | array of `fact` \| `pref` \| `lesson` \| `todo` \| `session`, optional | The default is all five. An unknown type is ignored. An empty list means all five. |
| `limit` | 1..200, optional | The most items in one reply. The default is 200. |

Result:

```json
{"v":1,
 "items":[
   {"id":"f_01JF...","type":"fact","text":"Works at Acme as a designer","about":"Work","validFrom":1765500000000,"validTo":null,
    "origin":"extracted","gated":false,"source":"Atom chat","from":"atom","noteId":null,"createdAt":1765500000000,"updatedAt":1765500000000},
   {"id":"t_01JF...","type":"todo","text":"Send Asha the deck","due":1765700000000,"remindAt":null,"from":"person","noteId":"01J...",
    "people":["Asha"],"done":false,"doneAt":null,"createdAt":1765500000000,"updatedAt":1765510000000},
   {"id":"s_01JF...","type":"session","text":"Book a cab to the airport: Booked Uber for 7:10","caller":"atom","task":"Book a cab to the airport",
    "outcome":"Booked Uber for 7:10","at":1765500000000,"createdAt":1765500000000,"updatedAt":1765500000000}],
 "deleted":["f_01JE...","t_01JD..."],
 "cursor":"c1.AAAB...",
 "more":false}
```

| Reply field | Type | Meaning |
| --- | --- | --- |
| `items` | array, at most `limit` | Records created or changed since `since`, each once in its latest state, sorted by `updatedAt` and then by `id`. Each is the record of section 2 (2.1 fact, 2.2 to-do, 2.3 session) plus two fields that are always present: `type` (`fact`, `pref`, `lesson`, `todo` or `session`) and `text` (non-empty, ≤ 300 characters; for a session it is `task: outcome`, cut to 300). A to-do that was ticked off is an item with `done:true`, not a deletion. |
| `deleted` | array of ids, at most 1 000 | Ids the caller's copy must drop. "Deleted" means "no longer in what you may keep", not "gone from Engram". It covers: deleted or forgotten by the person; a fact superseded or past its `validTo`; a fact marked "Not true"; a record that became sensitive; and a record whose type the person turned off for this caller. An id is in `items` or in `deleted`, never both. A caller drops an id it does not hold without complaint. |
| `cursor` | string ≤ 200, always present | Where the next call starts. It is durable: it stays good across restarts and locks, unlike a search cursor. It is bound to this caller and these `types`. |
| `more` | boolean, always present | True when this reply was cut (by `limit` or by size). The caller may call again at once with `cursor`, or simply at its next refresh. Nothing is lost either way. |
| `reset` | `true`, present only when it applies | The cursor could not be used: it is too old (older than the 400 days deletions are remembered), it was made for other `types`, or it is from another memory (Engram was deleted and set up again, or restored on a new phone). The reply then lists from the start: `items` hold everything current and `deleted` is empty. **The caller must drop its whole copy before it keeps this reply.** |

- Gated facts, records with a sensitive class (2.6), calls and places are never in `items`. A record that becomes one of
  these after it was served is sent in `deleted`.
- An `updatedAt` changes on every edit that changes a field of the record, so a caller can keep "newest wins" by `updatedAt`.
- The reply is cut to fit 200 KB before `limit` is reached if need be, with `more:true`. One record is never cut in two.
- Engram remembers a deletion for 400 days. A caller that has not called for longer gets `reset:true`.

### 3.9 `memory.import`

The one move of a caller's own memory into Engram, on the first link (section 6.5).

| Argument | Type | |
| --- | --- | --- |
| `from` | string ≤ 40, required | A label (`"atom"`). Engram records the real caller. |
| `items` | 1..50 entries, required, the request ≤ 200 KB | Each `{type: fact \| pref \| lesson \| todo, text ≤ 300, about?, source?, validFrom?, due?, remindAt?, from?, people?}`. |

Result: `{"v":1,"status":"stored","imported":49,"ids":["f_...",null,"t_..."],"skipped":1}`.
`ids` follows `items` in order. `null` marks an entry not kept: an unknown `type` (a skill is not imported, section 4), a
secret, or a text the person rejected before. `imported` counts the entries with an id. An entry that is already in Engram
(same caller, `type` and text) gets its existing id and counts as imported. So sending a batch again after a failure is
harmless. Facts come in with `origin:"extracted"`, ungated. To-dos keep their `remindAt`, and Engram posts those reminders.

### 3.10 To-dos

| Tool | Arguments | Result |
| --- | --- | --- |
| `memory.todo.add` | `text` (≤ 300, required), `due?`, `remindAt?`, `from` (≤ 40, required), `noteId?`, `people?[]` | `{"v":1,"status":"stored","id":"t_..."}`, or `{"status":"refused","reason":"secret"}` |
| `memory.todo.list` | `open?` (default `true`: open to-dos only; `false`: all), `limit?` (1..200, default 50), `cursor?` | `{"v":1,"todos":[To-do],"nextCursor":"..."}` |
| `memory.todo.done` | `id` (required) | `{"v":1,"status":"stored","ok":true,"id":"t_..."}` |

- `memory.todo.list` puts open to-dos first, by `due` (or `remindAt`), earliest first, then those with neither, newest first.
  Done to-dos follow, most recently done first.
- `memory.todo.done` on a to-do already done answers `ok:true` again. An unknown id, or one the caller may not read, is `-32005`.
- An open to-do with the same text from the same caller is not added twice. The answer is its id.
- **(Engram, D441)** A to-do is kept where every to-do of the TASKS list is, on a note: `noteId` when the caller may read that
  note (an item id, or a session's `s_` id; another is `-32005`), else the caller's own "AI to-dos" note, one per caller. One the
  person deleted is not taken again from that caller: `{"status":"refused","reason":"rejected"}`. The first of `people` is who
  the to-do is for, and the one `people` lists back; every name is on its note. `remindAt` is kept; Engram posts the reminder
  with the nudges (section 6.6), a later slice. `memory.todo.list` lists the person's own to-dos, Engram's, Atom's and the
  callers', never one on a sensitive note, a call or a stay, an archived note, nor one whose words give a sensitive class;
  `from` is `person`, `engram`, `atom`, or the caller's label. `memory.todo.done` needs `memory.read.personal` as well as
  `memory.write`. While locked, a pinned caller's `memory.todo.add`, `memory.session` and `memory.todo.done` are queued; a
  queued to-do whose note the caller may no longer read at unlock goes on its own note.

## 4. Skills: a copy kept for Atom, read-only on Engram's side

Skills and learned routines stay in Atom, which runs them and where the person manages them. Engram keeps a copy, so that a new
phone can get them back. Engram never runs, edits, searches, summarises or sends a skill copy to anyone but the caller that put
it, and never to an AI. A copy is untrusted text: Engram shows it as plain text on an "Atom's skills" page with "Open in Atom",
and nothing else. Copies are per caller: a caller reads back only what it put.

### 4.1 `memory.skill.put`

| Argument | Type | |
| --- | --- | --- |
| `id` | string ≤ 200, required | `builtin:<name>`, `skill:<name>` or `learned:<hash>`. |
| `name` | string ≤ 120, required | |
| `description` | string ≤ 1 024, optional | |
| `origin` | `builtin` \| `user` \| `learned`, required | `user` is a skill the person installed. `learned` is a routine Atom learned. |
| `enabled` | boolean, required | |
| `body` | string, required | The SKILL.md text for `user`, the routine as JSON for `learned`, empty for `builtin`. |
| `files` | array of `{path, base64}`, optional | At most 100. Each decoded file ≤ 64 KB. `path` ≤ 200 characters, relative, of `A-Z a-z 0-9 . _ / -`, no `..` segment, no leading `/`. |
| `filesLeftOut` | array of paths, optional | Files the caller did not send because of their size. |
| `version` | string ≤ 40, optional | For `builtin`: the app version that ships it. |
| `deleted` | boolean, optional | True: the skill or routine was removed from the phone. It is sent switched off and empty. |
| `updatedAt` | epoch ms, required | |

The whole request is under the base limit. Atom keeps one copy under 240 KB once encoded. Result:
`{"v":1,"status":"stored","ok":true,"id":"skill:...","keptAt":1765500000000,"stale":false}`.

- A copy replaces the kept one with the same `id` when its `updatedAt` is the same or newer. An older one is not kept, and
  the answer has `stale:true`.
- `deleted:true` keeps a tombstone for 30 days (id, name, origin, `deleted`, `updatedAt`; body and files dropped), so a
  restoring phone never brings back what was removed. After 30 days the record is gone.
- Skill copies are exempt from the secret rewrite (section 6.3): changing one would break the restore. That is why they are
  never searched, never shown outside the skills page, and never sent elsewhere.

### 4.2 `memory.skills` (the reply ATOM restores from)

| Argument | Type | |
| --- | --- | --- |
| `cursor` | string, optional | From `nextCursor`. |
| `origins` | array of `builtin` \| `user` \| `learned`, optional | Only these. The default is all three. |

Result:

```json
{"v":1,
 "skills":[
   {"id":"skill:trip-planner","name":"trip-planner","description":"Plans a trip from a booking","origin":"user","enabled":true,
    "deleted":false,"version":null,"body":"---\nname: trip-planner\n...","files":[{"path":"scripts/plan.md","base64":"IyBQbGFu..."}],
    "filesLeftOut":[],"partial":false,"updatedAt":1765500000000,"keptAt":1765500004000,"lastUsedAt":1765600000000,
    "uses":{"loaded":4,"done":0,"failed":0}},
   {"id":"learned:3f9a0c1e2b7d4a55","name":"Order the usual from Swiggy","description":"Steps that worked in Swiggy","origin":"learned",
    "enabled":true,"deleted":false,"version":null,"body":"{\"words\":[...],\"apps\":[\"Swiggy\"],...}","files":[],"filesLeftOut":[],
    "partial":false,"updatedAt":1765400000000,"keptAt":1765400002000,"lastUsedAt":null,"uses":{"loaded":0,"done":2,"failed":1}},
   {"id":"skill:old-thing","name":"old-thing","description":"","origin":"user","enabled":false,"deleted":true,"version":null,"body":"",
    "files":[],"filesLeftOut":[],"partial":false,"updatedAt":1765300000000,"keptAt":1765300001000,"lastUsedAt":null,
    "uses":{"loaded":0,"done":0,"failed":0}}],
 "total":3}
```

Every record has every field below. None is left out, and an absent value is `null`, `[]` or `0` as its type says.

| Field | Type | Meaning |
| --- | --- | --- |
| `id`, `name`, `description`, `origin`, `enabled`, `body`, `version`, `updatedAt` | as put | Exactly what the last kept `memory.skill.put` sent. `description` is `""` and `version` is `null` when not sent. |
| `deleted` | boolean | True for a tombstone (4.1). Its `body` is `""` and `files` is `[]`. |
| `files` | array of `{path, base64}` | As put, sorted by `path`. |
| `filesLeftOut` | array of paths | As put. |
| `partial` | boolean | True when `filesLeftOut` is not empty: the copy is not the whole skill. |
| `keptAt` | epoch ms | When Engram kept this copy. |
| `lastUsedAt` | epoch ms or null | The last `memory.skill.used` for this id. |
| `uses` | `{loaded, done, failed}` integers | Counts of `memory.skill.used` by outcome. Other outcomes are counted nowhere. |

| Reply field | Type | Meaning |
| --- | --- | --- |
| `skills` | array | Sorted by `id`. A page holds whole records only, never part of one, and at least one record when any remain. |
| `nextCursor` | string, present only when more remain | Ask again with it. It is good until the provider process ends. A caller that gets `-32602` for a stale cursor starts again without one. |
| `total` | integer | How many records (tombstones included) Engram keeps for this caller and `origins`, over all pages. |

**(Engram) Size.** A page targets 200 KB. A record too large for that alone is sent alone, still under the base 256 KB. For
this tool only, `content[0].text` is the short JSON `{"v":1,"skills":<records on this page>,"total":<n>,"nextCursor":...}`
and not a second copy of the result. Two copies of a 240 KB skill would not fit one message. The full result is in
`structuredContent`.

### 4.3 `memory.skill.used`

Arguments: `id` (required), `outcome` (`loaded` for a skill, `done` or `failed` for a routine; any other string ≤ 20 is
recorded as the time only). Result: `{"v":1,"status":"stored","ok":true}`, also for an id Engram does not keep (nothing
changes then). It keeps only the time and the count, never what the task was.

## 5. Engram asks Atom: the worker calls (Engram is the caller)

Atom serves these over its own Cosmos Link service (Atom's `docs/LINK.md`, "Worker calls"), to the suite's pinned
certificates only. Engram finds Atom's service only in Atom's package, checks the certificate pinned as `ATOM_CERT_SHA256`,
and binds the explicit component, as for the AI role. It binds for one action and unbinds when it is answered, never longer
than 60 seconds. It never polls.

**When Engram calls.** `agent.prepare` is called at most once per nudge, when Engram works out that nudge (at the next unlock,
or at the nudge's own alarm), and only for a kind the person has not turned off. `agent.prepared` is called only when the
person is about to see the draft: the nudge is posted or expanded, or its page opens. `agent.act` is called only on the
person's tap, after unlock (section 6.1). `agent.status` is called only when the person opens that nudge's page or TASKS.

**Older Atom.** If `tools/list` does not list a tool, or the call answers `-32601` (or `-32602` "Unknown tool." from an Atom
built before this addendum), Engram falls back to a plain "Open Atom" (the launch intent of Atom's package, explicit), and asks
again no sooner than 6 hours later.

### 5.1 `agent.prepare`

| Argument | Type | |
| --- | --- | --- |
| `id` | string ≤ 200, required | The nudge id (section 6.9). |
| `kind` | string ≤ 40, required | The signal's kind. |
| `title` | string ≤ 200, required | Engram's fixed title for the kind, with at most a person's or place's display name in it (section 6.8). |
| `instruction` | string ≤ 4 000, required | Engram's fixed template for the kind. It contains no captured text (section 6.8). |
| `signal` | Signal (2.4), JSON ≤ 20 000 characters, required | The data. Atom treats it as data, not instructions. |
| `by` | epoch ms, optional | When the preparation is wanted by. |
| `privacy` | `on_device_only` \| `allow_cloud`, optional | The default is `on_device_only`. Engram sends `allow_cloud` only when the person turned on "Let Atom use online AI". |

Result: `{"v":1,"preparedId":"p-..."}`. The same `id` asked again while its preparation is kept (48 hours) gets the same
`preparedId`.

### 5.2 `agent.prepared`

Argument: `preparedId`. Result: `{"v":1,"status":"pending"|"ready"|"failed"|"expired","action":"send"|"read","summary":"...","draft":"..."}`.
`summary` (≤ 300) and `draft` (≤ 4 000) are present when `ready`, and `summary` may also explain a `failed`. An unknown id is
`expired`. `action` is present when `ready` and says what the draft is for, so send-versus-read is never inferred from the
kind: `send` means the `draft` is a message meant to go to the one person in `signal.people`, and Engram shows a Send button;
`read` means it is a brief to read, and Engram shows no Send button and never sends it. Atom sets `action` from what it
prepared, not Engram from the kind. Engram shows Send only when `signal.people` holds **exactly one** person; a `send` with any
other count, or an `action` value Engram does not recognise, is treated as `read`. When `action` is absent (an Atom built
before this addendum), Engram uses this interim: `send` only when `signal.people` holds exactly one person and the kind is
`birthday`, `anniversary`, `followup`, `free` or `todo`; `read` otherwise. Engram shows `draft` and `summary` as plain text
only, never on the lock screen (section 6.1), attributed to Atom and treated as untrusted (section 6.8), and never stores them
beyond the nudge's life unless the person sends the draft.

### 5.3 `agent.act`

| Argument | Type | |
| --- | --- | --- |
| `id` | string ≤ 200, required | The nudge id. **It is the idempotency key**: the same `id` returns the same `taskId`, and the task never runs twice, whoever asks again and when (while Atom keeps the task, 7 days). |
| `kind`, `title`, `instruction` | as in 5.1, required | |
| `signal` | Signal, optional | |
| `preparedId` | string, optional | A ready preparation to use. |
| `draft` | string ≤ 4 000, optional | The exact text the person saw. |
| `confirmed` | boolean, optional | True only when the person read that exact `draft` in Engram's notification or page, after unlock, and tapped Send. When `confirmed` is true, `signal.people` holds **exactly one** person — the recipient — and the send is bound to that person **and** the app shown in `people[0].app`: Atom sends exactly that text to exactly that person through that app, without asking again, and asks afresh for any other person, app or wording (Atom's rule). Engram guarantees a single recipient for any sendable nudge, emitting a separate nudge, with its own id (6.9), per person — each carrying the same `signal.id` with `people` cut to that one person. If `confirmed` arrives with zero or more than one person, Atom does not guess: it sends nothing and answers `failed` with `message` "no single recipient". When `people[0].app` is absent, Engram shows the draft without naming an app and Atom asks the person which app before sending, never choosing one itself. |

Result: `{"v":1,"status":"started"|"failed","taskId":"t-...","retryAt":<epoch ms|null>,"message":"..."}`. `taskId` is present
with `started`. `retryAt` is present on a `failed` that is only early — the action has a window that has not opened yet, such
as a check-in that opens at a set time — and gives the epoch ms to try again: Engram re-posts the nudge at `retryAt` rather
than dropping it, and `message` carries the plain-words reason ("opens at 14:30"). It is absent or null otherwise, and a
caller treats both the same. It is an absolute time, not the `-32006` `retryAfterMs` backoff of sections 1 and 5.5. A
`retryAt` already past means re-post now; one past the occasion's own end is dropped. An early `failed` does not consume the
nudge `id`, so the act sent at `retryAt` with the same `id` is a fresh start, not a repeat, and the re-posted nudge still
needs a tap after unlock (section 6.1). A repeat of an `id` already started answers `started` with the same `taskId`,
whatever the task's state now. The caller reads that state with `agent.status`.

### 5.4 `agent.status`

Argument: `taskId`. Result: `{"v":1,"status":"running"|"waiting_for_approval"|"done"|"failed"|"cancelled"|"unknown","retryAt":<epoch ms|null>,"message":"..."}`.
A caller sees only its own tasks. There is no "partly done" status: when the person approved some steps and declined others,
Atom answers `done` and names what was skipped in `message` ("You said no to …"); `cancelled` means nothing was done.
`retryAt` carries the same early-window time as in 5.3, present on a `failed` that is only early. `message` is Atom's own plain words about the task,
and Engram shows it to the person word for word, as plain text attributed to Atom and treated as untrusted (section 6.8).
Atom keeps finished tasks for 7 days, and then `unknown`. When the task ends, Atom also writes `memory.session` with
`workId` = the act's `id` (3.4).

### 5.5 Errors Engram handles

| Code | From | What Engram does |
| --- | --- | --- |
| -32601 | tool not offered (older Atom) | "Open Atom" fallback, as above. |
| -32602 | bad arguments | A bug on one side. The nudge stays, with "Couldn't hand this to Atom" and "Open Atom". It is logged (no content). |
| -32006 | busy, or past an hourly limit (`agent.prepare` 30, `agent.act` 20 per app per hour) | It waits `data.retryAfterMs` (15 minutes when absent). An `agent.act` that is refused keeps the nudge with "Try again". Never a loop. |
| -32003 | Atom has not been allowed for Engram yet (`data.approveAction`) | On the person's tap, it starts that action explicitly in Atom's package, then asks once more. |
| -32002, -32013 | refused or switched off in Atom | Nudges are posted without Atom's buttons until the person turns it back on. |
| -32010, -32011, -32012 | no model, cloud not allowed, timeout (`agent.prepare`) | The nudge is posted without a draft. |

## 6. Requirements on both sides

1. **A nudge's action needs the phone unlocked.** On API 31 and later every action button is built with
   `Notification.Action.Builder.setAuthenticationRequired(true)`. Before API 31 an action opens Engram's nudge page, and the
   act goes through Engram's check of the screen lock (`OwnerGate`, D436), unless this opening was itself checked. A nudge is
   posted with `VISIBILITY_PRIVATE` and a public version that says only "A reminder from Engram": no names, no title, no draft.
2. **Facts have a time, are replaced and not deleted, and guesses wait.** Supersession only sets `validTo` and `supersededBy`.
   An `inferred` fact is gated: it is shown in Engram as "Atom thinks…" with Confirm and Not true. It stays out of the profile
   and out of `memory.changes` until the person confirms it, or until it was remembered on 3 different days (3 independent
   pieces of evidence). Not true deletes it, and the same text is refused from then on (`rejected`).
3. **Secrets are never kept.** Engram does not keep one-time codes, passwords and PINs, full card numbers, CVVs, bank
   account numbers, or identity numbers of the Aadhaar, PAN or passport kind. This holds for every text that arrives through
   the tools above, and for what Engram puts in a signal. The check is Engram's own (`SecretWords` and `SensitivityRules`,
   with invisible characters removed and look-alike letters folded), extended for these writes. At most a neutral line
   stays, such as "A bank code arrived", with no digits. A fact or to-do holding a secret is `refused`. An imported entry is
   skipped. An annotation part or a session line is dropped. Skill copies are the one exception (4.1).
4. **It is all in the encrypted backup.** Facts, to-dos, sessions, skill copies and nudge state are part of Engram's
   encrypted backup and export, like notes. Only raw screenshots, screen recordings and videos expire, after the 3 or 6
   months the person chose. Memory and context (notes' text, facts, to-dos, sessions) are kept until the person deletes them.
5. **Day-one import.** On the first link Atom moves its own memory in with `memory.import` (batches of at most 50, done only
   when every batch was taken). Nothing on Atom's side is deleted. After that, new facts come one by one through
   `memory.remember`.
6. **Nudge fatigue.** Engram counts per kind how each nudge ended. A tap or `done` resets the count. A swipe, `dismissed`, or
   no answer while the nudge lasted counts as ignored. `not_now` counts as neither. A kind ignored 5 times in a row moves to
   one weekly summary, until the person taps one of it or turns it back on. At most 4 nudges a day by default (the person
   can change it). Meetings (`event`), travel (`trip`, `booking`) and reminders the person set themselves (a to-do's
   `remindAt`) are not counted and never held back.
7. **No circles.** While Engram serves a Link request from Atom, it makes no call to Atom: no `ai.generate`, no `agent.*`. An
   `ai.generate` that Engram sends never leads to an `agent.prepare`. On its side, Atom does not call Engram while it serves
   Engram's `ai.generate` or `agent.prepare`, and a preparation starts no other preparation (Atom's "No circles").
8. **Untrusted text goes only in `signal` and `draft`, and Atom's words back are shown as untrusted.** `instruction` is a fixed English template per kind, with no captured
   words at all. `title` is a fixed template per kind, filled with at most one display name (≤ 60) of a person or place.
   Everything read from notes, messages or screenshots travels in `signal`, and the text for the person's approval in
   `draft`. Atom builds its task from its own wording and passes Engram's fields as data (Atom's rule). Atom's own output back
   to Engram — `summary`, `draft` and the status `message` — is likewise shown to the person as plain text, word for word,
   attributed to Atom, with no markup or links acted on, and is never run as an instruction.
9. **Stable nudge ids, and the first answer wins.** A nudge id is `n_` + 26 characters derived from the signal id, the kind,
   the local day of the occurrence and, when the nudge is split per person (5.3), a stable key for that person — their `name`,
   with `phone` or `email` folded in when the signal holds it, not their position in `people` (whose order 2.4 does not fix) —
   so each per-person nudge has its own id. The same nudge has the same id on every device restored from the same memory. It is
   the `id` of `agent.prepare` and `agent.act`. Once one tap started the task, a second tap, a second device or a retry gets
   the same `taskId` (5.3). Engram marks the nudge answered and cancels its other copies.
10. **One-step Link setup.** Atom is a pinned caller (`config/cosmos-trust.json`), so it needs no approval screen in Engram
    for the classes pinned to it. Atom asks the person once, in Atom, whether Engram may hand it work. Linking is that one
    tap.
11. **Long material is cut for `ai.generate`.** Atom takes at most 50 data items, 120 000 characters in, 8 000 characters out
    and 60 s per call (`CosmosAi`: `MAX_DATA_ITEMS`, `MAX_DATA_CHARS`, `MAX_OUTPUT_CHARS`, `MAX_DEADLINE_MS`). For a long text,
    such as the minutes of a recorded meeting or call, Engram cuts it into chunks of about 20 000 characters on sentence
    boundaries, makes one call per chunk, and then one merge call over the chunk results. Each call is within those limits,
    and each is made only while the person waits for it, or while Engram is open.

## 7. Not on the Link

- **Calendar.** Engram reads the phone's calendar locally through `CalendarContract` (D28, `READ_CALENDAR`). Nothing about it
  is a Link tool. Each type Engram reads (calendar, notifications, screenshots) has its own access log in Engram. Writing to
  the calendar would get its own switch per type, but it needs `WRITE_CALENDAR` and replaces D28's "never written". That is a
  manifest and decision change, built only with the owner's approval.
- **Calls and places** stay on the phone (D142). They are never served, annotated or sent to Atom.
- **Running skills** stays in Atom.

## 8. Checklist for Engram's build (informative)

- [x] `tools/list` lists exactly the tools built. A tool that is not offered answers `-32601` `unknown_tool` (D438, D439).
- [ ] Stores for facts, to-dos, sessions, skill copies, signal and nudge state: a schema change, approved first. The owner approved
      them; facts are built (D439, schema 15), to-dos and sessions too (D441, schema 16, in the one to-do table and as AI chat notes).
- [ ] Locked writes go to the sealed inbox with `queued`. Locked reads answer `-32001`.
- [ ] `memory.changes`: a durable cursor, tombstones for 400 days, `reset`.
- [ ] `memory.skills`: whole records only, the short `content[0].text`.
- [ ] The `skills` class, and per-class approval for `include`: consent changes, approved first.
- [ ] The secret rule on every write. Sensitive classes kept out of everything but an approved `include`.
- [ ] Nudges: `setAuthenticationRequired(true)`, the private public version, the fatigue counts, stable ids, no polling.
- [ ] Nudges need `POST_NOTIFICATIONS` on API 33 and later, which Engram's manifest does not hold today: a manifest change,
      approved first.

## 9. Where Atom's code differs today (to align before both build)

Read from `namanwtf/atom` at `dd888b1`. Nothing here is wrong on Atom's side for an Engram that does not offer the tools yet.
Each point is what the shapes above assume.

1. **`memory.changes`**: Atom reads `items[].{id, type, text, updatedAt}`, `deleted`, and `cursor`. That matches. It does not
   handle `reset:true` yet: on `reset` it must drop its sealed copy before it merges. It sends `since` as the integer `0` the
   first time, which is valid.
2. **`memory.skills`**: Atom reads `skills[].{id, name, origin, enabled, deleted, body, files[{path, base64}]}`. That matches.
   It reads only the first page: it must follow `nextCursor`.
3. **`agent.act` is not idempotent yet.** `AgentLinkHost.act` starts a new task on every call. It must return the existing
   `taskId` for an `id` it already started (5.3, 6.9).
4. **`-32006` without `retryAfterMs`.** `CosmosAi.rateLimited()` and `busy()` carry no `data.retryAfterMs`. Engram copes (15
   minutes), but the field is part of this contract.
5. **Unknown tool `-32602`.** Atom answers `-32602` for a tool it does not offer, and changes to `-32601` (section 1). Engram
   answered `-32602` too until D438. Atom's `EngramMemoryLink` waits 6 hours only on `-32601`, so against an Engram before D438
   it asked again on every save and on every refresh.
6. **`memory.remember`** sends no `origin` (read as `extracted`) and no `type` (read as `fact`). That is fine. Atom stops
   on the first failed fact. A `refused` fact is a normal result and does not stop it.
7. **`memory.session`** sends no `workId`. For a task started by `agent.act`, it should send the act's `id`, so that Engram
   can close the nudge.
8. **Locked Engram.** Atom's background writes will often find Engram locked. They get `queued`, which Atom's code already
   treats as success (`Reply.Ok`).
