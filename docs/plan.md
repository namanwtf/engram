# Engram plan: one memory for every AI and every device

Owner decision, 2026-12-20. This replaces the direction in the README and in the decisions it names below. Until each step
ships, the code still does what the README says; this file says where it is going and in what order.

## What Engram becomes

Engram is the quiet store underneath. It captures what you keep on your devices, turns each thing into a memory note, keeps
those notes encrypted, finds them again, and serves them to the AIs you allow. Every job that needs understanding (titles,
summaries, to-dos, people, dates, answers, briefs) is done by an AI: Atom on the phone, or another AI you connected. Engram
no longer does those jobs with its own rules.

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

**Originals do not pile up.** An original (the picture, the recording, the file) is kept until its note is done and checked,
then for a retention window (default 30 days, pending the owner's choice), then deleted; the note and a small preview stay.
Anything pinned keeps its original for good (receipts, IDs). There is a storage budget: past it, the oldest unpinned
originals go first. Memory size grows with notes, not with files.

**A second brain.** Notes link to each other. Topic pages build themselves ("Goa trip" gathers every screenshot, message and
booking about it) and a day page is the journal of that day. Everything exports as a plain Markdown folder that opens in
Obsidian or any notes app: no lock-in.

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
| A mistake after the original is gone | Originals stay until their note is checked; pinned ones never go. |
| Languages | English, Hindi and Hinglish, as today. |

## 4. AI work moves out of Engram

From the audit of the code at 5405fc1:

- **Moves to the AI (Atom via `ai.generate`, later any connected AI):** the extraction rules in `core/extract/*`
  (`DateParser`, `PromiseRules`, `QuestionRules`, `AskRules`, `BookingRules`, `EntityRules`, `AmountRules`, `DeadlineRules`),
  `GistRules`, `CaptureDigestRules`, the people links in `Graph`, `CardEngine`, `core/people/*`, `core/brief/*`, `core/day/*`,
  `app/brief/*`.
- **Deleted:** `core/matters/*`, `ImageExpiry`, `MattersImportance`, place naming (`LocalSources`, `NamePlaceCard`),
  `app/remind/*` (Atom already does reminders).
- **Kept (mechanical, or protects data before it leaves):** `SensitivityRules`, `SecretWords`, OCR, transcription, full-text
  search and vectors, source health, the OCR queue.
- **Changes to the AI link:**
  - The digest queue no longer runs rules first. It asks the AI for the whole note.
  - What the AI writes is indexed for search and served over Cosmos Link (this replaces D391).
  - The person may allow their chosen model in Atom, cloud included (`allow_cloud`), with secrets never sent; today every
    request is `on_device_only`.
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
- **Downloads:** the text-reading and speech models download by themselves on Wi-Fi, or come bundled. No browser and no
  importing files one by one.
- **Backup words:** not part of setup. Backup is set up quietly and offered later.

## 7. Screenshot policy

- **Kept by default:** every screenshot, from any screenshot folder, not only one named "Screenshots".
- **Notifications:** none after each screenshot. The high-importance "Screenshot kept" notification goes.
- **Old screenshots:** no removal offers. Originals follow the retention rule in section 1.
- **Screenshots of Engram itself:** allowed, with hiding as an option (D261, already off by default). Blocking stays only on
  the fields that show backup words or a passphrase.

## 8. Across devices and AIs

The "no network permission" rule (threat model, "Who we defend against" item 5; the INTERNET removal in the manifest;
`tools/ci/manifest_check.py`; D5, D11) is replaced by:

- **Between your own devices:** end-to-end encrypted sync. Anything in the middle sees only scrambled data.
- **Serving memory to AIs:** one standard, MCP, which Cosmos Link already follows.
  - On the phone, through Cosmos Link.
  - On a computer, through a small companion that serves memory to desktop AI apps with no cloud in between.
  - Later, a connector address for web and phone AI apps, with the per-AI limits and the activity page from section 3.
- **Never sent:** secrets stay on the device in every case.

## Order of work

1. **Atom serves `ai.generate`** (the AI provider role), so Engram's AI jobs have somewhere to go. In progress on the Atom side.
2. **Engram stops running its rules first:**
   - the digest becomes the AI's whole note;
   - what the AI writes goes into search and Link;
   - person-allowed `allow_cloud`.
3. **One-step setup and the screenshot policy** (sections 6 and 7).
4. **Seven screens** (section 5); delete the rules and screens section 4 lists.
5. **Memory notes, originals with retention, topic and day notes, Markdown export** (sections 1 and 2).
6. **Atom reads and writes Engram as its memory** (search, open, annotate), through the four layers.
7. **Encrypted sync and the computer companion** serving memory to desktop AIs; then the connector for web and phone AIs.

Decisions this replaces, to be rewritten as each step lands: D5, D10, D11, D12, D102, D103, D120 to D123, D160 to D169, D170 to
D174, D190, D300, D330, D390, D391; the extraction, "Attention budget" and "Screens" sections of `architecture.md`; the
extraction and network parts of `threat-model.md`; `models.md`.
