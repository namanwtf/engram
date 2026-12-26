# Screens

Pictures of the main screens, drawn on the computer (no phone, no emulator) by JVM screenshot tests in
`app/src/test/kotlin/io/github/namanwtf/engram/ui/screens/ScreensTest.kt`, for Settings' pages and the word-entry pages
`SettingsScreensTest.kt`, and for the last pages and dialogs redrawn in the calm look (the place card, the source questions, another
app's request) `LeftoverScreensTest.kt`. Home, the start screen (D445), and People are drawn by `ScreensTest.kt` too. Memory (the "Notes" tab) and the Note screen (D419) are drawn by `MemoryScreensTest.kt`. The home-screen widget is drawn by `WidgetScreensTest.kt` (its own layout, applied as a launcher does, with no phone frame). Each screen is drawn light and dark, on a phone
(`phone`) and on an unfolded foldable (`unfolded`, two panes). The capture pill with a picture or recording, the booking item, an item's to-dos and the 0.1.0 backup page are
phone only, and so are those drawn at the largest font size (200 %) and those marked so below. Settings' pages are drawn on a phone;
Sources, Privacy, Keep Engram running and AI and reading are also drawn unfolded, beside the Settings list (the two panes of a wide screen). Each picture has a phone's bars around it (`PhoneFrame.kt`, D260): a 32 dp status bar at the top and a
48 dp navigation bar at the bottom, handed to the page as window insets as a phone does, and marked by a thin pink band; nothing of
the page should show under a band. The clock is fixed (Friday 11 December 2026, India time), so "Today" and every date in the pictures stay the same.

| Screen | Files |
|---|---|
| First run: Start (Android's photo request comes right after it), and Restore from a backup | `first-run-*` |
| Add: the capture pill over Memory, a note with "Picture" above it | `capture-pill-*` |
| Add: the pill with a picture and its words (phone only) | `capture-pill-picture-*` |
| Add: recording while "+" is held (phone only) | `capture-pill-recording-*` |
| The pill for a screenshot, with that screenshot on the left (D322; nothing opens it since D416, phone only) | `capture-pill-screenshot-*` |
| The home-screen widget, Note and Record, as a launcher draws it (3 by 1 cells, light and dark) | `widget-capture-*` |
| An item (a capture page, opened from its note's "All details", D420) with a picture; unfolded, beside Memory | `item-picture-*` |
| An item with a voice note; unfolded, beside Memory | `item-voice-*` |
| A booking with its one-tap actions | `item-booking-*` |
| An item's to-dos: one found with its date, one written by hand, one ticked off (phone only) | `item-todos-*` |
| Why Engram noticed this: a person mentioned, a tap searches for them, ⋯ for the corrections (phone only) | `item-why-person-*` |
| Home (D445, the start screen; D446 look): the greeting and "N new today", the gear, the "Ask Engram" search field, then the People, To-dos, Recent and On-this-day cards as grey-title sections over white cards, over the glass bottom navigation; a "Private · on this phone" footnote at the foot; unfolded, beside the empty detail pane | `home-*` |
| People (D445): everyone the notes mention, most recently noted first, with "N notes · Last noted …"; unfolded, beside the empty detail pane | `people-list-*` |
| Memory (D419, the "Notes" tab): the gear, one search field, "Ask Atom" under it, pinned notes, then the newest (a sensitive note's row shows no code); unfolded, beside a note | `memory-*` |
| Memory with nothing kept yet, Atom's AI off | `memory-empty-*` |
| Memory: a search with Atom's answer above the results (phone only) | `memory-search-*` |
| Memory's one suggestion (D420): a source that looks stopped, first of the three (phone only) | `memory-problem-*` |
| Memory: "Save your backup words" (phone only); on a memory with nothing kept yet (phone only) | `memory-backup-*`, `memory-empty-backup-*` |
| Memory: a regular place to name (D415); unfolded, beside a note | `memory-name-place-*` |
| Memory with the backup card at the largest font size (200 %, phone only) | `memory-font-200-*` |
| Note (D419): a screenshot with its picture, Atom's title, its type (D425), Pin, Share, Ask Atom about this, All details (its capture page, D420), Forget, its facts (D428: the app and the time first, then when, who, where), Atom's summary, the text read from it, where it came from (WhatsApp and the time, D426) and its links; unfolded, beside Memory | `note-*` |
| Note: a message with the person's own summary and Atom's digest (D428): their summary is shown, the facts lead with who and count its open to-do, and its words are said to be the sender's (phone only) | `note-message-*` |
| Note: a link (D431) as a card with its site, title and address, which opens it where it came from (D426): Engram can't check from here whether it is still there; unfolded, beside Memory | `note-origin-web-*` |
| Note: a shared document deleted from the phone since, "No longer on this phone", and the note still holds what was in it; its facts lead with the amounts (D428) (phone only) | `note-origin-gone-*` |
| Note: a pinned voice note Atom has not written of yet, its plain first line as the title; nothing found in it, so no facts table (D428), and its transcript said to be made on this phone (phone only) | `note-plain-*` |
| Note: a sensitive note, its text on its own page, never sent to Atom, no "Ask Atom about this"; where it appears (D430): the bank, in 3 notes, and no related notes | `note-sensitive-*` |
| Note: where it appears (D430), scrolled to: Indiranagar and Toit, each with how many notes it is in, then the newest notes that share one of them, with what they share (phone only) | `note-appears-*` |
| Note: a call (D431), its own table: who, which way, when, how long and the number; then only that it stays on this phone (phone only) | `note-call-*` |
| Note: a missed call from a number not in contacts (D431), "Missed" in the colour of a warning, and no length (phone only) | `note-call-missed-*` |
| Note: a stay at a named place (D431): the place, when, how long, how many stays there, how sure the phone was; unfolded, beside Memory | `note-stay-*` |
| Note: a phone screenshot of a booking (D431), its picture cut at the top so its title and facts are in sight (phone only) | `note-picture-*` |
| Note: the same, scrolled to what was read in it and the two web addresses in that, each to open (phone only) | `note-picture-links-*` |
| Note: "Type of note", opened from its type pill (D425), every type a person may give with the current one checked; unfolded, beside Memory | `note-type-*` |
| Settings: five rows under the monogram (What Engram keeps, Backup, Lock and security, Forget, More; D434), opened from the gear on Memory | `settings-*` |
| Settings while an app's request waits for an answer: Apps and AIs on top, with how many wait (D434; phone only) | `settings-list-waiting-*` |
| Settings, More (D434): Apps and AIs, Activity log, AI and reading, Calls and places, Appearance, Old pictures and recordings, Keep Engram running, About | `settings-more-*` |
| Settings, More, Appearance (D446): the "Translucent bars" switch over the glass look (phone only) | `settings-appearance-*` |
| Settings, Backup: the backup words shown; screenshots of them are blocked (D435), so the screen offers writing them down or Copy | `backup-words-*` |
| Settings, Backup for a memory set up with 0.1.0 (phone only) | `backup-from-0.1.0-*` |
| Lock | `lock-*` |
| Settings, What Engram keeps (called Sources until D434; D422): what the phone stopped on top (the screenshots' watcher), then the switches, one notification source lost its access | `settings-sources-*` |
| Settings, Sources lower down: the screenshots' text waiting, with Read now (folded in from the Screenshots page, D416; phone only) | `settings-sources-screenshots-*` |
| Settings, Sources at the bottom: notification apps, calendars, Calls and places, Keep Engram running (phone only) | `settings-sources-lower-*` |
| Settings, Sources on a new memory: every source off, nothing stopped, nothing waiting | `settings-sources-empty-*` |
| Settings, Sources at the largest font size (200 %, phone only) | `settings-sources-font-200-*` |
| Settings, More, Old pictures and recordings: the trial run of the retention of originals with the default rule; nothing is deleted (D427, on More since D434; phone only) | `settings-more-retention-*` |
| Settings, Lock and security (D423, D436): "Ask to unlock Engram" (off), when it locks (the Lock page folded in), hide in screenshots | `settings-security-*` |
| Settings, Lock and security with "Ask to unlock Engram" on: Lock now comes back (D436; phone only) | `settings-security-ask-*` |
| Settings, Lock and security lower down: the quiet numbers, where the key is kept, the promise (phone only) | `settings-security-lower-*` |
| Settings, Apps and AIs (D422): a request waiting, an app allowed with its switches, how much it read, Cut off this app | `settings-access-*` |
| Settings, Apps and AIs lower down: Atom's AI with its switches, the newest reads and Full activity log (phone only) | `settings-access-lower-*` |
| Settings, Apps and AIs with no app allowed, Atom not installed, nothing read | `settings-access-empty-*` |
| Settings, Apps and AIs at the most an app and Atom can be given: sensitive reads and writes allowed, cloud allowed (phone only) | `settings-access-sensitive-*` |
| Settings, Activity log | `settings-activity-*` |
| Settings, Forget (plan screen 7): a source, by date, everything, the vault | `settings-forget-*` |
| Settings, Forget by date (D423): November chosen, 214 things kept in it, the red row | `settings-forget-dates-*` |
| Settings, Forget by date with nothing kept on the days chosen (phone only) | `settings-forget-dates-none-*` |
| Settings, Forget by date, the day picker of "From" (November, the 1st picked; the days after "To" cannot be picked) | `settings-forget-dates-picker-*` |
| Settings, Forget by date, the question with the number that goes and the two days | `settings-forget-dates-confirm-*` |
| Settings, About (D423): version, the Cosmos suite, the licence and the source code | `settings-about-*` |
| Settings, About lower down: the open-source parts and their licences (phone only) | `settings-about-lower-*` |
| Settings, Calls and places (places paused) | `settings-calls-places-*` |
| Keep Engram running (from Sources, and from Memory's suggestion when the phone stopped Engram) | `settings-running-*` |
| Settings, AI and reading: Atom ready on this phone, Use Atom's AI on, text in pictures ready, voice needs its files (phone and unfolded) | `settings-ai-reading-ready-*` |
| Settings, AI and reading: Atom installed with no on-device model ("Atom isn't set up for on-device AI") | `settings-ai-reading-not-set-up-*` |
| Settings, AI and reading: Atom not installed | `settings-ai-reading-not-installed-*` |
| Settings, AI and reading, Reading files (nothing imported), the import that was the Models page | `settings-models-*` |
| Restore from an export (first run, phone only) | `restore-*` |
| Backup words: the phone's key is gone (phone only) | `recovery-*` |
| "Name this place?" under another suggestion, and at 200 % (phone only) | `suggestion-name-place-*`, `suggestion-name-place-font-200-*` |
| Switching a source on: why, refused, refused for good, blocked by restricted settings (phone only) | `source-explain-*`, `source-denied-*`, `source-settings-*`, `source-restricted-*` |
| Refused in Android's dialog: a card that says what stays off, with Try again (D434; phone only) | `source-denied-photos-*` |
| Bring in earlier screenshots? (once, after photo access for a new memory; phone only) | `past-screenshots-*` |
| Restricted settings for the call log at the largest font size (200 %, phone only) | `source-restricted-font-200-*` |
| Another app asks to use the memory; unfolded, the column in the middle | `link-approval-*` |
| The same, locked, after an unlock that failed (phone only) | `link-approval-locked-*` |
| The same for sensitive items, and at 200 % (phone only) | `link-approval-sensitive-*`, `link-approval-font-200-*` |
| An app with a suite app's name but not its key; a caller that could not be told (phone only) | `link-not-real-*`, `link-unknown-*` |

A dialog is taken with its window over the page (Roborazzi's `captureScreenRoboImage`), so the page behind it is dimmed as on a phone.
The page of another app's request is taken at its first screen; at 200 % its buttons are further down, where it scrolls.

The words, items and people in the pictures are made up in the tests (`Fakes.kt`, `MemoryFakes` in `MemoryScreensTest.kt`, and `SettingsFakes.kt`); they are not from a real memory.

## Making them again

```
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest -Pscreenshots --tests '*ScreensTest*'
# '*ScreensTest*' runs MemoryScreensTest, SettingsScreensTest and the others too
```

The files are written here, replacing the old ones. Keep each under 300 KB (`ls -l docs/screens`).

Without `-Pscreenshots` these tests are left out of `:app:testDebugUnitTest`, and they are not run in CI (D105): the pictures
change with every font or library update, so they would fail for reasons that are not bugs. They use Roborazzi 1.81.0 on Robolectric 4.17.

What these pictures do not show: how the screens look on a real phone's fonts and display, the system's fingerprint or screen
lock prompt, the photo picker, and the real fold of a foldable. Those are checked only on a phone.
