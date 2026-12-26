# Cosmos Link v1

How the apps of the Cosmos suite talk to each other on one phone. On-device only: no network, no shared signing key.
This file and `spec/aidl/io/github/namanwtf/cosmos/ICosmosProvider.aidl` are the contract. Apps copy them; nobody changes
them unilaterally. Everything below that the contract leaves open is marked **(Engram)**: a choice Engram made and documents so
a client can rely on it, and which a later revision of the contract may make normative.

## 1. Provider

- An exported, bound `Service`.
- Intent action: `io.github.namanwtf.cosmos.action.LINK`.
- Manifest meta-data on the service: `io.github.namanwtf.cosmos.PROVIDER` = `1`.
- One such service per package **(Engram)**: Engram's package, debug builds included, has exactly one service for this action, so
  a client can resolve it with `queryIntentServices` and expect a single result. A client that finds more than one in a package
  should not guess which to bind.
- Binder interface (AIDL):

```aidl
package io.github.namanwtf.cosmos;
interface ICosmosProvider {
    String call(String request);
    ParcelFileDescriptor open(String uri);
}
```

A client discovers providers with `PackageManager.queryIntentServices` for the action (it must declare the action in a
`<queries>` element), then checks each result as described in section 4 before it binds.

## 2. Messages

MCP-style JSON-RPC 2.0, one request per `call`, one response string back.

- Methods: `initialize`, `tools/list`, `tools/call`.
- Every payload (request params and result objects) carries `"v":1`. Unknown fields are ignored by both sides.
- A message (request or response) is strictly under 256 KB (262 144 bytes UTF-8), measured on the whole serialised response.
  Larger results are paginated with an opaque string `cursor` / `nextCursor`. Files and anything else large are fetched with
  `open(uri)`. **(Engram)** The provider targets 200 KB per response, because a Binder transaction buffer is about 1 MB per
  process and a Java string is two bytes per character in a Parcel. The target is checked on the real serialised response
  (the result appears twice, in `structuredContent` and, escaped again, in `content[0].text`), so a page of items full of quotes or
  newlines is cut to fewer items, never over the target. An item that cannot fit even alone is returned with its text cut
  (`textTruncated:true`, text ending in `…`) and a `nextCursor`, so a client that follows cursors always makes progress.
- **(Engram)** A request `id` is a string (at most 1 024 characters), a number or null; anything else is `-32600`.
- Times are Unix epoch milliseconds (**Engram**).

### initialize

```json
{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"v":1,"clientInfo":{"name":"valence","version":"1.2.3"}}}
{"jsonrpc":"2.0","id":1,"result":{"v":1,"protocolVersion":"2025-06-18","capabilities":{"tools":{}},"serverInfo":{"name":"engram","version":"0.1.0"}}}
```

### tools/list, tools/call

```json
{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{"v":1}}
{"jsonrpc":"2.0","id":2,"result":{"v":1,"tools":[{"name":"memory.search","description":"...","inputSchema":{"type":"object"}}]}}

{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"v":1,"name":"memory.search","arguments":{"query":"flight friday"}}}
{"jsonrpc":"2.0","id":3,"result":{"v":1,"isError":false,"structuredContent":{"v":1,"items":[]},"content":[{"type":"text","text":"{\"v\":1,\"items\":[]}"}]}}
```

**(Engram)** The tool's JSON result is in `structuredContent`, and the same JSON text is in `content[0].text` for generic MCP
clients. Both count towards the size limit, so page sizes are chosen on the serialised response.

### Errors

JSON-RPC errors: `-32700` parse, `-32600` invalid request, `-32601` unknown method, `-32602` invalid params, `-32603` internal.
**(Engram)** Application errors, with `error.data` = `{"v":1,...}`:

| Code | Name | Meaning |
| --- | --- | --- |
| -32001 | `locked` | The memory is locked (the user has not unlocked Engram). Reads fail. `memory.capture` from a pinned-allowlist caller is accepted into the sealed inbox instead (`status:"queued"`). |
| -32002 | `not_allowed` | The caller is not on the allowlist and has no approval for this data class. |
| -32003 | `approval_required` | Same, but the user can approve: `data.dataClass` names the class, `data.approveAction` is the activity action to start with `startActivityForResult`. |
| -32004 | `too_large` | `memory.get` only: the item is larger than the 200 KB target (read it from a search page, which cuts its text). |
| -32005 | `not_found` | Unknown id or uri, or an archived item. |
| -32006 | `busy` | **(Engram)** Try again later: the caller already has a search or card list running (one at a time per caller), has 20 requests waiting for the user's tap, or (D439) the sealed inbox is full. `data.retryAfterMs` says how long to wait, at most 900 000. |

**(Engram, D438)** A `tools/call` naming a tool Engram does not offer is `-32601` with `data.name` `unknown_tool`, locked or not;
`-32602` stays for a tool it serves called with bad arguments, and for a call with no tool name.

**(Engram)** `-32602 invalid_params` also covers a `query` over 1 000 characters and any cursor that was not made by this provider, for this
caller and these arguments, in this process.

## 3. Engram tools

All inputs ignore unknown fields.

### Item

```json
{"id":"01J...","kind":"note","source":"share","createdAt":1765500000000,"title":"Flight to Pune","text":"IndiGo 6E-512 ...",
 "people":["Asha"],"dueAt":1765700000000,"sensitivity":"personal"}
```

`kind`: `note | message | screenshot | photo | voice | web | event | other` **(Engram)**. `sensitivity`: `general | personal | sensitive`.
`dueAt` is optional. **(Engram)** An item may also carry `attachments: [{"uri":"engram://file/<id>","mime":"image/png","size":123}]`
and, in search results, a `snippet`. There is no relevance score: it would say something about the rank of items the caller may not read.
**(Engram, D418)** An item of `memory.search` or `memory.get` may also carry what Atom wrote of it:

```json
"digest":{"title":"Flight to Pune on Friday","summary":"IndiGo 6E-512 leaves at 9:40 on Fri.","todos":["Web check-in"],"by":"atom","model":"Gemma 3n"}
```

It is optional and additive (`v` stays 1; a client that does not know it ignores it): present only when Atom made a current digest of
the item, never for a `sensitive` item. `title` beside it stays the person's own title (empty when they wrote none); `todos` are the
open to-dos Atom gave the item that the person did not reject. It is read under the same grants as the item's text.

### Card

```json
{"id":"c_...","kind":"reply_owed","title":"Reply to Asha","subtitle":"asked 2 days ago","reason":"Asha asked \"can you send the deck?\" and you have not replied.",
 "sourceRef":"01J...","priority":70,"sensitivity":"personal","expiresAt":1765900000000,
 "actions":[{"id":"open","label":"Open","needsConfirm":false}]}
```

`kind`: `reply_owed | follow_up | travel | other`. `priority` is 0..100 (**Engram**). `sourceRef` is the item id (or another
provider's reference).

### Tools

| Tool | Arguments | Result |
| --- | --- | --- |
| `memory.capture` | `text`, `title?`, `kind?`, `people?[]`, `dueAt?`, `sensitivity?` | `{id, status}` where `status` is `stored` or `queued` (sealed inbox while locked) |
| `memory.search` | `query`, `limit?` (max 50), `cursor?`, `kinds?[]`, `since?` | `{items:[Item], nextCursor?}` |
| `memory.get` | `id` | `{item: Item}` |
| `memory.forget` | `id` | `{status:"pending_confirmation", requestId}` (deleting needs a tap in Engram) |
| `cards.list` | `kinds?[]`, `limit?`, `cursor?` | `{cards:[Card], nextCursor?}` |
| `cards.act` | `id`, `actionId` | `{status:"done" \| "pending_confirmation", requestId?}` |

**(Engram) What the tools do with those arguments.**

- `memory.search` returns the newest items for an empty `query`. A query returns at most 500 results over all its pages; a cursor
  past that is empty. `kinds` is applied before paging (a list that names no known kind matches nothing). A cursor is only good for the
  caller, query, filters and grants it was made for and only until the provider process ends: it is not a place to start from. One
  search or card list runs at a time per caller; a second one meanwhile is answered `busy`.
- Every read follows one rule: an item (or card, or file) of sensitivity *s* is readable exactly when the class `memory.read.<s>` is
  granted to the caller (see section 4). A caller that may read nothing is refused before anything is looked up, so it cannot tell a
  real id from a missing one. `memory.get`, `memory.forget` and `open` treat an archived item as not found, as search does.
- `memory.forget` needs `memory.write` and the read class of the item. Asking again for what is already waiting returns the same
  `requestId`; an app has at most 20 requests waiting (`busy` after that); a request nobody answers lapses after a day and its row is
  deleted after a week.
- `cards.list` and `cards.act` need the `cards` class and, for each card, the read class of the item it comes from (a card quotes it).
  `done`, `dismiss` and `snooze` take effect at once, with no tap: they change the card and what is behind it (an owed reply or a
  promise is marked done). Only actions that leave Engram (`needsConfirm`) wait for the user.
  **Note (Engram, D420):** the wire and the output of `cards.list` and `cards.act` are unchanged: the same requests, fields,
  kinds, actions and errors. Only how a card closes is said differently. Engram no longer shows cards on a screen of its own, so a
  card never closes through Engram's own UI. It closes when a caller sends `done`, `dismiss` or `snooze` through `cards.act`, or
  when its cause resolves: the question is answered, the promise is ticked off on its capture's page, the capture is forgotten, or
  the card's `expiresAt` passes.

### open(uri)

`engram://file/<attachment id>` returns a read-only `ParcelFileDescriptor` of the **decrypted** content (a pipe fed by Engram;
Engram never writes plaintext to disk for this). Needs the same approval as reading the item that owns the file. **(Engram)** The
file is decrypted chunk by chunk as the client reads. Files over 32 MiB are not served; at most four files are sent at once; a client
that stops reading is cut off after 30 seconds and one that closes its end stops the sender; the copy also stops when Engram locks.
Failures are Binder exceptions: `null` for an unknown or archived file, `IllegalStateException("locked")`,
`IllegalStateException("busy")`, `IllegalArgumentException("too_large")`, `SecurityException("approval_required:<class>")` or
`SecurityException("not_allowed:<class>")`. **(Engram)** The URI may also carry `?once=<token>`, a one-time capability Engram mints
for the AI provider to read a single file it is about to hand to `ai.read_text`/`ai.transcribe` (see cosmos-link-v1-ai.md §2.5). With
a valid token the call needs no per-class approval — the token is the grant — and works once, only from the app and certificate the
token was minted for, only until the request's deadline, and only for the file it names; a wrong, used, expired, other-app or
other-file token behaves exactly as an unknown id (`null`, or `locked` while Engram is locked). A call or a stay is never served this
way even with a token.

## 4. Trust

1. The callee (provider) checks every call, not only the bind: `Binder.getCallingUid()`, the package(s) of that UID, and the
   SHA-256 of the signing certificate of each package, against a pinned allowlist in one config file
   (**Engram**: `config/cosmos-trust.json`). Release fingerprints come from repository variables at build time
   (`ENGRAM_CERT_SHA256`, `VALENCE_CERT_SHA256`, ...). A debug-only entry is allowed in debug builds and is compiled out of
   release builds.
   **(Engram)** A fingerprint variable holds one SHA-256 fingerprint, or two (a key rotation overlap) separated by a comma or a space;
   anything else fails the build. For a UID that several packages share, every package must be pinned and the caller gets only the
   classes all of them have. If the certificate of any one package cannot be read, the caller is treated as unidentified.
2. Any other app needs **explicit user approval per data class** (**Engram** data classes: `memory.read.general`,
   `memory.read.personal`, `memory.read.sensitive`, `memory.write`, `cards`). Approval is a screen in the provider the user
   taps; it can be revoked in the provider's Privacy screen. **(Engram)** Read classes are approved one by one but climb together:
   approving `personal` also approves `general`, approving `sensitive` approves both; turning `general` off turns `personal` and
   `sensitive` off, and so on upwards. An app the user refused is not asked again until the user turns it on in Privacy; an app that
   carries the package name of a pinned app without its key is refused outright (it is not the real app). An entry of the pinned
   allowlist must list the lower read classes of every read class it lists.
3. The caller verifies the provider the same way: it resolves the service to a package with `queryIntentServices`, checks that
   package and its certificate against its own pinned list, and binds with an **explicit component** of that package, so what
   answers is that package's service.
4. No signing key is shared between apps.

## 5. Consent and audit

The callee logs every read and write: caller package, data class, time (and result count). **(Engram)** Refusals are logged once per
caller, class and minute, and the log keeps 90 days (and at most 20 000 rows). Anything that sends, pays, books or
deletes needs a user tap in the provider app: **(Engram)** such a tool call returns the normal result
`{"status":"pending_confirmation","requestId":...}` and takes effect only when the user confirms in the provider.

## 6. Battery

Bind on demand, unbind after 60 seconds idle, never poll. The provider does no background work for callers.

## 7. Future

Atom becomes a client and may add card ranking and drafts. Orbit and Kaon become providers. Android AppFunctions may be added later
as an extra surface over the same tools.

An app with a language model can also be an **AI provider** (text in, text out, for another app that asks): that role is defined in
the addendum [cosmos-link-v1-ai.md](cosmos-link-v1-ai.md), over this same transport and trust.

The memory Atom reads and writes in Engram, the copies of Atom's skills, and the worker calls Engram makes to Atom when the
person answers a nudge are defined in the addendum [cosmos-link-v1-memory.md](cosmos-link-v1-memory.md) (D437). It is agreed
but not built yet: nothing in sections 1 to 6 changes until it is.
