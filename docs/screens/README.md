# Screens

Pictures of the main screens, drawn on the computer (no phone, no emulator) by JVM screenshot tests in
`app/src/test/kotlin/io/github/namanwtf/engram/ui/screens/ScreensTest.kt`, for the content pages `ContentScreensTest.kt` beside it, and
for Settings' pages and the word-entry pages `SettingsScreensTest.kt`, and for the last pages and dialogs redrawn in the calm look
(the place card, the source questions, the reply draft, a card's confirmation, another app's request) `LeftoverScreensTest.kt`. The new Memory
and Note screens, built beside Home (D419), are drawn by `MemoryScreensTest.kt`. The home-screen widget is drawn by `WidgetScreensTest.kt` (its own layout, applied as a launcher does, with no phone frame). Each screen is drawn light and dark, on a phone
(`phone`) and on an unfolded foldable (`unfolded`, two panes). The capture pill with a picture or recording, the booking item, an item's to-dos and the 0.1.0 backup page are
phone only, and so are those drawn at the largest font size (200 %) and those marked so below. Settings' pages are drawn on a phone;
Sources, Privacy and Set up Engram are also drawn unfolded, beside the Settings list (the two panes of a wide screen). Each picture has a phone's bars around it (`PhoneFrame.kt`, D260): a 32 dp status bar at the top and a
48 dp navigation bar at the bottom, handed to the page as window insets as a phone does, and marked by a thin pink band; nothing of
the page should show under a band. The clock is fixed (Friday 11 December 2026, India time), so "Today" and every date in the pictures stay the same.

| Screen | Files |
|---|---|
| First run: Start (Android's photo request comes right after it), and Restore from a backup | `first-run-*` |
| Home, For you: the headline, one suggestion, events with their pictures, tasks | `home-*` |
| Home, For you: the end of TASKS, with a missed call not returned and a question asked (D340; phone only) | `home-tasks-*` |
| Home, For you further down: the eight newest captures and "See all" (phone only) | `home-captures-*` |
| Home, Captures: the kind tiles over every capture by day (D330) | `captures-tab-*` |
| Home, Captures with the Screenshots tile on (phone only) | `captures-tab-screenshots-*` |
| Home, Captures with no pictures yet: every tile shows its glyph, the Voice tile on (phone only) | `captures-tab-voice-*` |
| Home with nothing yet | `home-empty-*` |
| Home, For you and Captures, at the largest font size (200 %, phone only) | `home-font-200-*`, `captures-tab-font-200-*` |
| Add: the capture pill over Home, a note with "Picture" above it | `capture-pill-*` |
| Add: the pill with a picture and its words (phone only) | `capture-pill-picture-*` |
| Add: recording while "+" is held (phone only) | `capture-pill-recording-*` |
| The pill for a screenshot, with that screenshot on the left (D322; nothing opens it since D416, phone only) | `capture-pill-screenshot-*` |
| The home-screen widget, Note and Record, as a launcher draws it (3 by 1 cells, light and dark) | `widget-capture-*` |
| An item with a picture | `item-picture-*` |
| An item with a voice note | `item-voice-*` |
| A booking with its one-tap actions | `item-booking-*` |
| An item's to-dos: one found with its date, one written by hand, one ticked off (phone only) | `item-todos-*` |
| Why Engram noticed this: a person mentioned, a tap searches for them, ⋯ for the corrections (phone only) | `item-why-person-*` |
| Search results; unfolded, beside the item opened | `search-*` |
| Memory (D419, built beside Home): one search field, "Ask Atom" under it, pinned notes, then the newest (a sensitive note's row shows no code); unfolded, beside a note | `memory-*` |
| Memory with nothing kept yet, Atom's AI off | `memory-empty-*` |
| Memory: a search with Atom's answer above the results (phone only) | `memory-search-*` |
| Note (D419): a screenshot with its picture, Atom's title and line, Pin, Share, Ask Atom about this, Forget, the text read from it and its links; unfolded, beside Memory | `note-*` |
| Note: a pinned note Atom has not written of yet, its plain first line as the title (phone only) | `note-plain-*` |
| Note: a sensitive note, its text on its own page, never sent to Atom, no "Ask Atom about this" | `note-sensitive-*` |
| Search with an Ask answer (phone only) | `search-ask-*` |
| The morning brief | `brief-morning-*` |
| The night review (phone only) | `brief-night-*` |
| A morning with nothing due: the headline says so (phone only) | `brief-nothing-due-*` |
| Settings: nine rows in three groups under the monogram | `settings-*` |
| Settings, Backup: the backup words shown | `backup-words-*` |
| Settings, Backup for a memory set up with 0.1.0 (phone only) | `backup-from-0.1.0-*` |
| Lock | `lock-*` |
| Settings, Sources (one notification source lost its access) | `settings-sources-*` |
| Settings, Sources at the largest font size (200 %, phone only) | `settings-sources-font-200-*` |
| Settings, Privacy and lock: lock now, lock, other apps, activity log, hide in screenshots | `settings-privacy-*` |
| Settings, Privacy and lock before any other app asked (no Other apps row; phone only) | `settings-privacy-no-apps-*` |
| Settings, Extras: both off (a new memory) | `settings-extras-*` |
| Settings, Extras: both on, with their settings rows (phone only) | `settings-extras-on-*` |
| Settings, Lock | `settings-lock-*` |
| Settings, Other apps: a request waiting, one app's switches | `settings-other-apps-*` |
| Settings, Activity log | `settings-activity-*` |
| Settings, Forget | `settings-forget-*` |
| Settings, Calls and places (places paused) | `settings-calls-places-*` |
| Settings, Screenshots: what waits to be read, and that every screenshot is kept (D416) | `settings-screenshots-*` |
| Settings, Morning brief and night review | `settings-briefs-*` |
| Keep Engram running (from Home's line when the phone stopped Engram) | `settings-running-*` |
| Settings, What matters to me | `settings-matters-*` |
| Settings, AI and reading: Atom ready on this phone, Use Atom's AI on, text in pictures ready, voice needs its files (phone and unfolded) | `settings-ai-reading-ready-*` |
| Settings, AI and reading: Atom installed with no on-device model ("Atom isn't set up for on-device AI") | `settings-ai-reading-not-set-up-*` |
| Settings, AI and reading: Atom not installed | `settings-ai-reading-not-installed-*` |
| Settings, AI and reading, Reading files (nothing imported), the import that was the Models page | `settings-models-*` |
| Restore from an export (first run, phone only) | `restore-*` |
| Backup words: the phone's key is gone (phone only) | `recovery-*` |
| Home: "Name this place?" under another suggestion, and at 200 % (phone only) | `home-name-place-*`, `home-name-place-font-200-*` |
| A card's action that leaves Engram, waiting for a tap (phone only) | `home-card-confirm-*` |
| A reply draft to edit, copy or share (phone only) | `home-draft-*` |
| Switching a source on: why, refused, refused for good, blocked by restricted settings (phone only) | `source-explain-*`, `source-denied-*`, `source-settings-*`, `source-restricted-*` |
| Bring in earlier screenshots? (once, after photo access for a new memory; phone only) | `past-screenshots-*` |
| Restricted settings for the call log at the largest font size (200 %, phone only) | `source-restricted-font-200-*` |
| Another app asks to use the memory; unfolded, the column in the middle | `link-approval-*` |
| The same, locked, after an unlock that failed (phone only) | `link-approval-locked-*` |
| The same for sensitive items, and at 200 % (phone only) | `link-approval-sensitive-*`, `link-approval-font-200-*` |
| An app with a suite app's name but not its key; a caller that could not be told (phone only) | `link-not-real-*`, `link-unknown-*` |

A dialog is taken with its window over the page (Roborazzi's `captureScreenRoboImage`), so the page behind it is dimmed as on a phone.
The page of another app's request is taken at its first screen; at 200 % its buttons are further down, where it scrolls.

The words, items and people in the pictures are made up in the tests (`Fakes.kt`, `DayFakes` in `ContentScreensTest.kt`, and `SettingsFakes.kt`); they are not from a real memory.

## Making them again

```
export ANDROID_HOME=/opt/android-sdk
./gradlew --no-daemon :app:testDebugUnitTest -Pscreenshots --tests '*ScreensTest*'
# '*ScreensTest*' runs ContentScreensTest too
```

The files are written here, replacing the old ones. Keep each under 300 KB (`ls -l docs/screens`).

Without `-Pscreenshots` these tests are left out of `:app:testDebugUnitTest`, and they are not run in CI (D105): the pictures
change with every font or library update, so they would fail for reasons that are not bugs. They use Roborazzi 1.81.0 on Robolectric 4.17.

What these pictures do not show: how the screens look on a real phone's fonts and display, the system's fingerprint or screen
lock prompt, the photo picker, and the real fold of a foldable. Those are checked only on a phone.
