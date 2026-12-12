# What similar apps do (research, December 2026)

Desk research from published reviews, Nothing's support pages and news coverage. None of these apps was used hands-on. Treat
details as "reported", not verified; sources disagree in places and are noted.

## Nothing Essential Space (with Essential Search and Essential Memory)

**Capture is one gesture.** A hardware Essential Key on Nothing phones (3a series and later):
- press → screenshot saved to Essential Space (reports differ on short vs single press);
- press and hold → screenshot plus a voice note while held; release sends both "for processing";
- a quick "Capture Card" lets you type a note with the capture;
- camera capture of the real world, "Flip to Record" for meetings (phone face down → recording with transcript and summary);
- double press opens the app.
It depends on the physical key, so older Nothing phones without it do not get it.

**Two places.** Since March 2026 the app has two tabs:
- **For You** opens first: what needs you — upcoming events, active tasks, reminders.
- **Library**: everything saved.
Semantic search arrived in the same update (it was missing for a long time and reviewers asked for it). "Related captures"
(January 2026) and "Smart Collections" (2026) group related things automatically.

**What it does to each capture.** A title, a short summary, bullet points, to-dos/action items, reminders and events with date
and time; events and to-dos sync to Google Calendar (accounts chosen by the user). All of it is **editable** ("Editable
Memories": titles, summaries, action items). Recorder summaries can be shared as image, PDF or Markdown. "Essential Memory"
(announced late 2025) adds context so a natural question finds an old capture ("the poster I saved a few weeks ago").
Read-only MCP access lets other AI apps search it (2026).

**Privacy and limits (as reported).**
- Full features need a **Nothing account**; AI analysis runs only when signed in. Basic capture works without it.
- Speech-to-text is on the device; for the rest Nothing has not said clearly what runs in the cloud (users noticed).
- Optional cloud backup through Google's cloud (April 2026).
- A **monthly processing limit** found in a teardown, not announced at launch, upset early users.

**What reviewers liked:** one obvious way in (press the key), nothing to organise by hand, "For You" gives a reason to open
it, good transcription. **What they didn't:** key placement, reminders not always reliable, beta feel, unclear cloud use,
the hidden limit.

## Google Pixel Screenshots

Screenshots only. Collections as a row of folders at the top, a "+" to make one; reminders from a screenshot's bell icon with
presets (later today, tomorrow, next week); AI search. Complaints: it could not sort into collections by itself and did not
learn; search reads only the generated text, not user notes; screenshots it could not process never show up; a persistent
"adding to Screenshots" notification; automatic processing throttled to about 15 a day.

## Samsung (One UI 9.5, leaked) and Now Brief

A "Memory" app in leaks: screenshots, voice notes, links and text in one searchable archive, AI titles, summaries, tags and
collections, adding through the share sheet. Now Brief is a daily summary; Now Nudge suggests actions from what is on screen.

## Microsoft Recall (lesson in trust)

Launched always-on and opt-out; backlash forced a redesign: opt-in, Windows Hello required to turn it on and to view, data
decrypted just in time after authentication, processed locally, filters for sensitive content, removable.

## What this means for Engram

1. **One obvious way in, everywhere.** Any phone has no Essential Key, so the equivalents are: share to Engram, the Quick
   Settings tile, the screenshot watcher, the capture button in the app. Each must save in one tap with an optional note or
   voice, and show "Saved" in under a second.
2. **Two places, like the best of them:** *For you* (what needs you, each with its reason) and *Everything* (newest first,
   by day). Search on top of both.
3. **Every capture gets a title and a one-line summary** (rules first, on the phone), so a card reads like a sentence, not
   raw text. Titles, summaries and actions are editable.
4. **One-tap actions** on what was found: add to calendar (the system's insert screen, no permission), remind me (later
   today / tomorrow / next week), reply, open the link. Never act without the tap.
5. **Group related things** (a trip, a person, a booking and its follow-ups) — later, from the graph Engram already keeps.
6. **Where Engram wins, said plainly in the app:** no account, nothing leaves the phone, no processing limit, works on any
   Android phone, forget really deletes. Keep it out of the way; the app must feel as light as theirs.
7. **Avoid their mistakes:** no persistent notifications, no hidden limits, no vague "AI" claims; say exactly what runs where.

## What 0.2.0 took from this, and what waits

Taken in 0.2.0 (D100–D104): points 1–4, 6 and 7. One screen to start, *For you* and *Everything* with search over both, a
title and a one-line summary for every capture made by rules on the phone and editable, and the one-tap actions (add to
calendar, remind me, open the link). The only notification is a reminder the person set themselves.

Left for later: point 5, **collections**. Grouping a trip, a person or a booking with its follow-ups needs rules over the graph
Engram already keeps, and a way to undo a wrong grouping. That is a separate piece of work with its own decision; 0.2.0 does
not group anything by itself.
