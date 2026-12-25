# Engram plan: one memory for every AI and every device

Owner decision, 2026-12-20. This replaces the direction in the README and in the decisions it names below. Until each step
ships, the code still does what the README says; this file says where it is going and in what order.

## What Engram becomes

Engram is the quiet store underneath. It captures what you keep on your devices, turns each thing into a memory note, keeps
those notes encrypted, finds them again, and serves them to the AIs you allow. Every job that needs understanding (titles,
summaries, to-dos, people, dates, answers, briefs) is done by an AI: Atom on the phone, or another AI you connected. Engram
no longer does those jobs with its own rules.

"Quiet" means Engram does not do AI work itself; it does not mean it holds less. It holds every kind of memory:

- **Things you see and save**: screenshots, photos, videos, voice notes, posts and links shared from any app.
- **Files**: documents of every common kind (PDF, Word .docx, spreadsheets, slides, text), read for their words and structure.
- **People**: contacts, with what you know about each person and every note that mentions them.
- **Knowledge**: notes, journal and day pages, topic pages, things you learned, highlights from what you read.
- **Skills**: how-to steps that worked (Atom's learned routines), prompts, checklists, recipes for tasks, so any AI can reuse
  them instead of working it out again.
- **Code**: snippets, commands and the projects you work on, so a coding AI starts from what you already did.
- **Work with AIs**: what each AI session decided, learned or left to do, written back at its end, so the next one does
  not start from zero.

Each kind becomes a memory note with a type, so an AI can ask for exactly one kind ("my skills for publishing a release",
"the contract docx from March", "code I wrote for the login screen").

Three complaints drive the change, and each has a fix below:

1. The app is heavy: 28 screens, a setup checklist of up to 11 steps, cards and briefs nobody asked for.
2. It does AI work with hand-written rules (about 3,000 lines of extraction rules, cards, "what matters", briefs) instead of
   handing it to an AI.
3. Setting it up is a chore, and screenshots are hard to keep: off by default, a permission maze, only new ones, only one folder.

## 1. Keep what is inside, not the files

Every capture becomes a **memory note**:

- the exact text it contained (read on the device: OCR for pictures, transcription for audio and video),
- what is in it, in words (written by the AI),
- the facts: who, what, when, where, amounts, links,
- links to people, places, projects and topics,
- where it came from, when, and who wrote each part (you, an AI, or someone else's words you captured).

Videos get a transcript, a few key moments described, and a summary. Documents get their text in sections and a summary.

**Originals do not pile up, but the way back stays.** An original (the picture, the recording, the file) is kept until its
note is done and checked, then for a retention window of 3 months (6 months as the other choice), then deleted; the note and a
small preview stay. Anything pinned keeps its original for good (receipts, IDs). There is a storage budget: past it, the oldest
unpinned originals go first. Memory size grows with notes, not with files.

Every note keeps **a link back to where the thing lives**, so it can be opened again after the copy is gone:

- a post or video shared from an app: its web address and the app it came from (opens that post in that app);
- a screenshot of a post: the address of what was on screen when it was taken, where the app shows one (Atom can read it
  from the screen), else the app and the time;
- your own photo or video: a reference to it in your gallery or photo backup, so Engram does not keep a second copy at all;
- a document: where it is stored.

If the post or file was deleted at its source, the link says so plainly, and the note still holds what was in it.

**A second brain, inside Engram only.** Notes link to each other like a wiki. Topic pages build themselves ("Goa trip"
gathers every screenshot, message and booking about it) and a day page is the journal of that day. The links, pages and graph
live inside Engram's encrypted store and are shown only in Engram (and to an AI you allowed, one note at a time). There is no
plain-text export and no other notes app opens the memory; the only export is the encrypted backup.

## Security: strong, not only "encrypted"

The encryption itself (AES-256-GCM; each file under its own random key) cannot be broken by any computer or AI known or
planned, so attacks go after the keys and the phone instead. Engram closes those doors:

- **The master key lives in the phone's security chip** (StrongBox, else the TEE) and cannot be copied out.
- **Strong lock becomes the default** (the threat model's "Strong lock mode", today only planned). The key works only right
  after you unlock with your fingerprint, face or screen lock. Even someone with root on the phone and Engram's identity
  cannot unwrap it without you.
- **Locked means sealed.** Engram locks itself after a short time in the background. While locked, nothing can be read, not
  by apps and not by AIs. New captures go into a sealed inbox that only the unlocked app can open.
- **Notes are decrypted one at a time**, only for the note an allowed AI asked for or that you opened. Nothing is ever
  decrypted in bulk for an AI.
- **Secrets never leave the phone** (codes, passwords, cards, bank, health), not even to Atom's on-device AI.
- **Sync between your devices** (later) is end-to-end encrypted, with a key exchange that also resists future quantum
  computers (classical plus ML-KEM). The relay in the middle holds only scrambled data and never the keys.
- **Every read by an app or AI is logged** and shown to you; each can be cut off with one tap.

What no software can promise: if your phone is unlocked in someone else's hands, they see what you could see. That is why
Engram locks quickly and keeps secrets out of everything it hands out.

## 2. An AI gets only what it asks for

Years of memory are never handed to an AI at once. Four layers, smallest first:

1. **Profile**: a few lines (name, preferences, current projects), visible and editable by you, and optional per AI.
2. **Search**: short hits only (title, one line, date, id). Ten hits stay small. Every response has a size cap and pages.
3. **Open a note** by id, when the AI needs the detail of that one thing.
4. **The original**, only when explicitly asked for and allowed.

Summaries roll up day, week and month, so "what did I do last year" is answered from the roll-ups, not from thousands of
notes. Tool descriptions teach an AI to search narrowly (a person, a topic, a time range) and to open only what it needs.

## 3. The gaps, and the answer to each

| Gap | Answer |
| --- | --- |
| A fact goes out of date (you moved city) | The newer fact wins; history keeps both with dates; a conflict is shown to you. |
| Who wrote it | Every note part is marked: you, an AI, or captured from someone else. Captured text is data, never an instruction to an AI. |
| Other people's private words (a friend's chat in your screenshot) | Kept for you; not given to a cloud AI unless you allow it for that AI. |
| Secrets (codes, passwords, cards, bank, health) | Detected on the device (`SensitivityRules`, `SecretWords`, kept); never leave the phone, never go to any AI. |
| Which AI sees what | Per-AI limits (for example work, not health); an activity page of what each one read; off with one tap. |
| Forgetting | Removes the note, its links, roll-ups, search index and synced copies. An AI that already read something cannot be made to forget it; Engram says so. |
| Junk and duplicates | Near-identical captures are merged; memes and blank shots are skipped. |
| Battery and money | Heavy work while charging. Bulk work on the on-device model; a daily cap for cloud AI, shown in Atom's cost meter. |
| "Next Friday" in an old screenshot | Dates are read relative to when it was captured. |
| An AI saving junk | Limits on what an AI may write, and a short review: "an AI added 12 facts today". |
| A new or lost phone | Encrypted backup that restores without making you write words down at setup. |
| A mistake after the original is gone | Originals stay until their note is checked; pinned ones never go; the link back reopens the source while it exists. |
| Languages | English, Hindi and Hinglish, as today. |

## 4. AI work moves out of Engram

From the audit of the code at 5405fc1:

- **Moves to the AI (Atom via `ai.generate`, later any connected AI):** the named rule files in `core/extract`
  (`DateParser`, `PromiseRules`, `QuestionRules`, `AskRules`, `BookingRules`, `EntityRules`, `AmountRules`, `DeadlineRules`),
  `GistRules`, `CaptureDigestRules`, the people links in `Graph`, `CardEngine`, `core/people/*` except `OwnerWritten` (who
  wrote an item, which section 3 relies on) and `CallMatch` (joins calls to contacts), `core/brief/*` (`PromiseFixes`, used by
  `core/store/Todos.kt`, moves with the to-dos), `core/day/*`, `app/brief/*`.
- **Deleted:** `core/matters/*` (restore keeps reading, or skips, the matters tables of older backups: `core/export/Restorer.kt`
  imports them), `ImageExpiry`, `MattersImportance`, `app/remind/*` (Atom already does reminders; the notification-permission
  check `Reminders.canNotify` moves where the kept code needs it, and alarms already set are cancelled once on upgrade).
- **As built (D420, D421):** the screens went first (D420), then the engines of `core/brief`, `core/day`, `core/matters` and
  `core/people` and `MattersImportance` (D421). `PromiseFixes` moved to `core/store` beside the to-dos, `OwnerWritten` to
  `core/extract`, the capture page's two person corrections to `store/PersonFixes`; `CallMatch` was deleted with its last callers and
  returns with calls in the memory. `ImageExpiry` stays for the screenshots' images. The rules and `CardEngine` wait for step 6.
- **Place naming stays and grows (owner, 2026-12-20; D415).** `NamePlaceCard` (on Memory since D420) and the naming parts of `LocalSources`
  (`namingCandidates`, `nameFromStay`, `ignoreFromStay`) stay. When a place has been a regular stop for more than a week,
  Engram asks the owner once to say what it is — Home, Office, Gym, Hotel, or a name of their own — and keeps that label
  (`PlaceLabel`, with `HOTEL` added) to use inside Engram. Places remain local: never in Cosmos Link, never to any AI. As built
  (D424): three days in 28, the first and last more than seven apart; asked the day the question is first shown, and an unanswered
  question counts as "Don't ask".
- **Easy by default, part 1: screenshots (D435, 2026-12-22).** As built: screenshots of Engram allowed by default (as since D261);
  the window is secure only while the backup words are shown or typed, or when the person turns hiding on; the approval of another
  app follows the switch. The optional app lock is part 2. Tests guard the wiring itself: the main window's rule on a real window,
  the Backup page telling it, and the copied words on the clipboard (sensitive, cleared after a minute).
- **Usability, part 1 (D434, 2026-12-21).** Owner priority, ahead of step 6. As built: plain words in every English string (no
  word of the code, empty lists say what to do next), a small card with Try again when Android's dialog is refused, and Settings
  cut to five rows with everything else on More. The first run, the lock, screenshots of Engram, "Allow Atom" and Today wait.
- **Easy by default, part 2: opening (D436, 2026-12-22).** As built: "Ask to unlock Engram", off by default; off, the lock screen
  opens the memory without a prompt; Engram still locks after it is left and encryption at rest is unchanged; the backup words,
  export, restore and Link approval keep their own checks. Letting another app read the memory, turning a refused app back on
  and online AI on ask "Confirm it's you" first unless this opening was itself checked (not just the switch being on now);
  existing installs lose the open prompt on upgrade.
- **Places battery (D433, 2026-12-21).** The owner's battery page showed Engram's location use as a drain. As built: the passive
  request is one fix in 5 minutes, and "Use GPS now and then" is one GPS try that ends within a minute, at most every 30 minutes and
  12 times a day, when Engram's newest fix is old or rough (hourly standing request below Android 12). No network location (D147),
  no new permission, manifest unchanged.
- **A lighter download (D440, 2026-12-22).** The owner asked for a lighter app. As built: one release APK per phone ABI next to
  the universal one (arm64 14.5 MB instead of 25 MB) and the libraries' translations left out; the release workflow checks and
  publishes all three. The models stay downloads, R8 already shrinks the code, and the battery work above stays as it is.
  **D442** adds a signed x86_64 APK to each release for Atom's end-to-end Link tests on x86_64 emulators: its own build
  (`-Pengram.x86_64=true`, in `app/build/x86_64`), so the phone APKs and the universal one stay ARM only and unchanged.
- **Kept (mechanical, or protects data before it leaves):** `SensitivityRules`, `SecretWords`, `WordEdge` and `WordEdgeCases`,
  OCR, transcription, full-text search and vectors, source health, the OCR queue, the calls-and-places store (`LocalSources`).
- **Changes to the AI link:**
  - The digest queue no longer runs rules first. It asks the AI for the whole note.
  - What the AI writes is indexed for search and served over Cosmos Link (this replaces D391).
  - The person may allow their chosen model in Atom, cloud included (`allow_cloud`), with secrets never sent; today every
    request is `on_device_only`. The owner confirmed this on 2026-12-20 ("Allow cloud with consent"): one switch, off until the
    person turns it on; sensitive items, calls and places are never sent, whatever the switch says.
  - A new Link tool, `memory.annotate`, lets an AI write a note's parts back.

## 5. Seven screens

1. **Memory**: one search field, newest notes, one Add button, "Ask Atom" under the search field.
2. **Note**: what it says, its text, its links; Pin, Share, Forget, Ask Atom about this.
3. **Capture pill** (as today).
4. **Sources**: what Engram keeps, each on or off.
5. **Apps and AIs that can read your memory**: access and activity in one place.
6. **Backup**.
7. **Forget** (everything, or by source or date).

Gone or merged: the For you tab, cards, briefs and night review, the setup checklist, what matters, people pages, the Day
page as a screen (it becomes a note), reminders, and most of the 16 Settings pages.

## 6. Setup in one step

- **First launch:** one screen, one button. It asks for photo access, then screenshots are kept from that moment.
- **Past screenshots:** it offers to bring in the ones already on the phone.
- **Defaults on:** share, screenshots and the capture pill.
- **Models:** no browser and no importing files one by one at setup. Until sync (step 7) brings a network, Engram has none,
  so the models come bundled where their size allows (Latin text reading first), Atom's on-device models are used where
  Atom offers them (the owner's "offline first; if Atom offline is set, use that"), and the rest stays an import on the "AI
  and reading" page, never a setup step.
- **Backup words:** not part of setup. Backup is set up quietly and offered later.

## 7. Screenshot policy

- **Kept by default:** every screenshot, from any screenshot folder, not only one named "Screenshots".
- **Notifications:** none after each screenshot. The high-importance "Screenshot kept" notification (D321) goes.
- **Old screenshots:** no removal offers. Originals follow the retention rule in section 1.
- **Screenshots of Engram itself:** allowed, with hiding as an option (D261, already off by default). Blocking stays only on
  the fields that show backup words or a passphrase, and on the Cosmos Link approval screen (`LinkApprovalActivity`).

## 8. Across devices and AIs

The "no network permission" rule (threat model, "Who we defend against" item 5; the INTERNET removal in the manifest;
`tools/ci/manifest_check.py`; D11) is replaced by:

- **Between your own devices:** end-to-end encrypted sync. Anything in the middle sees only scrambled data.
- **Serving memory to AIs:** one standard, MCP, which Cosmos Link already follows.
  - On the phone, through Cosmos Link.
  - On a computer, through a small companion that serves memory to desktop AI apps with no cloud in between.
  - Later, a connector address for web and phone AI apps, with the per-AI limits and the activity page from section 3.
- **Never sent:** secrets stay on the device in every case.

## Order of work

1. **Atom serves `ai.generate`** (the AI provider role), so Engram's AI jobs have somewhere to go. Done on Atom's side (Atom
   4.0.31): Engram's release key is pinned there, the first request is answered with `approval_required`, and Atom's Settings
   shows a switch and a call log per app.
2. **One-step setup and the screenshot policy** (sections 6 and 7): the quickest relief.
3. **Engram stops running its rules first:**
   - the digest becomes the AI's whole note;
   - what the AI writes goes into search and Link;
   - person-allowed `allow_cloud`;
   - the rule-based cards, briefs, matters and reminders section 4 lists are removed.

   As built, the removal is two changes. **D420** (the app): Memory becomes the start screen with the one suggestion Home had
   (a stopped source, the backup words, a place to name); Home, For you, the brief and night review, What matters, the Extras
   page and "Remind me" go, and `POST_NOTIFICATIONS` with them (Engram posts nothing now); what the briefs and reminders left
   outside the memory (the sealed digest and its key, alarms, channels, preferences) is cleared once; What matters' tables are
   switched off. **D421** (`:core`): the engines of the briefs, What matters, the open loops, the person pages and the day go;
   restore keeps reading their tables and a forget keeps wiping their rows, in plain SQL. `CardEngine` and the rules that feed what stays (`QuestionRules` for reply-owed cards,
   `PromiseRules` and `DeadlineRules` for to-dos and follow-up cards, `BookingRules` and `DateParser` for travel cards and "Add
   to calendar", `EntityRules` for the people links) stay until step 6: they go when an AI writes a note's parts back through
   `memory.annotate`, since until then nothing else makes what Cosmos Link's `cards.list` and the capture page show.
4. **Seven screens** (section 5); delete the screens section 4 lists (the rules wait for step 6, above).

   As built so far: screens 1 to 3 came with D419 and D420. **D422** builds screens 4 and 5 inside Settings: Sources takes in
   the Screenshots page and shows what the phone stopped (D122) with its fix, and "Keep Engram running" one tap away; Apps and
   AIs puts each Cosmos Link app's switches, how much it read and a one-tap cut-off next to Atom's AI switches and the newest
   reads. Settings goes from seven rows to six. **D423** (PR 3b, first half) adds Forget by date to Forget (screen 7), folds the
   Lock page into "Lock and security", and adds About (the licence, the source, the open-source parts): seven rows, the landing
   settled. Still to come (PR 3b, second half): Backup with a restore inside the app that replaces a memory which holds things,
   which reverses D92 and needs a staged, crash-safe swap of the vault (tested on a phone, D423).
5. **Memory notes, originals with retention and links back, topic and day notes** (sections 1 and 2); Strong lock as default.
   The Note screen takes over the capture page's main controls (sensitivity, to-dos, voice); until then its "All details" opens the
   capture page (D420).

   As built so far: **D424** (PR 1) asks once about a place that has been a regular stop for more than a week, with Office and Hotel
   among the quick names (D415). **D425** (PR 2) gives every note a type from how it came in (Screenshot, Photo, Video, Voice
   note, Link, Document, Message, Event, Call, Place, Note, Journal), which the person can change on the Note screen, also to
   Topic, Learned, Highlight, Skill, Code or AI chat; schema 13. Not handed to other apps or AIs until step 6.
   **D426** (PR 3) keeps a link back for each note that came from outside Engram (schema 14, `origins`): the web address it came
   with or its screenshot shows, a shared file's place, a calendar event, or at least the app and the time; the Note screen opens
   it with "Open where it came from" (ACTION_VIEW only), says so plainly when a file or an event is no longer on this phone, and
   says it cannot check a web page from here (no internet). Notes kept before get theirs once, after the next unlock. No new
   permission: a link back to the person's own photos and videos waits for PR 4. Not handed to other apps or AIs until step 6.
   **D427** (PR 5, before PR 4) builds the retention of originals as a trial run only: the eight checks (active, not pinned
   and not kept; done; not the only copy of the meaning; preview; link back; checked; nothing still due; old enough), the
   budget (oldest first to 90 %, only the age skipped, none if too few qualify), and the one delete path, which checks every
   note again in the transaction at the delete and in this build refuses anything but a dry run. Settings, Sources shows
   "Would free X, N originals" with the default rule (3 months, 2 GB); nothing is deleted until PR 6 turns it on with the
   person's choice of window and budget. PR 4 (photos and videos by reference, with the gallery's video permission) is next.
   **D428** (U1a) shows a note on the Note screen as a typed object: a short table of its facts (who, when, where, amounts, a
   booking, its topic, where it came from and when it was kept), from what Engram already holds and led by what its type is
   about; the person's own summary over Atom's, Atom's said to be Atom's; what was captured, said whose words they are; the look
   in one file of tokens. App only. **D429** makes `:core:test` take the source folders it reads as text as inputs, so a change to
   the app alone runs its repo-wide checks (they were skipped from the cache before). **D430** (U1b) ends the Note screen with
   "Appears in" (what it is linked to, each with how many notes it is in; a tap searches for it) and "Related notes" (the newest
   notes sharing one of them; a tap opens it, never a sensitive note), from two read-only graph queries. **D431** (U1c) shows
   each type as the thing it is: a call (who, which way, when, how long; a missed call marked) and a stay (the place, when, how
   long, how many stays it has, from one read-only count) as their own table; a picture cut at 240 dp so the page stays in
   sight, a tap showing all of it, and the web addresses read in it to open (never a sensitive note's); a link as a card with
   its site and title. The Today dashboard (U2) follows.
6. **Atom reads and writes Engram as its memory** (search, open, annotate), through the four layers.
   As built so far: **D437** writes the contract only, in
   [spec/cosmos-link-v1-memory.md](../spec/cosmos-link-v1-memory.md). It covers the memory calls Engram will serve to Atom,
   the skill copies, the worker calls Engram makes to Atom on a nudge, the Signal and the sensitive classes, and the
   requirements both apps keep. It was checked against Atom's code. No app code yet: the build order waits for the owner.
   **D438** answers a tool Engram does not offer with `-32601` `unknown_tool` (section 1 of that addendum), so Atom's current
   build waits 6 hours instead of asking again on every save.
   **D439** (the owner approved step 6's new stores) builds the facts store (schema 15, in the
   encrypted database and the export), `memory.remember` (duplicates, supersession that never deletes, gated guesses, the
   secret rule, the class only raised, queued while locked) and `memory.profile` (pinned first, newest next, 200 and 1 200
   characters). **D441** builds `memory.session` (an AI chat note with its to-dos and lessons, the same `workId` updating it) and
   the to-dos (`memory.todo.add`, `.list`, `.done`) in the one to-do table (schema 16: an app's to-do is a commitment with its
   author, on the note it names or on the app's own "AI to-dos" note), queued while locked, with the secret rule, and never a
   sensitive one listed. Next: `memory.import`, `memory.changes`, `memory.annotate`, the "What Engram knows" page,
   `memory.upcoming` and patterns, the skill copies, and nudges (which post `remindAt`), each its own pull request.
7. **Encrypted sync and the computer companion** serving memory to desktop AIs; then the connector for web and phone AIs.

Decisions this replaces, to be rewritten as each step lands: D10, D11, D12, D102, D103, D104, D120, D121, D123, D160 to D169,
D170 to D173 (D174 was already removed by D370), D190, D193, D194, D273, D300, D321 (and the notification parts of D322), D330,
D390, D391 (D143, naming a place, stays and is extended by D415). D5 (no WorkManager, so no wake lock or foreground service) and
D122 (source health) stay; sync may at most need D5's `ACCESS_NETWORK_STATE` clause rewritten. Also replaced: the extraction,
"Attention budget" and "Screens" sections of `architecture.md`; the extraction and network parts of `threat-model.md`;
`models.md`.
