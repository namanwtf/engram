# Engram

Private, encrypted, on-device memory for Android. Part of the Cosmos suite (with Atom, Orbit, Kaon and Valence).

> **Status: early.** This README describes what Engram is built to be. The "Status" table below says what exists in the repository today;
> everything else is planned and is marked as such in the docs.

Engram keeps what you choose to keep, and what you let it see, in one encrypted place on your phone, finds it again, and turns it
into a short list of useful next steps. It has **no network permission** (CI fails the build if one appears): there is no account,
no cloud and no usage cap.

- **Any phone.** No root, no special button, no OEM feature. Android 8.0 or newer. Works on its own; gets more useful when the
  other Cosmos apps are installed (see [Cosmos Link](spec/cosmos-link-v1.md)).
- **Quiet by default.** Engram prepares; it does not interrupt. It has no streaks or badges, and batches low-priority things for
  when you look. Its only notifications are reminders you set and the morning brief and night review if you turn them on. Nothing
  is posted after a screenshot: once Engram may see your photos, every screenshot is kept, from any screenshot folder, and it never
  offers to delete one.
- **Yours.** The database and files are encrypted with keys derived from a master key that is in memory only while Engram is unlocked (see the threat model for what a rooted phone can still do). Forgetting an item removes it from the log,
  files, graph, search indexes and caches. You can export everything, encrypted, and restore it into a new memory with your 17 backup words (a restore
  switches every capture source off, and a forget does not reach an export you made earlier).
- **Simple.** One "Start" button, then Android asks for photo access, and you are in: screenshots are kept from then on, and
  Engram offers once to bring in the last three months of them. There is no setup checklist. Your backup words wait in Settings >
  Backup, where you can see them again after your screen lock, copy them or take a screenshot.

## What it captures (share, the tiles and typed notes from the start, screenshots once photo access is allowed, the rest only when you turn it on)

Share sheet, Quick Settings tiles (Note, Record) and app shortcuts (Note, Record, Picture), screenshot folder watcher, pictures from your gallery (with a note), voice notes (transcribed on the phone), typed notes,
notifications from apps you pick, calendar, and the clipboard only when you tap "paste". Android hides the content of sensitive
notifications from listeners and Engram does not try to get around that.

## What it does with it

- an append-only event log (source, time, consent, sensitivity),
- extraction (text from images, transcripts, dates, people, places, bookings, promises like "I'll send it Friday", questions
  waiting for a reply),
- a graph of people, organisations, places and commitments, with provenance and confidence on every link, that you can correct,
- search that combines full text, meaning (vectors) and recency, in English, Hindi and Hinglish,
- a title and a one-line summary for every capture ("Flight to Delhi · Mon 9:40", "You said you'd send the deck to Riya"),
  made on the phone by rules; you can edit both,
- Home in two tabs: **For you** (replies owed, follow-ups, trips, dates found in what you saved, promises you made, each saying
  why it is there) and **Everything** (every capture by day, with filters), with one search field over both,
- one-tap actions on an item: **Add to calendar** (the calendar app's own screen), **Remind me** (later today, tomorrow, next
  week) and **Open link**,
- a **morning brief** and a **night review**: at most two notifications a day, at times you choose, worked out while Engram is open
  and never naming anything on the lock screen; with reminders, the only notifications Engram posts,
- a two-pane layout on an unfolded phone.

Screenshots of every main screen, light and dark, phone and unfolded: [docs/screens](docs/screens/README.md).

## How it differs from Nothing's Essential Space

What could be verified (links are the sources; nothing else is claimed):

- Essential Space reported a **monthly processing limit** ("You reached your monthly processing limit") on the Phone (3a) series
  when it launched in 2025 ([Android Authority](https://www.androidauthority.com/nothing-essential-space-monthly-limit-3542042),
  [Beebom](https://beebom.com/nothing-adds-monthly-limit-to-essential-space)). Engram has no cap: it is all on the phone.
- It is built around the **Essential Key**, a hardware button introduced with that phone series, and cloud storage/sync was added
  in 2026 for supported Nothing and CMF phones on Google's cloud infrastructure
  ([Android Authority](https://www.androidauthority.com/nothing-essential-space-cloud-storage-3661173/)). Engram saves from the
  share sheet, a Quick Settings tile, screenshots and more on any Android phone, and has no cloud.
- Where Essential Space's AI processing happens is not documented in what was found; Engram does not need the question answered:
  it has no network permission and CI fails if one is added.

## Status

Released as signed APKs on [GitHub Releases](https://github.com/namanwtf/engram/releases). Everything below is tested on the JVM
and, where it needs Android, by instrumented tests on the CI emulators (API 29 and 34); none of it has been tried on a real phone yet.

| Area | Release |
| --- | --- |
| Encrypted store (SQLCipher, Keystore, recovery words), typed notes, share sheet, tile and screenshots, understanding by rules, search, cards, forget, Cosmos Link v1 | 0.1.0 |
| Simpler app: one-screen first run, Home with For you and Everything, titles and summaries, reminders; notifications, calendar and voice notes as sources, text read from pictures, model import; encrypted export and restore ([format](docs/export-format.md)) | 0.2.0 |
| AI from Atom, off by default ([protocol](spec/cosmos-link-v1-ai.md)); Atom does not offer the AI role yet, so only Open in Atom works end to end | 0.3.0 |
| Setup and source health; automatic encrypted backup to a folder; calls and places (off by default, kept out of Cosmos Link and the AI); Day page; what matters to you; people and open loops; screenshots with previews, and clearing old ones only on your tap; morning brief and night review | 0.4.0 |
| A calmer look in the HyperOS style (miuix): Home with one counting sentence, rows with a circle to tick and Undo, a grid of everything, calm item, Day, search, brief, Settings, people and restore pages | 0.5.0 |
| The last older screens in the calm look: naming a place, source explanations, the reply draft, card confirmations and the page where another app asks for access | 0.5.1 |
| Pages keep clear of the status bar; screenshots of Engram allowed unless you turn hiding on | 0.5.2 |
| One capture pill, widget and screenshot offer; fewer pages; Atom's on-device AI for titles, summaries and to-dos, with every answer checked; one AI and reading page; every model file pinned | 0.6.0 |
| Codes, PINs, CVVs and passwords in a message about a secret kept out of titles, to-dos, cards and lists, in Hindi or English digits; an address's PIN code no longer makes it sensitive | 0.6.1 |

See [docs/decisions.md](docs/decisions.md), [docs/threat-model.md](docs/threat-model.md) (the design the code is held to) and
[docs/architecture.md](docs/architecture.md). Builds are made on GitHub Actions only.

## Install

Releases are on the GitHub Releases page and work with Obtainium. A release is signed with the project key; its certificate
SHA-256 is in the release notes. Until the signing key was configured, only a clearly labelled debug test build was published.

Each release has three APKs, all signed the same way and listed in `SHA256SUMS.txt`: `engram-<version>-arm64-v8a.apk` for
almost every phone made since 2017 (the smallest download), `engram-<version>-armeabi-v7a.apk` for older 32-bit phones, and
`engram-<version>.apk`, which runs on both. In Obtainium, set the APK filter to `arm64-v8a` to get the smaller one; without a
filter it asks which to install. A fourth, `engram-<version>-x86_64.apk`, is for x86_64 emulators only (other apps' end-to-end
tests), never for a phone.

## Models (optional)

Speech, OCR and the sentence-embedding model are optional files (see [docs/models.md](docs/models.md)). Engram checks each
file's SHA-256 before it will use it. Without them, typed notes, share, search (full text + built-in lexical vectors) and the
cards all still work.

## Licence

GPL-3.0-or-later. Third-party licences are listed in [docs/licenses.md](docs/licenses.md).
