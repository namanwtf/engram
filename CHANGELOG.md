# Changelog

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
