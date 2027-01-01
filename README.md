# One Shelf

A personal Android ebook and audiobook reader: one local bookshelf for
imported EPUB/PDF ebooks and MP3/M4B audiobooks, paired ebook/audiobook
progress that moves both ways, a themed reader, an audio player, offline
read-aloud with downloadable Piper voice packs (male and female), legal
free-source search with customizable sources, followed web serials, a
YouTube shelf, and shelf entries that open other reading apps.

Everything is local: no account, no store, no syncing.

## Build

Requires JDK 21 and the Android SDK (compileSdk 35, minSdk 31).
The shipping APK is arm64-v8a; voice model packs are downloaded in-app
with checksum verification and are never bundled.

```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```

## Emulator proof

`scripts/emulator-proof.sh` boots a headless emulator, installs the
APK, drives the real UI (`scripts/emulator_proof.py`), and captures
live screenshots, a screen recording, logcat, and per-flow results.
The same proof runs in CI via `.github/workflows/emulator-proof.yml`.

## Third-party

The offline speech engine is sherpa-onnx (Apache-2.0); see
`libs/README.md` for source, version, and checksum.
