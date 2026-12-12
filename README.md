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
  files, graph, search indexes and caches. You can export everything, encrypted, and restore it into a new memory with a 17-word recovery phrase (a restore
  switches every capture source off, and a forget does not reach an export you made earlier).

## What it captures (each source is off until you turn it on)

Share sheet, Quick Settings tile, screenshot folder watcher, camera/photo, voice notes (transcribed on the phone), typed notes,
notifications from apps you pick, calendar, and the clipboard only when you tap "paste". Android hides the content of sensitive
notifications from listeners and Engram does not try to get around that.

## What it does with it

- an append-only event log (source, time, consent, sensitivity),
- extraction (text from images, transcripts, dates, people, places, bookings, promises like "I'll send it Friday", questions
  waiting for a reply),
- a graph of people, organisations, places and commitments, with provenance and confidence on every link, that you can correct,
- search that combines full text, meaning (vectors) and recency, in English, Hindi and Hinglish,
- three kinds of cards on Home, each saying why it is there: **reply owed**, **follow up**, **travel**.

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
| Encrypted export and restore with the recovery phrase ([format](docs/export-format.md)): format, streaming export, read-back check and restore JVM-tested; the screens (Privacy, first run) are built and not yet tried on a phone | in the repository |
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
