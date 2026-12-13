# Engram

Private, encrypted, on-device memory for Android. Part of the Cosmos suite (with Atom, Orbit, Kaon and Valence).

> **Status: early.** This README describes what Engram is built to be. The "Status" table below says what exists in the repository today;
> everything else is planned and is marked as such in the docs.

Engram keeps what you choose to keep, and what you let it see, in one encrypted place on your phone, finds it again, and turns it
into a short list of useful next steps. It has **no network permission** (CI fails the build if one appears): there is no account,
no cloud and no usage cap.

- **Any phone.** No root, no special button, no OEM feature. Android 8.0 or newer. Works on its own; gets more useful when the
  other Cosmos apps are installed (see [Cosmos Link](spec/cosmos-link-v1.md)).
- **Quiet by default.** Engram prepares; it does not interrupt. It posts no notification to show activity, has no streaks or
  badges, and batches low-priority things for when you look.
- **Yours.** The database and files are encrypted with keys derived from a master key that is in memory only while Engram is unlocked (see the threat model for what a rooted phone can still do). Forgetting an item removes it from the log,
  files, graph, search indexes and caches. You can export everything, encrypted, and restore it into a new memory with your 17 backup words (a restore
  switches every capture source off, and a forget does not reach an export you made earlier).
- **Simple.** One "Start" button and you are in. Your backup words wait in Settings > Backup, where you can see them again after
  your screen lock, copy them or take a screenshot.

## What it captures (each source is off until you turn it on)

Share sheet, Quick Settings tile, screenshot folder watcher, pictures from your gallery (with a note), voice notes (transcribed on the phone), typed notes,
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

| Area | State |
| --- | --- |
| Repository, CI (build, tests, lint, manifest check that forbids network access, guards), Cosmos Link spec | in the repository |
| Crypto formats, encrypted store schema, event log, search, graph, cards, forget (JVM-tested) | being merged in small pull requests |
| Simpler app (0.2.0, unreleased): one-screen first run, backup words in Settings, Home with For you and Everything, titles and summaries, reminders, screenshot switch; JVM-tested and drawn as JVM screenshots, not yet tried on a phone | in the repository |
| Encrypted export and restore with the backup words ([format](docs/export-format.md)): format, streaming export, read-back check and restore JVM-tested; the screens (Settings > Backup, first run) are built and not yet tried on a phone | in the repository |
| Automatic encrypted backup into a picked folder (D130 to D139): a nightly snapshot of the locked vault's ciphertext (no key) and "Back up now" exports; writing, read-back check, the allowlist, an unlock during the copy, rotation, recovery after a killed run, forget and restore with the words, the daily schedule and its back-off, and the change of master key that new words make (with a crash at every step) JVM-tested; instrumented tests on SQLCipher written (they run on the CI emulator); the job, the folder picker and the Backup page are built and not yet tried on a phone | in the repository |
| AI from Atom (off by default; Ask, Draft reply, Summarize, Open in Atom; [protocol](spec/cosmos-link-v1-ai.md)): client JVM-tested; Atom does not offer the AI role yet, so only Open in Atom works end to end | in the repository |
| Android vault, SQLCipher, capture sources, screens, Cosmos Link provider, release workflow | planned, in order |

See [docs/decisions.md](docs/decisions.md), [docs/threat-model.md](docs/threat-model.md) (the design the code is held to) and
[docs/architecture.md](docs/architecture.md). Builds are made on GitHub Actions only.

## Install

Releases are on the GitHub Releases page and work with Obtainium. A release is signed with the project key; its certificate
SHA-256 is in the release notes. Until the signing key was configured, only a clearly labelled debug test build was published.

## Models (optional)

Speech, OCR and the sentence-embedding model are optional files (see [docs/models.md](docs/models.md)). Engram checks each
file's SHA-256 before it will use it. Without them, typed notes, share, search (full text + built-in lexical vectors) and the
cards all still work.

## Licence

GPL-3.0-or-later. Third-party licences are listed in [docs/licenses.md](docs/licenses.md).
