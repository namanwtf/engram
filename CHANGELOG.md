# Changelog

## 0.8.0 — 2026-12-31

- Engram now looks ahead and gets your reminders ready. When something is coming up — a trip, a booking, something on your
  calendar — Engram quietly works it out on your phone and shows it as a private reminder. Tap it and Atom, your AI on this phone,
  gets it ready for the moment: a short brief of what's coming, or a note you could send, with the reason it suggests it. The
  work-out is a quick pass when you unlock, nothing grinding in the background, and Engram still has no internet permission.
- Record a meeting and Engram turns it into notes. It transcribes the recording on your phone and writes a short summary with the
  to-dos it heard, so you come away with what was decided instead of a wall of text.
- Your notes can link to each other now. Link one note to another from the note screen, and each note shows what links back to it,
  so a person, a trip or a project gathers its related notes together.
- See those links as a map. A new graph view draws your linked notes as a web you can open and explore; tap a dot to jump to that
  note.
- Home looks at today. It now shows today's calendar events and flags the to-dos that are due today or overdue, all read from this
  phone when the screen opens — still nothing running in the background.
- For Atom and developers: two new read-only feeds Atom can ask for — what's coming up (`memory.upcoming`) and your regular
  routines worked out by plain counting (`memory.patterns`) — and Engram now reads waiting pictures with Atom in the background
  too. Codes, passwords, card numbers, and your calls and places never leave this phone, as before.

## 0.7.3 — 2026-12-26

- Reading text in pictures now works the moment you install Engram — nothing to download, no links, no setup. The English reader
  is built into the app and switched on the first time you open it, so a screenshot or photo gives up its text straight away. For
  other scripts you can still import a reader, and when you use Atom's AI it can read pictures too.
- Turning voice notes into text works out of the box the same way. Engram carries a compact speech model (Whisper tiny) inside
  the app and sets it up on first run, so your recordings are transcribed on this phone with nothing to install. A larger, more
  accurate model stays an optional import for bigger phones.
- Because these models travel inside the app, the download is larger than before — the price of needing no setup. Engram still
  has no internet permission and never downloads anything itself; everything runs on your phone.

## 0.7.2 — 2026-12-26

- Engram now works with Atom out of the box. It had been refusing to use Atom — “This copy of Engram cannot check Atom’s
  signature, so it will not use Atom” — whenever a build was made without Atom’s certificate fingerprint set by hand, so your
  notes sat waiting and none were summarised. Engram now carries Atom’s fingerprint itself, so once you update, Atom reads your
  waiting notes and writes their short summaries and to-dos. The strict check that it really is Atom — its app ID and its
  signature — is unchanged; nothing is trusted more loosely.
- A new Home screen greets you with a few useful cards: the people you’ve not noted in a while, your open to-dos, what you just
  saved, and a memory from this day in an earlier year. Tap a card to jump in. A bottom bar switches between Home, your notes,
  people and adding something. It is all read from this phone when the screen opens — nothing runs in the background, so it sits
  light on the battery.
- The bars are now translucent “glass,” the same frosted look as Atom: what you scroll shows softly through the bottom bar. On a
  recent phone it is a real blur of what is behind; it turns itself off in battery saver, and on older phones it is a plain
  translucent tint instead — either way nothing extra runs in the background. A new Settings ▸ More ▸ Appearance switch,
  “Translucent bars,” lets you turn the blur off by hand.
- Atom can now save a chat with you as a note of its own, with what it decided, what it learned about how you like things done,
  and what is left to do. Those to-dos, and any Atom adds on its own, join your TASKS next to yours, and Atom can read and tick
  off your to-dos (never sensitive ones). Forgetting the note forgets them all. Codes, passwords and card numbers are never kept.
- Places is gone. Engram no longer reads your location or asks for any location permission. It was draining the battery for too
  little in return, so the feature was removed; every other source stays. Notes you already had are untouched.
- For developers: each release also has `engram-<version>-x86_64.apk`, for x86_64 emulators (other Cosmos apps' end-to-end tests).
  It is not for a phone; the phone downloads stay exactly as they were.

## 0.7.1 — 2026-12-23
- Atom can now tell Engram what it learns about you, one short line at a time, and read back the few lines you let apps know
  (your profile). A newer line replaces an older one without deleting it; a guess waits until you confirm it or it comes up on
  three different days; codes, passwords, card, bank and identity numbers are never kept; health, money and other sensitive
  lines never leave Engram. It is all in your encrypted backup. The page to see and correct these lines comes next.
- A smaller download: each release now has an APK for 64-bit phones (about 15 MB, almost every phone since 2017) and one for
  older 32-bit phones (about 13 MB), next to the APK that runs on both (about 25 MB). In Obtainium, set the APK filter to
  `arm64-v8a` to get the small one.

## 0.7.0 — 2026-12-22

- Atom uses less battery with Engram: when it asks Engram for something Engram does not offer yet, Engram now says so in the way
  Atom understands, so Atom waits hours before it asks again instead of asking on every save.
- For developers: the contract between Engram and Atom for step 6 is written down
  ([spec/cosmos-link-v1-memory.md](spec/cosmos-link-v1-memory.md)). Nothing in the app changes yet.
- You can take screenshots of every Engram screen, including an app asking to use your memory. Your backup words are the
  one thing that can never be captured: the screen is blocked from the moment they are being opened. Copied words are cleared
  from the clipboard after about a minute. "Hide Engram in screenshots" still blanks everything if you turn it on.
- Engram speaks more plainly. Words like "capture", "vault", "transcript" and "model" are gone: you see notes, your memory,
  what was said, and Atom's AI on this phone. Empty lists say what to do next.
- When you say no to Android's question for access, Engram now shows a small card that says what stays off, with Try again,
  instead of a message that went away.
- Settings is shorter: What Engram keeps, Backup, Lock and security, Forget and More. Apps and AIs, the activity log, AI and
  reading, Calls and places, old pictures and recordings, Keep Engram running and About are under More. When an app waits for
  your answer, Apps and AIs shows at the top.

- Places uses much less battery. Engram now takes the location other apps asked for at most once every 5 minutes, and "Use
  GPS now and then" no longer keeps the GPS on a schedule all day: it asks for one fix when you open Engram and its last location
  is old or rough, or when another app got only a rough one, at most every 30 minutes and 12 times a day, and the GPS stops after a
  minute, fix or not. On Android 11 and older it asks once an hour instead of every 15 minutes.

- A note's page now shows what kind of thing it is. A call shows who, which way, when and how long, and a missed call is
  marked. A stay shows the place, when, how long, and how many times you have been there. A screenshot's picture is shorter, so
  its title and facts are on screen; tap it to see all of it. Web addresses in a screenshot's text can be opened from the
  page (not for sensitive notes). A saved link is a card with its site and title; tap it to open the page.
  A sensitive note no longer offers to open a web address read from its screenshot, as "Open where it came from" or otherwise;
  you can still read it in the text read from the picture.

- A note's page now ends with "Appears in": the people, places, organisations and projects it mentions, each with how many of
  your notes it is in. Tap one to search for it. Under it, "Related notes" lists the newest notes that share one of them, and
  what they share; tap one to open it. Sensitive notes are never shown as a related note.

- A note's page now starts with its facts, as a short table: who, when, where, amounts, a booking reference, its topic, where it
  came from and when it was saved, whichever the note has, with what matters for its type first. Your own summary is shown as
  yours and comes before Atom's; Atom's summary says it is Atom's. What was captured says whose words it is ("You wrote",
  "Riya wrote", "What was shared", "Transcript, made on this phone").

- Settings, Sources has a new part, "Originals over time". It shows how much space Engram would free by letting go of old
  originals (pictures, recordings) once their notes are done and checked: after 3 months, or the oldest first past 2 GB. The
  note, its words and a small preview would stay, and pinned notes and anything still due would keep theirs. This is a trial run
  only: nothing is deleted yet.

- A note now remembers where it came from: the web page you shared or that your screenshot shows, the file you shared, the
  calendar event, or at least the app and when. "Open where it came from" on the note's page opens it there. If a file or an
  event is no longer on this phone, the note says so and still holds what was in it; for a web page, Engram can't check from
  here (it has no internet). Forgetting the note also gives back Engram's access to a file you shared. The notes you already
  have get theirs after the next unlock. Backups keep it; an older Engram cannot restore them.

- Every note now says what it is (Screenshot, Photo, Video, Voice note, Link, Document, Message, Event, Note, Journal and others),
  worked out from how it came in, including the notes you already have. Tap it on the note's page to pick another, such as
  Learned, Highlight, Skill, Code or AI chat; Engram keeps your choice. Backups keep the types; an older Engram cannot restore them.

- Engram now asks to name a place only once it has been a regular stop for more than a week, and asks only once: a question left
  unanswered that day is not asked again. "Hotel" joins the quick names, and "Work" is now "Office".

- Settings, Forget can now forget everything kept between two days you pick, after saying how many things that is. "Privacy and
  lock" is now "Lock and security", with the lock's timing on the same page. While the count for new days is being made, the
  forget button waits for it, so the number you confirm is always the one for the days shown. A new About page shows the version, the licence
  (GPL-3.0) and the source code, opened in your browser, and the open-source parts inside Engram.

- Settings, Sources now shows everything Engram keeps in one place: what the phone stopped, with the tap that fixes it, every
  source's switch, the screenshots still waiting for their text (the Screenshots page is folded in), and "Keep Engram running".
  A new page, Apps and AIs, shows every app you allowed and how much it read, with one tap to cut its access off, next to Atom's
  AI switches and the newest reads; Privacy and lock keeps the lock and the screenshot switch. Forgetting a note from its full
  page now goes straight back to Memory.

- Inside, the engines of the briefs, What matters, the open loops and the person pages are removed; nothing you see changes. A
  backup from any earlier version still restores, and forgetting still removes what they kept.
- Engram opens on Memory: one search field with "Ask Atom" under it, your pinned notes, then the newest, and Settings behind the
  gear. At most one suggestion sits on top: a source that stopped, saving your backup words, or naming a place you stay at. Home
  and For you, the morning brief and night review, What matters to me, the Extras page and "Remind me" are gone (Atom keeps
  reminders), so Engram never posts a notification and no longer asks to. What the briefs and reminders left on the phone, their
  sealed summary and its key, alarms and settings, is deleted once. Other apps you allowed still see Engram's cards as before.
- A tapped note opens on its own page with its text, its links, and Pin, Share, Ask Atom about this and Forget; "All details"
  opens the full page with its to-dos, voice, edit and privacy. Backups now keep which notes you pinned; an older Engram cannot
  restore them.
- Every screenshot you take is kept as soon as Engram may see your photos, from any screenshot folder on the phone (Samsung,
  Xiaomi, Pixel, Honor and others), not only one named "Screenshots". Nothing is posted after a screenshot: the "Screenshot kept"
  notification is gone. Engram no longer offers to delete old screenshots: the review, its Home suggestion, the night review's
  line and "Keep this image" are gone. If you switched screenshots off, they stay off.
- Setting up is one step: tap Start and allow photo access, and your screenshots are kept from then on. Engram then offers, once,
  to bring in the screenshots of the last three months that are already on the phone. The "Set up Engram" checklist and its Home
  card are gone; what keeps Engram running in the background opens from Memory only when the phone stopped it. Backup words are
  offered on Memory from the next day, and are always in Settings, Backup. Restore from a backup is still on the first screen.
- With Atom's AI on, Atom now writes every capture's title, summary and to-dos from the whole note; Engram's own rules no longer
  write them. Until Atom has, a capture shows its own title or its first line, and no summary or to-dos. What Atom wrote is found
  by search, and apps you allowed over Cosmos Link see it next to the capture. A new switch, "Let Atom use a cloud model", off
  until you turn it on, lets Atom answer with its cloud model; a summary written there says so. Sensitive captures, calls and
  places are never sent.
- Opening Engram no longer asks for your fingerprint or PIN, also on a phone where Engram is already installed: after this
  update it opens without asking until you turn on "Ask to unlock Engram" in Lock and security. Your memory is still encrypted.
  Showing your backup words still asks, and so does letting another app read your memory or letting Atom use online AI, unless
  Engram asked when it was opened this time.

## 0.6.1

Privacy fixes since 0.6.0. When a capture is about a secret, its one-time code, PIN, CVV or password, in Hindi or English digits,
no longer shows in a title, a summary line, a to-do, a card, an open loop, the brief, or a list's line or Engram's own search
line; the capture's own page still shows it. An address's PIN code no longer makes a capture sensitive. Still shown: a password with no digit
in it, and a PIN written in pairs or as a small "pin" with three digits. Nothing else changes.

- One-time codes, passwords and PINs written in Hindi digits, with a Hindi word glued to the code's word or to the warning ("आपकाotp
  482913", "share mat karnaहै"), or in read text that lost its spaces ("YourOTP is 482913", "पासवर्डhunter22"), are now marked
  sensitive, by the same rules on the phone as in the tests, and a PIN in Hindi digits is no longer taken for an address's postal
  code. An address's PIN code, written in Hindi or in English ("पता: मकान 12, गांधी नगर, जयपुर, पिन: 302001", "Flat 4B, MG Road,
  Bengaluru PIN code 560001"), no longer marks it sensitive and is shown as it is. In a text about a secret, the code, PIN, CVV or
  password it holds, in either kind of digit, is no longer shown in a title, a summary line, a to-do, a card, an open loop, the brief,
  a list's or a search result's line, or the screenshots to clear: a question or a promise keeps its words without it ("Riya asked: Is
  the PIN?", "Share the OTP with you"), or says "Sign-in or one-time code". To-dos saved before lose theirs in the background after
  the next unlock. The capture's own page still shows it. A password noted as "Pwd: …", the way a phone keyboard types it, counts
  too; "PWD" (Public Works Department) and "PwD" (Persons with Disabilities) do not, and neither do "Bowling pin 300 points" or
  "Dropped a pin 500 m away".

## 0.6.0

Engram works more like Essential Space and leans on Atom for its AI. Capture is one pill: "+" or the widget to write, hold to
record, and a quiet "Screenshot kept" offer after every screenshot to add a note or your voice. There are fewer pages: Home, your
captures and a calmer page for each memory, with to-dos you can tick. With "Use Atom's AI" on, and once Atom offers on-device AI
to other apps (on most phones it does not yet), Atom's on-device model (never a cloud model) writes a title, a summary and to-dos
for each capture that isn't sensitive, and everything it writes is checked before it is kept; until then Engram's own summaries
do the work. One "AI and reading" page replaces the AI and Models settings, and every reading and voice model file is
pinned to its exact size and fingerprint. Nothing here has been tried with a real Atom on a phone yet.

- Codes, bank details, card numbers and PANs written right next to Hindi words ("OTPहै 482913"), or in Hindi digits ("कोड ४८२९"),
  are now marked sensitive on the phone exactly as in the tests. A link written right after a Hindi word now opens with "Open link".
- With "Use Atom's AI" on, Atom's on-device model now writes a short title, a summary and up to five to-dos for each new or changed
  capture, while Engram is open: newest first, at most 20 each time you open Engram, and never while it is locked or in the
  background. The capture's page shows Atom's summary with "✦ Summary by Atom · on this phone", and its tile and row a small
  "✦ Atom"; your own title and summary always come first, and Engram's own summary is kept whenever Atom gives none or an answer it
  cannot read. Atom's to-dos sit with the capture's other to-dos, marked "✦ Atom"; the ones you tick off, edit or delete stay as
  you left them. Sensitive items, calls and places are never sent, a capture you mark sensitive loses what Atom wrote for it, and a
  capture is not sent again unless its words change. Settings > AI and
  reading says how many captures Atom has summarised and how many wait. Atom does not offer its AI to other apps yet, so on most
  phones today this shows "Atom isn't set up for on-device AI" and Engram's own summaries do the work.
- Atom's summaries are checked more carefully for hidden links and passwords, including ones disguised with look-alike letters or
  invisible characters, and in addresses written in any script. File names such as "report.pdf", units such as "500µg" and words
  such as "Data:" or "File:" no longer make Engram discard Atom's summary; "Dr.Sharma" written without a space still does, since
  it cannot be told from a web address, and Engram's own summary is shown instead.
- One Settings page, "AI and reading", replaces the AI part of Privacy and the Models page. It says whether Engram is using Atom's
  on-device AI, Atom isn't set up for on-device AI, or Atom isn't installed, and has one switch, "Use Atom's AI", on by default.
  Engram now asks Atom only for its on-device model, never a cloud model: the cloud choice, "My company allows work material in
  cloud AI" and the "Work question" chip are gone. Your messages and notifications may now go to Atom's on-device model when you
  tap Ask, Draft or Summarize; sensitive items, calls and places never go. If you had switched AI off, it stays off. Without Atom,
  Ask and the Atom buttons on cards are not shown. Text in pictures and voice notes are still read by Engram on this phone: the
  page says whether each works, and "Reading files" opens the import that used to be the Models page.
- Reading files (Settings > AI and reading) now shows, for each reading and speech model file, its page at a fixed revision of its publisher's
  repository, so the file you download is exactly the one Engram expects. The OCR candidates are new: PP-OCRv5 recognizers for
  English and Devanagari, with their PP-OCRv5 character lists. A new manual workflow (Actions > Models) downloads the files,
  measures them, checks them against their publishers and runs them on an emulator on made-up screenshots and sounds.
- Every reading and voice model file is now pinned: import the file the page links to and Engram checks it by its exact size and
  SHA-256, with nothing to type; any other file is refused. On the emulator, the text readers read every word of an English, a
  Hinglish and a Hindi screenshot, and both voice models ran to the end.
- A home-screen widget with Note and Record: one tap opens the capture pill, as the app shortcuts do. It shows nothing from your
  memory, so it works while Engram is locked, and it does nothing between taps. Settings > Sources has a "Home screen widget" row
  that places it (or says how).
- Fewer pages, as in Essential Space: the Day page, the person pages and the Open loops page are gone. A person's name on a capture
  searches for them. Under "Why Engram noticed this", ⋯ next to a person offers "About someone else", "This is not a person" and
  "Forget this person". The brief's day line opens Captures, and "N more in Tasks" opens For you. Tasks on Home now also lists missed calls
  you have not returned ("Call back Mom") and questions you asked someone ("You asked Arjun: …"); tap the circle to mark one done,
  with Undo. "Forget this person" says how many captures its switch would forget. Calls and places stay, with
  their own pages and the "Name this place?" card on Home. What others owe you still shows on each capture, under Why.
- After a screenshot, a silent notification says "Screenshot kept" for 20 seconds, with "Add a note" and "Add voice". What you add
  joins that screenshot: your words become its note, your voice note plays on its page and its transcript becomes its text. The
  lock screen shows only "Screenshot kept". Switch it off in Settings > Screenshots, "Offer a note after a screenshot".
- "Add a note" or "Add voice" while a pill is already open keeps what you wrote or recorded in it first, for the screenshot it was
  for (or as a note of its own), then opens a fresh pill for the new screenshot. The screenshot's picture in the pill comes back as
  soon as you unlock.
- The Everything tab is now Captures. Tiles at the top count your Screenshots, Pictures, Voice, Notes and Shared captures, with the
  newest picture on each. Tap one to see only those; tap it again to see everything. Notifications are under Shared, and the
  People filter is gone. A day's name no longer opens the Day page.
- "+" opens a capture pill at the bottom of the screen, as in Essential Space: type a note, tap the microphone to record, or tap
  "Picture" above it to add one from your gallery, then ✓. The same pill opens from the Quick Settings tile, on the lock screen too.
- Press and hold "+" (or the microphone in the pill) to record a voice note; let go to save it. Tapping the microphone still starts
  and stops a recording, and that is what TalkBack does. The first time, Engram explains the microphone before Android asks.
- A second Quick Settings tile, "Engram record", starts a voice note at once.
- Long-press Engram's icon for Note, Record and Picture shortcuts.
- A capture's Summary says what it holds, in up to three lines: a booking ("Flight 6E 2134, Bengaluru to Delhi, Mon 14 Dec 9:40.
  Booking code ABX12K."), what is due ("₹1,240 due by Fri 18 Dec."), a code and until when it is valid, a question someone asked
  you. Otherwise its first lines. In Hindi when the capture is in Hindi. Older captures get the new lines a few at a time after you
  unlock.
- New captures get to-dos from what they say: pay a bill by its date, renew before it expires, submit by the last date, use a
  coupon before it runs out, web check-in two days before a flight, leave half an hour before an appointment that names a place.
  English, Hindi and Hinglish ("18 dec tak bill bharna hai"). Not from a quoted reply or a forwarded message, and not on calls and
  places. At most five on a capture. A code is a to-do only when it is valid until a day, not a time of day. Your own words, ticks
  and deletions are kept when Engram reads the text again; deleting one keeps the date on the capture. These to-dos are tasks on Home
  and on the capture only: they make no follow-up card and no open loop, so nothing of them reaches apps linked with Cosmos Link.
- A capture with a one-time, login or security code is marked sensitive and gets no to-do, no title or line with the code, when the
  code has one of these near it: OTP, one-time password or code, verification code, security code or PIN, login, sign-in, auth,
  authentication, access or 2FA code, password, passcode, "do not share it" (or give, tell, send, forward; this, the code, your
  OTP), "don't share", "never share", ओटीपी, पासवर्ड, "शेयर न करें", "share mat karo"; or it says "use 482910 to sign in",
  "482910 is your code" or "4829 is the code to log in". A PIN or password given ("Your PIN is 4821", "Card PIN: 4821",
  "PIN: 482913", "Set the PIN to 482913", "Password: Hunter22", "Wifi password: HOME2026guest", "the password for the router is
  ZX81Q7") and a PIN that is yours or a card's ("ATM PIN", "UPI PIN", "debit card PIN", "phone PIN") count too.
  Codes written in groups ("482-913", "123 456") count, and in a short message the words may be on another line. A year is not a
  code, a shop's coupon that says "don't share this code" or "your code is SAVE20" is still a coupon, and "security", "login" or
  "verify" next to an ordinary number (a flat, an order, a form) no longer hide anything but a line with the number right after the
  word. The word PIN still marks a capture sensitive, but an address's PIN code does not: "PIN code" with six digits, or six digits
  after PIN on a line with an address word or a house number ("Delivery to 12 MG Road, Bengaluru PIN 560001", "Ship to Flat 4,
  Mumbai - PIN 400069") that names no bank and no phone, locker, door, wifi or other thing with a PIN ("State Bank PIN 482913" and
  "Gym locker - PIN 482913" are PINs). A code with none of these
  words near it, or of letters only, is not caught.
- A to-do due on a day with no time says "By Fri, 18 Dec" on Home and the day alone on the capture, not "00:00", and is not overdue
  until that day is over.
- "Your bill was due on 2 Dec" or "Rent was due on 5 Sep", read later, is this year's day gone, not next year's: it makes no to-do
  and does not name the capture.
- A due date more than 300 days ahead makes a to-do only when its year is written ("by 20 Nov 2027").
- "on 20 Dec last year" is last year's 20 December.
- A title made from the words around a date shows bold words plain ("Launch at Toit", not "Launch on at **Toit**"), keeps its
  commas ("Doctor, bring reports") and leaves no gap where the date was ("expires, change it").
- A promise you confirmed keeps its follow-up after a restore, and after an edit that moves it in the text.
- A promise you put in your own words is no longer shown twice after a restore (yours and the original words).
- "Last date 20 Dec" is read as this year's 20 December, not last year's.
- For you reads like Essential Space, top to bottom:
  - A headline that counts your tasks and events.
  - One suggestion at a time: a source that stopped, your backup words, finishing setup, or old screenshots to review.
  - Events as wide cards with the screenshot or picture they came from on the right half.
  - Tasks in one card: the first five, then "N more". Each task starts with a capital letter.
  - Your eight newest captures, with "See all".
- Long-press an event card for Add to calendar, Dismiss and why it is shown.
- "N old screenshots you may not need" shows a few of them and opens the review. Nothing is removed until you choose.
- "See all" under the captures always opens every capture, also after you picked a tile such as Screenshots on the Captures tab.
- "Not now" on a card of Home never hides it for longer than it said, even when the phone's clock is moved back.
- The date row and its buttons are gone from the top of Home. "Lock Engram now" is in Settings, Privacy and lock.
- A memory's page reads more like Essential Space: the picture, the title and its pills, then a Summary card, your To-dos, your
  note (or the text, or the voice note), one row of buttons that apply (Add to calendar, Remind me, Open link), and, folded away,
  Text from image and Why Engram noticed this. Share, Edit, Open in Atom, Keep this image and Forget this are in the ⋮ menu at the
  top; Forget still asks first.
- To-dos on every memory except calls and places, which stay out of your tasks as they stay out of Link and the AI: tap the circle
  to tick one off (with Undo), tap its words to change them, and use ⋯ to set a reminder or delete it. "+ Add a to-do" writes your
  own; it shows on Home with your other promises, stays when Engram reads the text again, is forgotten with the memory and comes
  back from a backup. What someone else said they would do is now under Why Engram noticed this.
- On Home, a to-do you wrote yourself says "Added <day>" under it instead of "You said it <day>" (or "By <time>" when it has one).
- Backups and exports made by this version can only be restored by this version or a later one: an older Engram says the file
  was made by a newer Engram (it would otherwise call a backup with your own to-dos damaged). Older backups restore as before.
- "Text from image" no longer talks about the reading models; when this phone cannot read pictures and nothing was read, it is not
  shown.
- Settings is shorter: nine rows instead of thirteen, in the groups Capture, AI and Safety, under Engram's monogram.
  - "Privacy and lock" has Lock Engram now, the lock's settings, Other apps (once an app has asked) and the Activity log.
  - A new Extras page has the morning brief and night review, and What matters to me, one switch each. Both are off for a new
    memory. Off, an extra has no screen, alarm, notification or effect, and keeps what it knows until you forget everything.
  - If you saved the briefs' settings with one of them on, the briefs stay on. If you set something in What matters or tapped
    "Not important" or "More like this", it stays on. Otherwise they are off after the update. The activity log says which and why.
  - A brief's notification tapped while the briefs are off opens Home.
  - Restoring an export of a memory that used What matters turns it back on. The activity log says so.
  - The activity log no longer writes "Allowed" under a change of a setting.
- After Forget everything, screenshots of Engram are allowed again, as for a new install. Before, the new memory hid them.
- The memory moves to schema 10: room for the summaries Atom makes on the phone (kept in the memory and its backups, never in an
  export), and each to-do says whether Engram's rules found it or you wrote or edited it. Exports are now format 2: an older Engram
  says such a file was made by a newer Engram. Exports made by earlier versions still restore; to-dos you wrote by hand come back as
  yours.

## 0.5.2

Two fixes from using 0.5.1 on a phone: the top of every page no longer sits under the status bar, and you can take a screenshot
of Engram to share.

- Engram's pages no longer run under the phone's status bar: the date row on Home, the page titles and the back arrow sit below it
  (and below a camera cut-out), while the grey page still fills the screen. The quick note's sheet does the same.
- "Hide Engram in screenshots and recent apps" (Settings, Privacy) is now off by default, so you can take a screenshot of Engram to
  share. If you never changed it, it is now off; if you turned it on or off yourself, it stays as you set it. Turn it on to blank
  screenshots and the recent apps picture again. Typing your backup words and the screen where another app asks for access stay
  hidden from screenshots whatever it says; Settings, Backup still lets you take a screenshot while it shows your words, as before.

## 0.5.1

The last places that kept their older look in 0.5.0 now have the calm look too. What they do has not changed: the same buttons,
the same answers, the same words (only the draft's text field has a new name, "Your message").

- The card that asks you to name a place you often visit looks like the other suggestions on Home: tap Home, Work or Gym, or
  "Name this place" to type a name, or "Don't ask about this place".
- The explanations shown when you switch on a source (why Engram asks, what to do when Android refused or blocked the setting) are
  calm dialogs. When Android blocked a restricted setting, "Open App info", "Try again" and "Cancel" are three buttons, in the order
  you need them.
- The reply draft opens in a calm dialog with a soft text field, and Share, Copy and Close.
- The question before a card's action leaves Engram (such as Add to calendar) is a calm dialog with Cancel and Continue.
- The screen where another app asks for access is a calm page: the app's name, package and signing certificate in a white card,
  what it asks for in another, then Allow, Not now and Don't allow. It is protected exactly as before (hidden from screenshots,
  no taps through another window on top, the asking app named by Android). At a large font the certificate now wraps instead of
  being cut, so you always see all of it.
- Kept as they are on purpose: the dialogs that show or ask for your backup words and the one in Settings that confirms another
  app's request (hidden from screenshots), Android's date and time pickers, the menus, and Undo.

## 0.5.0

Engram has a new, calmer look: the style of Xiaomi's HyperOS (drawn with the miuix library), laid out like a quiet home of your
day. Almost every screen is redrawn, from Home to Settings and the restore pages. Switches, confirmations and the phrases you type before
forgetting work as before; the one new action is Undo after you tick something done. Engram still has no internet permission.

- A soft grey page with white cards, round corners and one blue for what you can tap first. Red is only for something that went
  wrong and for forgetting. Wallpaper colours are no longer used, so Engram looks the same on every phone.
- Home starts with one sentence that counts what is waiting, like "You have 1 reply owed, 1 thing to do and 2 things coming up",
  and then Today, Needs you and Coming up. Things to do are rows with a circle: tap the circle for "I replied" or "Done", tap the
  words to open it, and tap the three dots for "Tomorrow", "Dismiss", "Draft a reply", AI, "Not important" and why it is shown.
  Trips are wide cards with "Add to calendar" and "Dismiss" side by side; dates found in what you kept are wide cards that open it.
- New: after you tap a circle, "Marked as done" shows for a few seconds with Undo, which puts everything back as it was.
- Everything is now a grid of pictures and notes, by day. Tap a day's name to open that day.
- A bar at the bottom: your Settings on the left, For you and Everything in the middle, then Search and a big "+" to add a note, a
  voice note or a picture. Today's date, Days, Today's brief and Lock now are at the top of Home.
- "Save your backup words", "Set up Engram" and "What matters to you?" are gentle suggestions with "Not now" beside them.
- The lock screen and the first screen are calmer: a big title, one line, one blue button.
- Easier to read: every word and button passes the usual contrast check (4.5 to 1), so the blue is a little deeper in light mode
  and lighter in dark mode, and red is darker. At a large font size the bar and the buttons make room instead of cutting words.
- A thing you kept opens like a single page: its picture first, the title large, when and where it came from as small pills (tap
  the date to open that day), then one card of what you can do (Add to calendar, Remind me, Share, Edit, Open in Atom). "Why
  Engram noticed this" folds the details away, and "Forget this" sits on its own at the end.
- Adding something is a sheet with a big text field: choose Note, Voice or Picture at the top, then Save at the top right. Recording
  shows a red dot and the time, with "Discard" and "Stop and save" side by side.
- Search results are calm rows in one white card, with the day and the time of each.
- The Day page is a timeline of white cards under the hours, with small pills for the time, how long you stayed and where a meeting
  is. A missed call is red; time spent moving is a quiet line between the cards.
- The morning brief and the night review start with one sentence that counts what needs you (or says "Nothing due today"), then
  each part in its own card. "Done", "Not a loop" and "Tomorrow" are small pills under each line.
- The AI answer is a white card with Copy, Close and Save; drafts for a card open in the new dialog.
- Dialogs have the new look too: the same questions, grey buttons, blue for the way forward and red words for what deletes.
- Easier to read: "Saved" on an AI answer is grey and readable, a section heading wraps at a large font size instead of being cut,
  and a search result no longer repeats its title on the line under it (only what it adds is shown).
- Settings is a list in four groups: You, What Engram keeps, Safety and Advanced, with Set up Engram at the top and Forget in red
  at the bottom. Calls and places, Lock, Other apps and the Activity log are pages of their own now, so each page is short.
- Every Settings page has a large title that moves into the bar as you scroll, and its settings are rows in white cards: a switch
  row is one switch for TalkBack, and the longer reason behind a setting opens from "Learn more" or the small "i" beside it.
- Confirmations in Settings, on a thing you kept, on the Day page and on a person's page open as calm dialogs (at the bottom of
  the screen on a phone), with the same questions and the same phrase to type before anything is forgotten. The dialogs that show
  or ask for your backup words, and the one that confirms another app's request, stay as they were, hidden from screenshots.
- Open loops: each one is a row with a circle to tick it done, grouped under the person's initial, with the reasons and the snoozes
  behind the three dots. A person's page has their name as the title and the facts (memories, calls, last in touch) as small pills.
- Restoring from an export and typing your backup words are calm pages, like the lock screen, with one field for the 17 words.
- A few places keep their older look for now: the card that asks you to name a place you often visit, the explanations shown
  when you switch on a source, the reply draft, the question before a card's action leaves Engram (such as Add to calendar), and
  the screen where another app asks for access. Date and time pickers and menus are Android's own.

## 0.4.0

Engram now gives you a page for each day and tells you what matters twice a day: a morning brief and a night review, pages for the people in your days with what is open between you, what matters to you, old screenshots you can clear in one tap (nothing is removed without it), and encrypted backup to a folder you choose. Calls and places are optional and off by default; they stay on this phone apart from your own encrypted export and backups, and no other Cosmos app and no AI gets them. Engram still has no internet permission, and the "Remind me" reminders you set by hand work as before.

- Morning brief and night review: at most two notifications a day, at times you choose (07:30 and 21:30 to start with), each with
  its own switch in Settings > "Morning brief and night review". The morning one has today's events, what you promised for today or
  are late on, your reminders, the top three open loops, what someone promised you for today, an app that went quiet, a backup
  that is late, and screenshots that waited five days for their text. The night one has your day in one line, what you started or
  promised today so you can check it, how many old screenshots can go (with a Review button), and tomorrow's first event. With nothing due it says "Nothing due today", so silence never means you missed something.
- On the lock screen a brief only says "Your morning brief is ready", unless your phone is set to show all notification content.
  Calls and places are never in a notification, and an event your memory forgot or holds as sensitive shows only its time. You can
  choose "Counts only", and then it shows only numbers and the time of your first event.
- Engram works the briefs out while it is open and keeps only what the notification needs, sealed on the phone with its own key; it
  never opens your memory to post them. Forgetting anything deletes that and works it out again. A brief that cannot arrive in time
  (phone off until after noon) is skipped, never late. Phones that stop apps in the background may stop the briefs too: the setup
  guide says so.
- Today's brief (the sun on Home, or tap the notification): every line says why it is there, opens where it came from, and has
  Done, Not a loop, Not important or Tomorrow right there. It shows calls too, since it is Engram's own screen.

- What matters to me (Settings, and a gentle card on Home after a few days): pick the people who are important to you, write a few
  goals or themes (like "Visa application", with an end date if you want), mark the apps whose messages are work, and the people
  who are always personal. It stays on your phone, inside the locked memory.
- For you now puts first what matters to you, and every card, date and promise says why in one line: "From Asha (important to
  you)", "About your goal: Visa application", "You owe a reply since Tuesday", "Due tomorrow".
- "Not important" and "More like this" on everything in For you, with Undo. Each tap moves things a little, never much, and one
  tap never pushes a whole kind of thing down. What your taps taught, and what you took off For you, are listed in What matters to
  me ("You marked 6 things from Swiggy as not important: shown less"), each with Undo. Removing a person or a goal has Undo too.
  Forgetting something, or someone, also forgets the taps about it.
- AI from Atom: personal things are now never sent to a cloud model. With the cloud model on, only messages from apps you marked
  as work can go, and only after you confirm that your company allows work material in cloud AI. Your own notes, screenshots and
  shares, saved answers, and anything from or naming someone you marked personal stay personal. A question you type to Ask stays
  on the phone unless you mark it as a work question. Anything personal in a request keeps the whole request on the phone.
- Your encrypted export now includes what matters to you and your taps. Exports made before this still restore.
- Open loops: one screen for what you owe people (replies, your promises, missed calls not returned) and what they owe you (their
  promises, things you asked them), grouped by person, each with why it is shown and where it came from. Done, Not a loop, Snooze to
  a day, and for an owed reply "Open the app" (it only opens the app; nothing is sent). A call back or your reply closes a loop by
  itself; anything else, your promises included, asks "Probably done?" after two weeks (a week after a promise's date) and goes a week
  later unless you say it is still open. Loops are ordered by what matters to you, with the reason. Missed calls stay on this phone
  and are never used to learn what matters.
- Person pages: how often someone comes up, when you were last in touch (calls included), what is open with them both ways, and
  everything with them newest first, calls included, and a switch to mark them important to you. Move a memory to the right person with "About someone else".
- Engram now notices questions you put to someone in your own notes ("asked Riya to send the plan", "Riya se pucha", "रिया से पूछा").
- A card you dismissed or marked done stays that way when Engram reads the memory again (after an edit, a new reading of a picture
  or new rules).
- Screenshots are read within a week of being taken: the newest first, then the ones that have waited longest. When one has waited
  five days, the screenshot and the health line on Home say so ("12 screenshots have waited 5 days for their text"), with Read now.
  Screenshots that could not be read are said too, with Read again.
- Every screenshot now keeps a small preview. Older screenshots get theirs while the phone charges, or when you open the review.
- Old screenshots you may not need: after 30 days (or 60, 90, or never, in Settings > Screenshots), old screenshots with no plans,
  promises, dates ahead or important people are offered for removal on one screen, all selected. Unselect the ones to keep and
  tap once. Only the full image goes: the text, people, dates and the preview stay. Nothing is removed without your tap, and only
  screenshots are offered, never pictures you shared or added, and never one before its preview exists or one you gave a title or
  summary. "Keep this image" on a screenshot keeps it out of this.
- Set up Engram (Settings, and a card on Home until it is done): one list of steps, each with a one-line reason and whether it is
  done, needed or not possible on this phone. It covers your sources and their permissions, notifications, letting Engram run in
  the background, your phone maker's own settings, models, a screen lock and your backup words, and automatic backup to a
  folder (needed again when the backups are 3 days late). "Not now" hides the card for a week.
- Let Engram run in the background: Engram can now show Android's own question to stop battery saving for it (a new permission
  that only allows asking). For Honor, Huawei, Xiaomi, Oppo, OnePlus, Realme, Vivo, Samsung and a few others, the guide says which
  switches to change and opens the right page when the phone has it, or Engram's App info when it does not. These pages have not
  been tried on real phones yet.
- Engram now notices when a source has probably stopped: access taken away, the notification listener stopped by the phone, the
  screenshot job dropped, a restart that did not start Engram, or an app that is unusually quiet compared with the same hours on
  similar days (only when a silence that long would be very unlikely for it). One quiet line on Home with a one-tap fix and
  "That's normal", and every source in the guide. No notification, and nothing runs in the background.
- Calls, off by default (Settings > Sources): Engram can keep who you called and when, from the phone's call log: the number, the
  name your phone shows, which way, how long, and missed calls. Never the sound of a call. It reads the log only while Engram is open.
  Everything reads "Call with Asha, 4 min"; you can change who a call was with. A withheld number shows as "Hidden number". The
  name from a call is shown only in Engram; it is not added to your people.
- Places, off by default: Engram can keep where you stayed ten minutes or more ("At Home, 9:10-18:40"), not the way between. It uses
  only the location Android already has for other apps, so it can miss places; "Use GPS now and then" (off by default) asks the GPS
  every 15 minutes at a battery cost. It never uses network location. There are no maps and no names from the internet. When
  you spend time somewhere on two days, it asks you to name the place (Home, Work, Gym or your own name).
- Calls and places stay on this phone: no other app gets them through Cosmos Link, and they are never sent to an AI. They are in
  your encrypted export.
- Pause Calls or Places for an hour, until tomorrow morning or until you resume; a pause stops GPS, and "until I
  resume" stops every location request. Delete an hour or a day of either, up to now (also while it is off): stays that cross it
  are cut, not lost. Or delete a place with all its stays.
- Exports now hold calls, places and stays. Exports made by 0.3.0 still restore.
- Day page: "Days" on Home opens today as one timeline; the arrows, a swipe or a date picker go to any other day. Tap a day
  heading in Everything, or the date of a memory, to open that day. On an unfolded phone the day shows next to what you open.
- A day shows where you stayed ("At Home, 0:00-9:10"), with the time between said as moving or not known (never a route), your
  meetings and who was in them, your calls (missed ones stand out), notifications by app and hour ("WhatsApp: 12 messages, 3
  people", tap to see them), screenshots, notes, voice notes and saved things, promises made or due, and reminders. A line at the
  top sums it up: "At Home and Work. Met Asha and Ravi. 3 calls. 2 promises."
- The people of a day are chips: tap one to see only what involves them, and open their page when Engram knows them.
- Fix things where you see them: name a place, change who a call was with, edit a title or summary, "Not part of my day" (forgets
  it; for a place, only its time on that day), add a note to the day, or delete an hour of places and calls.

- Automatic backup (Settings > Backup): choose a folder once (on the phone, an SD card, a USB drive, or a folder your own sync app
  copies). Engram then writes an encrypted backup there once a day while the phone is charging and Engram is locked (overnight, for
  example), and whenever you tap "Back up now". The nightly backup copies what is already encrypted on the phone and needs no key;
  opening Engram while it copies stops it, and it is made again at the next lock. Engram itself still never uses the internet.
- A backup opens on a new phone with your 17 backup words alone, through "Restore from a backup" on the first screen; after it,
  every capture source is off and no other app is approved until you switch them on again. If you have not saved your words, the
  Backup page says plainly that without them a backup cannot be opened.
- Each backup is read back from the folder and checked before it gets its name, and nothing half written is ever left there. The
  last 3 backups are kept (you can choose 1 to 10); an older one is deleted only after a newer one is checked.
- Forgotten things are left out of the next backup and disappear from the folder as older backups are replaced. After "forget
  everything", Engram offers to delete the old backups at once.
- The Backup page shows the folder, when the last backup was made, its size, and why the last try failed, if it did.
- New backup words now really cut off the old ones: "Make new words" (and "forget everything") give the memory a new key, so the
  old words open no backup made afterwards. Backups and exports made before still open with the old words; the Backup page then
  offers to delete the old backups. If the phone switches off during the change, it is finished the next time you unlock, and
  nothing is lost. Engram checks first that there is enough free storage for the change. A capture that fails to move to the new
  key once (the phone short of memory, say) is tried again at the next unlock. Only after the change stopped three times is a capture
  that still fails dropped (the activity log says so), so the memory always opens by the fourth try. If the storage is full, Engram
  asks you to free some space and drops nothing.
- A backup does not include captures or location points still waiting to be filed while Engram is locked; they are in the next
  backup after an unlock.
- A backup that keeps failing is tried again after a few hours, then less often, instead of over and over while the phone charges.
  A backup drive or SD card that was unplugged for a while is used again once it is back.
  The Backup page says how long a backup ran before Android stopped it.

## 0.3.0

Engram can now use Atom as its AI, when you allow it. Nothing changes until you switch it on, and Engram still has no internet permission.

- AI from Atom, off by default (Settings > Privacy): Engram can ask Atom, the Cosmos AI app, to answer a question over your search
  results ("Ask"), draft a reply for a reply-owed card, or summarize a follow-up or trip. Choose "Only Atom's on-device models" or
  "Also Atom's cloud model". Sensitive items are never sent; notifications and messages only if you switch that on. Answers are not
  kept unless you tap Save, and every request is in the audit log. Engram still has no internet permission.
- Atom does not offer this yet. Until it does, Settings says so and nothing is sent. "Open in Atom" on an item (a plain share to
  Atom) works today.
- The protocol is a new addendum to Cosmos Link: spec/cosmos-link-v1-ai.md.
- Release builds now get the signing fingerprints of Atom, Orbit and Kaon, not only Valence's, so those apps can be trusted by a
  release build.

## 0.2.0

A simpler Engram, and much more it can keep. Everything still stays on this phone: the app has no internet permission.

New things it can keep (each one off until you switch it on):
- Notifications, app by app. Android's hidden content stays hidden; one-time codes and bank messages are marked sensitive. Work-profile notifications are never read.
- Your calendar, calendar by calendar, read when you unlock or ask, with no background job.
- Voice notes, recorded in Engram and turned into text on the phone (English, Hindi, Hinglish) while charging or when you tap "Transcribe now".
- Text in pictures and screenshots, read on the phone while charging or when you tap "Read text now".

The models for voice and pictures are not in the app: you import the files once in Settings > Models, and Engram checks each one before use. Encrypted export and restore (Settings > Backup) move your whole memory to a new phone in one file that only your backup words can open.

What changed in the app:

- First run is one screen: "Start", and you are in. No phrase to copy, no check, no list of sources. A small "Restore from a backup" brings back an export on a new phone.
- Backup words (the old recovery phrase) are kept, encrypted, inside the memory. Settings > Backup shows them again after your screen lock, with a Copy button (the clipboard is cleared after a minute, if it still holds them) and screenshots allowed; Engram never keeps a screenshot of them in the memory. Leaving or pausing the app hides them. A quiet card on Home asks you to save them; "Not now" puts it away for 30 days.
- Set up with 0.1.0? Type your words once in Settings > Backup and Engram keeps them. Making new words warns first that the old ones stop working.
- Export no longer asks you to type the words: after your screen lock it uses the words the memory keeps. Restore is shown only while the memory is empty.
- Home has two tabs: For you (replies owed, follow-ups, trips, dates found in what you saved, promises you made, each with its reason) and Everything (every capture by day, with filters). Search sits on top of both. Timeline, People and Privacy tabs are gone; Settings is behind the gear.
- Every capture gets a title and a one-line summary, made on the phone by rules, in English, Hindi and Hinglish. You can edit both; your edits are kept. Search covers them. Older captures get theirs in the background after unlock. (Database schema 5; export format 1 now holds schema 5.)
- The Add button keeps a note, a voice note or a picture from your gallery, with an optional note in the same item.
- Items show their content first, under a plain name (Flight, Train, Booking, Photo, Voice note, or Memory); "Why Engram noticed this" is folded below. Add to calendar, Remind me and Open link are one tap. Share, Edit and Forget are in a bar at the bottom.
- Remind me (later today, tomorrow, next week) posts one plain notification when it is due. It is the only notification Engram posts. Forgetting the item (from anywhere, a linked app included) takes the reminder and its notification away.
- Settings > Privacy has "Hide Engram in screenshots and recent apps", on by default.
- The lock screen asks at once; Unlock shows only if you dismissed the prompt.
- On an unfolded phone, the list and the open item sit side by side.
- Screenshots of every main screen are in docs/screens.

## 0.1.0

First test release. Engram keeps a private, encrypted memory on this phone. Nothing leaves the phone: the app has no internet permission.

- Encrypted store (SQLCipher) with files sealed per item, keys wrapped by the Android Keystore, and a recovery phrase you keep. Unlock with fingerprint, face or the screen lock; Engram locks itself when the screen goes off.
- Capture: typed note, share sheet, Quick Settings tile, and screenshots (off until you switch it on). Capture works while the app is locked and waits, sealed, until you unlock.
- Understanding, all on the phone and by rules: dates and times, people, places, bookings, promises and questions, in English, Hindi and Hinglish. Each finding shows where it came from and how sure it is, and you can correct or remove it.
- Screens: Today, Timeline, Search, People, item detail, and Privacy (sources, audit log, forget).
- Search over text and meaning, in English, Hindi and Hinglish.
- Cards: replies you owe, follow-ups and travel, each with the reason it was made.
- Cosmos Link v1: other Cosmos apps can ask the memory for cards and search results. Pinned suite apps are checked by their signing certificate; any other app needs your approval per kind of data, and every call is logged.
- Forget: remove one item, a person, a source or everything, with the log, files and search index cleaned too.

Not yet in this release: voice notes, reading text in images, notification and calendar sources, encrypted export.
