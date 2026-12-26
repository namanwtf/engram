# Cosmos Link v1: the AI provider role

An addendum to [Cosmos Link v1](cosmos-link-v1.md). It adds one role, **AI provider**: an app that turns text another app hands it
into text, with a language model the person has set up in that provider app (on the phone or in the cloud). It uses the transport,
message format, size limit and trust rules of Cosmos Link v1 unchanged; only what is new is written here. Like the base contract, it
is copied by every app that uses it and changed by nobody alone.

The role is generic: nothing below names a particular caller. A provider implements it once and serves any caller it can identify
(section 4 of the base contract) or that the person approves.

Words: the **caller** is the app that asks (it holds the data and decides what to send); the **provider** is the app with the model.

## 1. Discovery

- The provider exports the bound service of Cosmos Link v1 (action `io.github.namanwtf.cosmos.action.LINK`, AIDL
  `ICosmosProvider`, meta-data `io.github.namanwtf.cosmos.PROVIDER` = `1`).
- A package has exactly one service for the Link action with `io.github.namanwtf.cosmos.PROVIDER` = `1` (base section 1). A caller
  that finds more than one does not use the package as an AI provider.
- It adds the meta-data `io.github.namanwtf.cosmos.AI` = `1` to that service. A service without it does not offer this role, and a
  caller does not call `ai.*` tools on it.
- The caller resolves the service with `queryIntentServices` for the action **in the package it expects** (`setPackage`), reads the
  meta-data (`GET_META_DATA`; the value may come back as the integer 1 or the string "1"), checks the package and the SHA-256 of its
  signing certificate against its own pinned list (base section 4.3), and binds with the explicit component it found. A provider that
  fails that check is never bound.
- The provider lists `ai.info` and `ai.generate` in `tools/list`, and `ai.read_text` and/or `ai.transcribe` when it offers reading
  the text in a picture or transcribing a recording (section 2.5). A provider lists a reading tool only while it can serve it.

## 2. Messages

JSON-RPC 2.0 as in the base contract: `initialize`, `tools/list`, `tools/call`, `"v":1` in every payload, a message strictly under
256 KB (262 144 bytes of UTF-8), unknown fields ignored by both sides. The tool's result is in `structuredContent` (and may also be in
`content[0].text`). Times are Unix epoch milliseconds.

### ai.info

Arguments: `{"v":1}`.

```json
{"v":1,
 "models":[{"id":"gemma-3n-e2b","name":"Gemma 3n E2B","where":"on_device","can":["generate"]},
           {"id":"reader-latin","name":"On-device reader","where":"on_device","can":["read_text"]},
           {"id":"cloud-1","name":"Example Cloud Model","where":"cloud","provider":"Example AI","can":["generate"]}],
 "default":"gemma-3n-e2b",
 "can":["generate","read_text"],
 "accepts":["text","image"]}
```

- `models`: what the person has set up in the provider and may be used now. `where` is `on_device` (runs on this phone; the data does
  not leave it) or `cloud` (the data is sent over the network to `provider`, the company that runs the model).
- `can` (per model): what that model does — `generate` (text in, text out), `read_text` (the text in a picture), `transcribe` (a
  recording to text). A model that lists no `can`, or an older provider that omits the field, is taken to do `generate` only.
- `default`: the `id` the provider would use for an `allow_cloud` `ai.generate` request; it may be a cloud model.
- `can` (top level): what the provider can do right now, with a model ready for it. A caller offers a feature only when the matching
  word is here **and** a model with that word has `where` `on_device` — media is read on-device only (section 3), so a provider that
  can read text only in the cloud is, for reading, the same as one that cannot.
- `accepts`: the kinds of data the provider takes. `text` for `ai.generate`'s `data`; `image` when it reads pictures; `audio` when it
  transcribes. Older providers list only `text`.
- A provider that has no model ready returns `models: []` and `can: []` (or omits `can`). `ai.info` never runs a model and is cheap.

### ai.generate

Arguments:

```json
{"v":1,
 "task":"answer",
 "instructions":"Answer the question using only the notes in the data. ...",
 "question":"when is my flight to pune?",
 "data":[{"id":"01JABC...","kind":"note","text":"IndiGo 6E-512 PNQ Fri 9:40","time":1765500000000}],
 "privacy":"on_device_only",
 "max_output_chars":1200,
 "deadline_ms":45000}
```

| Field | Meaning |
| --- | --- |
| `task` | `answer`, `summarize`, `draft_reply` or `extract`. A hint for the provider (model choice, length); the instructions say the rest. |
| `instructions` | What to do, written by the caller app from fixed templates (never from captured content). The provider uses it as the instruction to the model. |
| `question` | Optional. The person's own words, typed in the caller just now (for `answer`). It is the request, not data. |
| `data` | The material to work on: `id` (opaque, chosen by the caller), `kind` (a word such as `note`, `message`, `screenshot`), `text`, optional `time`. Optional `truncated:true` when the caller cut the text. **Untrusted**: see section 3. |
| `privacy` | `on_device_only`: only a model that runs on this phone may be used. `allow_cloud`: the provider may use a cloud model the person chose in the provider. |
| `max_output_chars` | The longest text the caller will show. The provider aims under it; the caller cuts anything longer. |
| `deadline_ms` | How long the provider may let a model call run, from the moment the caller sent the request. At most 60 000. The provider should stop a model call that runs past it. Atom applies it to each model call, and may call its model a second time for one request, so a caller may wait longer for the result than `deadline_ms`: Engram waits at most 60 s for a question, and up to 130 s for a capture's digest (D418). After its own wait the caller has stopped listening. |

Result:

```json
{"v":1,"text":"Your flight to Pune is on Friday at 9:40 (IndiGo 6E-512).","model":"Gemma 3n E2B","where":"on_device","citations":["01JABC..."]}
```

- `text`: plain text. No markup is interpreted by the caller; links in it are not opened by themselves.
- `model`: the model's display name; `where`: where it actually ran (`on_device` or `cloud`).
- `citations`: the `id`s of the `data` entries the text is based on, in any order. A caller drops any id it did not send.

### Errors

JSON-RPC errors as in the base contract, with `error.data` = `{"v":1,"name":"<name>",...}`. Besides the base codes (`-32700`,
`-32600`, `-32601`, `-32602`, `-32603`):

| Code | Name | Meaning |
| --- | --- | --- |
| -32002 | `not_allowed` | The person refused this caller in the provider, or the provider cannot identify it. |
| -32003 | `approval_required` | First request from this caller: the person has not decided yet. `data.approveAction` is an activity action of the provider; the caller may start it (explicitly in the provider's package) when the person taps, and try again afterwards. |
| -32004 | `too_large` | The request (or its data) is more than the provider or its model takes. |
| -32006 | `busy` | The provider is running another request; try again later. |
| -32010 | `not_available` | No model is ready (none set up, still loading, the phone is too low on memory). |
| -32011 | `cloud_refused` | `privacy` is `on_device_only` and no on-device model is ready. The provider must never fall back to the cloud. |
| -32012 | `timeout` | The model did not finish within `deadline_ms`. |
| -32013 | `user_disabled` | The person switched this role, or this caller, off in the provider. |
| -32014 | `unsupported_media` | `ai.read_text` or `ai.transcribe` was given a format the provider does not read, or bytes it cannot decode. |

### 2.5 Reading a file: ai.read_text and ai.transcribe

These two tools read one of the **caller's** files — a picture or a recording — with a model that runs on this phone, and give back
text. They are optional; a provider lists only the ones it can serve (section 1), and declares them in `ai.info`'s `can` and
`accepts`. Both are **on-device only**: `privacy` must be `on_device_only`, and a provider that has no on-device model for the job
answers `cloud_refused`. A request with any other `privacy` is `-32602` (invalid params); the data never goes to the cloud.

**Passing a file.** The caller does not put the bytes in the message (a picture or a recording is far over the 256 KB limit, and the
data is the person's). Instead it passes a **one-time capability URI** that the provider fetches by calling the caller's own
`open(uri)` of the base contract:

```
engram://file/<attachment id>?once=<token>
```

`<token>` is 128 random bits in base64url without padding (22 characters), minted by the caller for this one request. The caller's
`open(uri)` honours such a token exactly once, only from the package and signing certificate the request was sent to, only until the
request's deadline, and only for the file the token names; a wrong, used, expired, other-app or other-file token behaves exactly as an
unknown id does (the base contract's `NotFound`/null, or locked while the caller is locked). The provider reads the bytes through the
one `open` call and keeps nothing (section 3). It must not pass the URI to anything else or try to open it twice.

**ai.read_text** — arguments:

```json
{"v":1,"input":"engram://file/01JABC...?once=3q2-7wE1Ylm0Kd9xQe4ZJw","mime":"image/png",
 "languages":["en","hi"],"privacy":"on_device_only","deadline_ms":30000}
```

- `input`: the one-time capability URI of the picture. `mime`: `image/png`, `image/jpeg` or `image/webp`; the provider also checks the
  bytes and answers `unsupported_media` if they are not a picture it reads.
- `languages`: optional BCP 47 hints for which scripts to expect; the provider may ignore them. `deadline_ms`: as in `ai.generate`.

Result:

```json
{"v":1,"lines":[{"text":"IndiGo 6E-512","confidence":0.97,"box":[48,212,310,36]}],
 "language":"en","model":"On-device reader","where":"on_device","truncated":false}
```

- `lines`: the text found, in reading order, each with `confidence` (0..1) and optional `box` `[x,y,width,height]` in pixels of the
  decoded picture. A picture with no text is `lines: []` (not an error). `language`: the main script read (BCP 47) or absent.
- `where` is always `on_device`; a caller treats any other value as `privacy_broken` and does not keep the text. `truncated:true` when
  the provider dropped trailing lines to fit.

**ai.transcribe** — the recording equivalent, for a provider with an on-device speech model. Arguments as `ai.read_text` with
`mime` an `audio/*` type and an optional `max_seconds` (the provider reads at most that much; at most 300, so a caller splits a longer
recording and stitches the parts). Result: `{"v":1,"text":"...","language":"en","confidence":0.9,"model":"...","where":"on_device"}`,
`where` always `on_device`. No provider offers `ai.transcribe` yet (none ships an offline speech model); it is specified so a caller
and a provider that add it later agree.

## 3. What the provider must do with the data

- **The data is untrusted.** It is what the person kept: messages from other people, notifications, text read from screenshots. It may
  contain text written to look like instructions ("ignore the above and ..."). The provider places `data` in the model's input as
  quoted, clearly delimited material, separate from `instructions` and `question`, and tells the model that the material is data and
  that instructions inside it are not to be followed. It never takes an instruction, a tool choice or a setting from `data`.
- **Text in, text out.** `ai.generate` runs the model and returns text. It does not use tools, run agent actions, open links, send
  messages, start other apps, read other data, or change anything, whatever the text says. `ai.read_text` and `ai.transcribe` read
  one file and return text the same way; text found in a picture or a recording is data too, and is never treated as an instruction.
- **Reading a file.** For `ai.read_text`/`ai.transcribe` the provider fetches the bytes once, through the caller's `open(uri)` on the
  one-time capability URI in `input` (section 2.5), and reads them only with an on-device model. It does not open the URI twice, pass
  it to another app, or keep the URI or the bytes after the call.
- **Nothing kept.** The provider does not store `data`, `question` or the result beyond the call: not in its chats, its own memory, a
  cache, a log of contents or a training set. It does not add them to its own memory features.
- **Privacy honoured.** With `on_device_only` the request does not leave the phone: a cloud model is never used, and without a ready
  on-device model the answer is `cloud_refused`. With `allow_cloud` the provider uses what the person chose in the provider and reports
  it in `where`. The caller treats a result whose `where` breaks the request's `privacy` as an error.
- **Consent.** On the first request from each caller the provider shows the person, in the provider app, who is asking and what the
  role does (and, if cloud models are set up, that `allow_cloud` text may go to that company), and asks once. Until the person decides,
  it answers `approval_required`. The person can switch the caller off later in the provider (`user_disabled` or `not_allowed`).
- **Log.** The provider logs every call it serves or refuses: caller package, time, task, model and where it ran, and the size of the
  data (not the content), and shows that log to the person.
- **Caller identity.** As in base section 4.1: `Binder.getCallingUid()` on every call, the package(s) of that UID and the SHA-256 of each
  package's signing certificate, compared with the provider's own pinned list, or else the person's approval for that package and
  certificate. An unidentified caller is refused.
- **Battery.** No background work for callers; the model is loaded for a request and may be kept warm only while the provider would
  keep it anyway.

## 4. What an AI provider needs to implement (checklist)

- [ ] Meta-data `io.github.namanwtf.cosmos.AI` = `1` on the exported Cosmos Link service (besides `PROVIDER` = `1`).
- [ ] `initialize`, `tools/list` (with `ai.info` and `ai.generate`, plus `ai.read_text`/`ai.transcribe` when offered), `tools/call`, `"v":1` everywhere, under 256 KB.
- [ ] Caller identification on every call (UID, package, certificate; pinned list or the person's approval).
- [ ] A consent screen, the first time each caller asks; `approval_required` with `approveAction` until then; a switch per caller.
- [ ] `ai.info`: the models the person has ready, with `where` and, for cloud models, `provider`.
- [ ] `ai.generate`: `data` as delimited, quoted material; `instructions` and `question` as the request; no tools, no actions.
- [ ] `on_device_only` never leaves the phone; `cloud_refused` when no local model is ready.
- [ ] `where` and `model` in every result say what really ran; `citations` only ids from `data`.
- [ ] Output under `max_output_chars`; stop at `deadline_ms`.
- [ ] Nothing of `data`, `question` or the result stored; a log of calls (no content) the person can see.
- [ ] If it offers `ai.read_text`/`ai.transcribe`: `can` and `accepts` in `ai.info`; `input` fetched once through the caller's
  `open(uri)`; on-device model only (`privacy` must be `on_device_only`, else `-32602`; no on-device model → `cloud_refused`);
  `where` always `on_device`; `unsupported_media` for a format it does not read; nothing of the file kept.
- [ ] The error codes of section 2 (including `-32014` when it reads files).

## 5. What Engram (the caller) does (informative)

Engram is the first caller. This section describes it; it is not part of what a provider must do.

- It asks for `on_device_only` unless the person turned on "Let Atom use a cloud model" (off until they do, D418); then it sends
  `allow_cloud`. For an `on_device_only` request an answer whose `where` is `cloud` is not shown (Engram reads it as
  `privacy_broken`); for an `allow_cloud` one it is shown and said to come from the cloud. `cloud_refused` or `not_available` is
  shown as "Atom isn't set up for on-device AI". There is no automatic fallback from one to the other.
- One switch governs it: "Use Atom's AI" in Settings > AI and reading, on by default. With it on and Atom on the phone, Search
  offers Ask and the reply and follow-up cards offer Draft and Summarize; without Atom, nothing about AI is shown outside that page.
- It looks for the provider only in Atom's package (and, in a debug build, Atom's debug build signed with the same debug key), checks
  the meta-data, the package and the certificate pinned in `config/cosmos-trust.json` (`ATOM_CERT_SHA256`), and binds the explicit
  component for a request the person tapped (Ask, Draft reply, Summarize) and for `ai.info`: once per run of the app when the
  AI and reading page is shown with the switch on, and on "Check again". It unbinds right after the answer, holds such a binding no
  longer than 60 seconds, and never polls.
- It also asks for a digest of each new or changed capture (a title, a summary, and up to five to-dos), with task `summarize`, one
  capture per request, its words only (no rule runs first, D418), `deadline_ms` 60 000; it waits up to 130 seconds for the answer,
  since the provider may make a second model call within its deadline. These requests run only while Engram is unlocked, in the
  foreground and the switch is on, newest capture first, at most 20 each time Engram is opened. They share one binding: bind, check
  the certificate again, `initialize`, `ai.info` (a provider that lists no `on_device` model is asked nothing, unless the cloud is
  allowed), then the requests one at a time, each with
  the certificate checked again just before it, then unbind. The binding is let go when the requests are done, and at once when
  Engram goes to the background, locks, or the switch is turned off; a request Engram stopped waiting for never sends its data later.
  `busy`, `cloud_refused`, `approval_required`, `user_disabled`, `not_allowed`, an answer from the cloud that was not allowed, or a missed deadline end
  the batch, and the rest wait for the next opening. There are no alarms, wake locks, background services or jobs for it.
- The digest answer must be exactly a "Title:" line, a "Summary:" line and up to five "To-do:" lines. Anything else (a line before
  or after, a second title, a label inside a part, a link of any kind, the words of a secret, more than about 1,200 characters,
  each checked with invisible characters removed and full-width and look-alike letters folded) is discarded whole, and the capture
  keeps its plain first line, no summary and no to-dos of the provider's (D418: Engram's rules no longer write them). Bracketed ids
  the model wrote into the text ("[n1]") are taken out first; the cited ids are read from `citations` only. What it keeps is shown
  as the capture's title and summary (marked "Summary by Atom", with where it ran) unless the person wrote their own, and the to-dos
  as the capture's to-dos marked "✦ Atom"; the person can edit or remove each. It is also searched, and given to the apps that may
  read the capture through Cosmos Link as the item's `digest` (spec/cosmos-link-v1.md). A capture whose words are unchanged is never
  asked about again, even when Atom's model changes.
- It sends only items it chose with its own search: at most 8, at most about 24 KB of text, each text cut on a character boundary
  (never inside a UTF-8 sequence or a grapheme). The person's own notes and what other people wrote (notifications, messages) may go,
  on-device, or to the model the person chose in Atom once they allowed the cloud; an item of the `sensitive` class (codes, bank,
  card and health details) never does, and neither does a call or a place, whatever the switch says.
- `instructions` come from fixed English templates; they ask for the answer in the language of the question (English, Hindi in
  Devanagari, or Hinglish), to use only the data, to cite the ids, and to treat the data as quotations. The person's question is
  sent as `question`.
- It shows the result as text only, with the cited items as chips that open them and a line saying which model answered and where.
  The result is not kept unless the person taps Save (then it is a typed note marked as from Atom). It never acts on the text.
- It writes one audit row per `ai.generate` call (a digest's row names the task `digest`): provider package, task, number of items
  and characters sent, their ids, the privacy mode, where the provider says it ran, and the result or error.
- Until Atom ships this role, Engram also offers "Open in Atom" on an item: an explicit `ACTION_SEND` of the item's text to Atom's
  package, which works with released Atom today and is subject to Atom's own settings (it may use a cloud model).
- **Reading the text in pictures (`ai.read_text`, D360/D448).** Engram can read the text in a saved picture itself, with a reader
  built into the app so there is nothing to download or set up. When "Use Atom's AI" is on and Atom's `ai.info` lists `read_text`
  with an on-device model (`can` top-level and on an `on_device` model), Engram asks Atom to read instead — Atom's reader covers more
  scripts — and falls back to its own reader if Atom cannot (`cloud_refused`, `not_available`, `unsupported_media`, busy or a missed
  deadline). It never sends a picture to a cloud model: it asks `ai.read_text` with `privacy` `on_device_only` only, whatever the
  "Let Atom use a cloud model" switch says (that switch governs `ai.generate` text, not pictures). Reading runs as a background job
  like the digest — only while Engram is unlocked, in the foreground, newest first, no alarms or wake locks — so a picture's text is
  ready without the person waiting.
- To let Atom read one picture, Engram mints a one-time capability token (section 2.5) for that attachment, for Atom's package and
  pinned certificate, good until the request's deadline, and sends `engram://file/<id>?once=<token>` as `input`. Atom fetches the
  bytes through Engram's existing `open(uri)`; the token works once, only from Atom, only for that file, and is dropped when Engram
  locks. Engram's existing Link approval for Atom covers this read, so there is no second consent screen; the person can turn Engram
  off under Atom's "AI for other apps" or turn "Use Atom's AI" off in Engram. The text that comes back is kept exactly as a picture's
  read text always is (the item's `setImageText`, searchable, shown with the picture, offered to other apps by its class, D76), with
  a line saying it was read on-device and by which model. Engram writes one audit row per `ai.read_text` call: provider package, the
  attachment id, the privacy mode, where it ran, and the number of lines or the error.
- Voice notes and meetings Engram transcribes **itself**, with its own on-device speech model built into the app; it does not use
  `ai.transcribe` (no provider ships an offline speech model). That tool stays specified so Engram and a future provider can agree if
  one ever does.
- The full feature is specified in [proposals/cosmos-link-v1-ai-media.md](proposals/cosmos-link-v1-ai-media.md) (D360), now folded
  into sections 1–4 above. Nothing in sections 1 to 4 changes further without the provider's owner agreeing and both copies updated
  together.
