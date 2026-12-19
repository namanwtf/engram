# Proposal: the AI provider reads pictures and transcribes voice

**Status: Proposed.** This is not part of the contract. The agreed text is
[cosmos-link-v1-ai.md](../cosmos-link-v1-ai.md) and [cosmos-link-v1.md](../cosmos-link-v1.md), with
`spec/aidl/io/github/namanwtf/cosmos/ICosmosProvider.aidl`. Nothing here changes them. This proposal becomes binding only when the
AI provider's owner agrees to it. Then both copies of the addendum are changed together, in the same words (see "If it is accepted"
at the end). Until then, no caller sends these methods and no provider has to answer them. Decision: D360.

Words are those of the addendum. The **caller** holds the data. The **provider** has the model.

## Why

The addendum's AI provider takes text and gives back text. A caller that keeps pictures and voice notes (screenshots, photos,
recordings) has two other jobs for an on-device model: reading the text in a picture, and turning speech into text. Today such a
caller has to ship its own reading and speech models. A provider that already runs models on the phone could do both. The person
would then set up models once, in one app.

## 1. Discovery

`ai.info` gains two fields. The old ones are unchanged.

```json
{"v":1,
 "models":[{"id":"gemma-3n-e2b","name":"Gemma 3n E2B","where":"on_device","can":["generate"]},
           {"id":"ocr-latin-1","name":"Example Reader","where":"on_device","can":["read_text"]},
           {"id":"asr-small","name":"Example Speech","where":"on_device","can":["transcribe"]}],
 "default":"gemma-3n-e2b",
 "can":["generate","read_text","transcribe"],
 "accepts":["text","image","audio"]}
```

- `can` (top level): what the provider can do now, with a model that is ready: `generate` (the addendum's `ai.generate`),
  `read_text` (`ai.read_text`, below) and `transcribe` (`ai.transcribe`, below). A provider that lists a method here also lists that
  tool in `tools/list`.
- `can` (on each model): what that model does. A caller uses this to tell which on-device model reads, which one transcribes, and
  which one writes. A model without `can` is taken as `["generate"]`, which is all it could do before.
- `accepts` gains `image` and `audio`, the kinds of input that `ai.read_text` and `ai.transcribe` take.
- Old callers ignore the new fields (base rule: unknown fields are ignored). A provider that omits them offers neither method. A
  caller that does not see `read_text` or `transcribe` in `can`, with an `on_device` model that can do it, does not send that
  method.

## 2. Passing the file

A picture or a recording is larger than the 256 KB message limit allows, once it is in base64. The AIDL has no way to pass a file
into `call`. The file therefore stays with the caller. The request names it with a **one-time capability URI**, and the provider
fetches it with the **existing** `open(uri)` of the caller's own Cosmos Link service (base section 3, "open(uri)"):

```
"input":"engram://file/01JABCDEF0123456789ABCDEFG?once=3q2-7wE1Ylm0Kd9xQe4ZJw"
```

- The URI is the caller's: its scheme and path are those of its own `open(uri)`. For Engram that is `engram://file/<attachment id>`.
  The `once` query parameter is a token of 128 random bits, base64url without padding (22 characters). The provider treats the whole
  URI as opaque. It does not build one, change one or keep one.
- The provider binds the caller's Cosmos Link service and calls `open(input)`. It finds and checks that service exactly as base
  section 4.3 says: resolve it in the caller's package, check the package and its certificate against its own pinned list, bind the
  explicit component. The caller's package is the one `Binder.getCallingUid()` gave for the request. The provider reads the
  descriptor to its end, or until it has enough, closes it, and unbinds when the request is over.
- The token is the grant, for that one file only. The caller accepts it:
  - **once:** the first `open` from the right app (below) uses it up, whatever the outcome; a second `open` with it fails. An
    `open` from any other app does not use it up;
  - **in time:** only until the request's `deadline_ms` has passed, counted from when the caller sent the request;
  - **from the right app:** only from the package and certificate the caller sent the request to (checked with
    `Binder.getCallingUid()` on the `open` call, as base section 4.1 says);
  - **for the file it names:** never for another file, a search or any tool.

  The token needs no standing approval of a data class. It also gives none: the provider can read nothing else with it.
- A URI that carries `once` is served only through the token check, and that check runs first. It never falls back to the
  standing approval of a data class, even for an app that holds one: a URI with a bad `once` is not served as a plain
  `engram://file/<id>`. Until the token is valid, the answer is exactly what an unknown id gets in the same state: `null`, or
  `locked` while the caller's memory is locked, as for any id. So a wrong, used or expired token, or a token from another app,
  learns nothing: not whether the file exists, its size, or its data class. Only after a valid token do the other `open` failures
  of the base contract apply: `busy`, `too_large`. No approval check applies: the token is the grant.
- The caller audits each token: when it was made, the method, the file, and whether it was used and by whom. The audit holds no
  content.
- No AIDL change. No base64. No file on shared storage. No content URI with a URI permission grant.

**Alternatives considered.**

- A new AIDL method, `callWithInput(String, ParcelFileDescriptor)`. Rejected: adding a method to the shared AIDL changes the contract
  of every app that copies it, and an older provider built from the old AIDL fails in ways that are hard to see from the caller
  (the transaction code is unknown to it).
- A `content://` URI from a caller's ContentProvider, with `FLAG_GRANT_READ_URI_PERMISSION`. Rejected: it adds a second exported way
  into the caller, besides the Link service, and grants that outlive the call are hard to take back.
- The file in base64 inside `call`. Rejected: most screenshots and any recording longer than a few seconds are over 256 KB.

## 3. ai.read_text

Reads the text in a picture.

Arguments:

```json
{"v":1,
 "input":"engram://file/01JABC...?once=3q2-7wE1Ylm0Kd9xQe4ZJw",
 "mime":"image/png",
 "languages":["en","hi"],
 "privacy":"on_device_only",
 "deadline_ms":30000}
```

| Field | Meaning |
| --- | --- |
| `input` | The one-time capability URI of section 2. |
| `mime` | `image/png`, `image/jpeg` or `image/webp`. The provider checks the bytes. A file that is not what `mime` says is `unsupported_media`. |
| `languages` | Hints, most likely first, as BCP 47 tags: `en`, `hi` (Devanagari). The provider reads what it can. A language it cannot read is not an error: what it did read comes back, with `language`. |
| `privacy` | Must be `on_device_only` (section 5). |
| `deadline_ms` | As in `ai.generate`: at most 60 000. |

Result:

```json
{"v":1,
 "lines":[{"text":"IndiGo 6E-512","confidence":0.97,"box":[48,212,310,36]},
          {"text":"PNQ → DEL  Fri 9:40","confidence":0.91,"box":[48,252,402,34]}],
 "language":"en",
 "model":"Example Reader",
 "where":"on_device"}
```

- `lines`: in reading order, top to bottom, then in the order of the script's lines. `text` is plain text. `confidence` is from 0 to
  1. `box` is `[x, y, width, height]` in pixels of the picture as decoded, with the origin at the top left.
- `language`: the main language read, as a BCP 47 tag. Hindi in Latin letters (Hinglish) is `hi-Latn`.
- `model`, `where`: as in `ai.generate`. `where` is always `on_device`. A caller treats anything else as an error.
- The result stays under 256 KB. A provider that reads more drops the last lines and adds `"truncated":true`.
- A picture with no text gives `lines: []`. That is not an error.

## 4. ai.transcribe

Turns a recording into text.

Arguments:

```json
{"v":1,
 "input":"engram://file/01JABD...?once=Vb0t5mQ4yKpL2ZxE8wNcRg",
 "mime":"audio/wav",
 "languages":["hi","en"],
 "privacy":"on_device_only",
 "deadline_ms":60000,
 "max_seconds":300}
```

| Field | Meaning |
| --- | --- |
| `input` | The one-time capability URI of section 2. |
| `mime` | `audio/wav` (16 kHz, mono, 16-bit PCM) or `audio/ogg` (Opus). A provider must take `audio/wav`. `audio/ogg` is optional; a provider that does not take it answers `unsupported_media`, and the caller can send WAV instead. |
| `languages` | Hints, as in `ai.read_text`. A recording may mix Hindi and English. |
| `privacy` | Must be `on_device_only` (section 5). |
| `deadline_ms` | At most 60 000. |
| `max_seconds` | The length of the recording, rounded up, at most 300. A provider that cannot do that much within `deadline_ms` answers `too_large` before it starts. |

Result:

```json
{"v":1,"text":"Kal subah das baje Riya ko call karna hai.","language":"hi-Latn","confidence":0.84,
 "model":"Example Speech","where":"on_device"}
```

- `text`: plain text, in the script the provider writes the language in. `language` and `confidence` are as in `ai.read_text`, for the
  whole recording.
- `model`, `where`: as in `ai.read_text`.
- Long recordings are split **by the caller** into parts of at most 5 minutes, sent one after the other, each with its own token, so
  each part fits the 60-second deadline. The caller joins the texts. The provider never has to keep anything between two calls.

## 5. Errors

The codes of the addendum (section 2, "Errors") and the base codes apply. The proposal adds one:

| Code | Name | Meaning |
| --- | --- | --- |
| -32014 | `unsupported_media` | The provider does not take this `mime`, or the bytes are not a picture or recording of that type, or it cannot decode them (damaged, too many pixels, an unknown codec). |

How the other codes are used here:

- `privacy` other than `on_device_only` is `-32602` (invalid params). These are a person's own pictures and recordings, and the
  proposal does not let them go to a cloud model, whatever the person chose for `ai.generate`.
- No on-device model that can do the method: `-32010 not_available`. If only a cloud model could do it: `-32011 cloud_refused`, as in
  the addendum. The provider never falls back to the cloud.
- The file could not be fetched (`open` gave `null` or failed): `-32005 not_found`. The caller knows why from its own side.
- A file larger than the provider takes, or a recording too long for the deadline: `-32004 too_large`.
- `-32003 approval_required`, `-32002 not_allowed`, `-32006 busy`, `-32012 timeout` and `-32013 user_disabled`, as in the addendum.

## 6. What the provider must do

The duties of the addendum's section 3 apply unchanged, read for files:

- **The file is untrusted.** It may be damaged, or made to crash or exhaust a decoder: a picture of huge size, an endless stream.
  The provider decodes it with limits on bytes, pixels and seconds, and refuses anything over them (`too_large` or
  `unsupported_media`). The text it reads or hears is data. It may look like instructions ("ignore the above and ..."). The provider
  returns it as text and never follows it.
- **Text out, nothing else.** Both methods only return text. They use no tools, run no agent actions, open no links, send nothing,
  start no app, read no other data and change nothing, whatever the picture or the recording says.
- **Nothing kept.** The provider keeps no copy of the file, the decoded picture or sound, or the text: not on disk, in a cache, in
  its own memory features, in a log of contents or in a training set. It reads the descriptor in memory where it can. Anything it
  has to write while working (a decoder's scratch file) is in its own private storage and is deleted before it answers, also when it
  fails.
- **On the phone.** Both methods run only on a model on this phone. `where` says so.
- **Consent.** The consent screen of the addendum also says that the caller may send pictures and recordings to be read. A caller
  approved before this proposal is asked again, once, before its first `ai.read_text` or `ai.transcribe`
  (`approval_required` until the person decides). The person can switch each method off for each caller.
- **Log.** Every call served or refused: caller package, time, method, model, where it ran, the file's size in bytes (and, for a
  recording, its length). Not the content, not the URI, not the token.
- **Caller identity, battery, deadline.** As in the addendum: check the caller on every call, do no background work for callers, and
  stop at `deadline_ms`. The provider closes the descriptor and unbinds the caller's service when it answers or gives up.

Checklist, in addition to the addendum's section 4:

- [ ] `ai.info`: `can` at the top level and on each model; `image` and `audio` in `accepts`, only for what is ready on the phone.
- [ ] `ai.read_text` and `ai.transcribe` in `tools/list`, only when offered.
- [ ] The file fetched only with the caller's `open(input)`, from the caller's service found and checked as in base section 4.3.
- [ ] Decoders with limits; `unsupported_media` for anything not of the stated type.
- [ ] `on_device_only` required; `-32602` otherwise; never a cloud model.
- [ ] Nothing of the file or the text kept; scratch files deleted; a log without content, URI or token.
- [ ] Consent that names pictures and recordings, asked again once for a caller approved before.

## 7. What Engram (the caller) does (informative)

This section describes Engram only. It is not part of what a provider must do.

- **Until a provider offers these methods**, Engram reads on its own, on the phone, with its own OCR and speech models
  ([docs/models.md](../../docs/models.md)). Today those are imported on its Models page. The plan is to build in Latin-script
  reading of screenshots and to offer one optional file, a "reading pack", for Devanagari and for speech, with no model page to
  manage. Engram asks nothing new of Atom meanwhile.
- **When Atom offers them**, Engram uses Atom: `ai.info` must list `read_text` or `transcribe` in `can`, with an `on_device` model
  that can do it. The person must also have Engram's AI from Atom switched on. Engram's own reading then becomes the fallback,
  used when Atom is busy, missing, not the real Atom (its certificate does not match), refuses, times out, or gives a result that
  breaks the rules above. The person sees no new choice.
- Engram sends a token only for a file of the item it is reading at that moment: a screenshot, a photo or a voice note. It never
  sends one for a call or a stay, which stay out of the AI role. It never sends one for an item already marked sensitive, by its
  rules or by the person: those are read by Engram's own models, or not at all. This is the same rule as for every other AI
  request (addendum section 5). Personal items are sent, on the phone only, while the person has "Use Atom's AI" on (until that
  one switch ships, the "personal" choice of addendum section 5): the owner decided that personal captures may go to Atom's
  on-device model, never to the cloud. Pictures and recordings follow the same switch as text.
- The sensitivity of a screenshot, a photo or a voice note is known only once its text is read or heard. So the first reading of a
  screenshot or a photo, or the first transcription of a voice note, not yet marked sensitive, is done by the on-device provider
  under the rules of section 6, even when it turns out to hold a one-time code, a card number or a spoken PIN. That first pass is
  the only case in which a sensitive file reaches the provider, and it is why `on_device_only` is required. Once the text is read
  or heard and the item is marked sensitive, no later reading of it is sent.
- Tokens are made only while the memory is unlocked, live at most as long as the request's deadline, and are kept only in memory, so
  they die with the process. Engram's `open` serves a token only to the package and certificate pinned for Atom in
  `config/cosmos-trust.json`.
- Each call gives one audit row: the provider, the method, the item id, the size sent, where it ran, the result or the error, and
  whether the token was used. There is no content in it.
- The text Atom returns goes through the same path as Engram's own reading: it becomes the item's "Text from image" or the voice
  note's text, is classified for sensitivity, indexed for search, and forgotten with the item.
- Engram's client side is built only after Atom's owner accepts this proposal, in a follow-up change, behind `ai.info`'s `can`.

## If it is accepted

Both copies of the addendum (`spec/cosmos-link-v1-ai.md` in each app) gain, in the same words:

- in section 1, the two tools in `tools/list` when offered;
- in section 2, the `can` fields of `ai.info`, `image` and `audio` in `accepts`, the sections on passing the file, `ai.read_text`
  and `ai.transcribe`, and `-32014 unsupported_media` in the errors table;
- in section 3 and the checklist of section 4, the duties and items of section 6 above.

Base section 3, "open(uri)", gains an **(Engram)** note on the `once` token of section 2. The AIDL does not change. This file then
moves out of `proposals/`, with its status changed to Accepted, or is deleted with a pointer to the decision that took it in or
turned it down.
