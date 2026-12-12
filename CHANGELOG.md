# Changelog

## 0.1.0

First test release. Engram keeps a private, encrypted memory on this phone. Nothing leaves the phone: the app has no internet permission.

- Encrypted store (SQLCipher) with files sealed per item, keys wrapped by the Android Keystore, and a recovery phrase you keep.
- Capture: typed note, share sheet, Quick Settings tile, and screenshots (off until you switch it on). Capture works while the app is locked.
- Search over text and meaning, in English, Hindi and Hinglish.
- Forget: remove one item, a person, a source or everything, with the log, files and search index cleaned too.
