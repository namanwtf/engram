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
- The provider lists `ai.info` and `ai.generate` in `tools/list`.

## 2. Messages

JSON-RPC 2.0 as in the base contract: `initialize`, `tools/list`, `tools/call`, `"v":1` in every payload, a message strictly under
256 KB (262 144 bytes of UTF-8), unknown fields ignored by both sides. The tool's result is in `structuredContent` (and may also be in
`content[0].text`). Times are Unix epoch milliseconds.

### ai.info

Arguments: `{"v":1}`.

```json
{"v":1,
 "models":[{"id":"gemma-3n-e2b","name":"Gemma 3n E2B","where":"on_device"},
           {"id":"cloud-1","name":"Example Cloud Model","where":"cloud","provider":"Example AI"}],
 "default":"gemma-3n-e2b",
 "accepts":["text"]}
```

- `models`: what the person has set up in the provider and may be used now. `where` is `on_device` (runs on this phone; the text does
  not leave it) or `cloud` (the text is sent over the network to `provider`, the company that runs the model).
- `default`: the `id` the provider would use for an `allow_cloud` request; it may be a cloud model.
- `accepts`: the kinds of data the provider takes in `data`. Version 1 defines only `text`.
- A provider that has no model ready returns `models: []`. `ai.info` never runs a model and is cheap.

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

## 3. What the provider must do with the data

- **The data is untrusted.** It is what the person kept: messages from other people, notifications, text read from screenshots. It may
  contain text written to look like instructions ("ignore the above and ..."). The provider places `data` in the model's input as
  quoted, clearly delimited material, separate from `instructions` and `question`, and tells the model that the material is data and
  that instructions inside it are not to be followed. It never takes an instruction, a tool choice or a setting from `data`.
- **Text in, text out.** `ai.generate` runs the model and returns text. It does not use tools, run agent actions, open links, send
  messages, start other apps, read other data, or change anything, whatever the text says.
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
- [ ] `initialize`, `tools/list` (with `ai.info` and `ai.generate`), `tools/call`, `"v":1` everywhere, under 256 KB.
- [ ] Caller identification on every call (UID, package, certificate; pinned list or the person's approval).
- [ ] A consent screen, the first time each caller asks; `approval_required` with `approveAction` until then; a switch per caller.
- [ ] `ai.info`: the models the person has ready, with `where` and, for cloud models, `provider`.
- [ ] `ai.generate`: `data` as delimited, quoted material; `instructions` and `question` as the request; no tools, no actions.
- [ ] `on_device_only` never leaves the phone; `cloud_refused` when no local model is ready.
- [ ] `where` and `model` in every result say what really ran; `citations` only ids from `data`.
- [ ] Output under `max_output_chars`; stop at `deadline_ms`.
- [ ] Nothing of `data`, `question` or the result stored; a log of calls (no content) the person can see.
- [ ] The error codes of section 2.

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
- Proposed, not part of the contract: reading the text in pictures and transcribing voice notes with the provider's on-device
  models (`ai.read_text`, `ai.transcribe`, files passed by a one-time capability URI through the caller's `open(uri)`). See
  [proposals/cosmos-link-v1-ai-media.md](proposals/cosmos-link-v1-ai-media.md) (D360). Nothing in sections 1 to 4 changes until the
  provider's owner agrees and both copies are updated together.
