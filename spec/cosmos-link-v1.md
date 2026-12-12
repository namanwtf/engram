# Cosmos Link v1

How the apps of the Cosmos suite talk to each other on one phone. On-device only: no network, no shared signing key.
This file and `spec/aidl/io/github/namanwtf/cosmos/ICosmosProvider.aidl` are the contract. Apps copy them; nobody changes
them unilaterally. Everything below that the contract leaves open is marked **(Engram)**: a choice Engram made and documents so
a client can rely on it, and which a later revision of the contract may make normative.

## 1. Provider

- An exported, bound `Service`.
- Intent action: `io.github.namanwtf.cosmos.action.LINK`.
- Manifest meta-data on the service: `io.github.namanwtf.cosmos.PROVIDER` = `1`.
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
  process and a Java string is two bytes per character in a Parcel.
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
| -32004 | `too_large` | The result would exceed 256 KB even for one entry. |
| -32005 | `not_found` | Unknown id or uri. |

## 3. Engram tools

All inputs ignore unknown fields.

### Item

```json
{"id":"01J...","kind":"note","source":"share","createdAt":1765500000000,"title":"Flight to Pune","text":"IndiGo 6E-512 ...",
 "people":["Asha"],"dueAt":1765700000000,"sensitivity":"personal"}
```

`kind`: `note | message | screenshot | photo | voice | web | event | other` **(Engram)**. `sensitivity`: `general | personal | sensitive`.
`dueAt` is optional. **(Engram)** An item may also carry `attachments: [{"uri":"engram://file/<id>","mime":"image/png","size":123}]`
and, in search results, `score` and `snippet`.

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

### open(uri)

`engram://file/<attachment id>` returns a read-only `ParcelFileDescriptor` of the **decrypted** content (a pipe fed by Engram;
Engram never writes plaintext to disk for this). Needs the same approval as reading the item that owns the file.

## 4. Trust

1. The callee (provider) checks every call, not only the bind: `Binder.getCallingUid()`, the package(s) of that UID, and the
   SHA-256 of the signing certificate of each package, against a pinned allowlist in one config file
   (**Engram**: `config/cosmos-trust.json`). Release fingerprints come from repository variables at build time
   (`ENGRAM_CERT_SHA256`, `VALENCE_CERT_SHA256`, ...). A debug-only entry is allowed in debug builds and is compiled out of
   release builds.
2. Any other app needs **explicit user approval per data class** (**Engram** data classes: `memory.read.general`,
   `memory.read.personal`, `memory.read.sensitive`, `memory.write`, `cards`). Approval is a screen in the provider the user
   taps; it can be revoked in the provider's Privacy screen.
3. The caller verifies the provider the same way: it resolves the service to a package with `queryIntentServices`, checks that
   package and its certificate against its own pinned list, and binds with an **explicit component** of that package, so what
   answers is that package's service.
4. No signing key is shared between apps.

## 5. Consent and audit

The callee logs every read and write: caller package, data class, time (and result count). Anything that sends, pays, books or
deletes needs a user tap in the provider app: **(Engram)** such a tool call returns the normal result
`{"status":"pending_confirmation","requestId":...}` and takes effect only when the user confirms in the provider.

## 6. Battery

Bind on demand, unbind after 60 seconds idle, never poll. The provider does no background work for callers.

## 7. Future

Atom becomes a client and may add card ranking and drafts. Orbit and Kaon become providers. Android AppFunctions may be added later
as an extra surface over the same tools.
