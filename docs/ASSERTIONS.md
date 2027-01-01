# One Shelf — Assertions Register

Method (directed by the owner, 2026-12-31): every claim the app makes is
tested and approved from first principles, checked with screenshots where the
claim is visual, then locked in as a permanent script/test so a fixed feature
cannot reverse. Every verify run must pass all tests. A passing compile is
not proof of behavior. An inconclusive check is not a pass. Anything not yet
proven is labelled UNPROVEN; a skipped check stays visible as `skip: reason`.

Status key: PROVEN (named check ran green, evidence in evidence/) ·
UNPROVEN (not yet checked) · SKIP (named reason, still visible).

## Shelf
- A1. The shelf shows every book once, with cover, title, author, progress.
  Why: one shelf is the core promise; a book shown twice or without its
  place breaks trust in the shelf. Check: screenshot test `shelf` with
  synthetic books + unit test on shelf state. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A2. Search finds books by title and author, case-insensitive, partial.
  Why: finding a book must not require remembering exact spelling/case.
  Check: unit tests on filter logic + screenshot. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A3. Filters (All / Ebooks / Audiobooks / External) show exactly the books
  of that kind; a paired book appears under both Ebooks and Audiobooks.
  Why: a paired book is both; hiding it from either filter lies.
  Check: unit tests + screenshot. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A4. An empty shelf says so plainly and offers import. Check: screenshot.
  Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)

## Import
- A5. Importing an EPUB extracts title, author, chapters (title + text +
  word count) and cover if present. Why: pairing/sync/reader all depend on
  real chapter structure, not filenames. Check: unit test parsing the
  synthetic EPUB in testdata/ end to end. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A6. Importing a PDF adds it as an ebook with page count and saved page.
  Check: unit test on synthetic PDF metadata + reader screenshot.
  Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A7. Importing MP3/M4B extracts duration and chapter markers when present;
  no markers means one chapter, never a crash. Check: unit tests on
  synthetic MP3 (ID3 CHAP) and M4B. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A8. Importing the same file twice does not duplicate the book.
  Why: watched-folder rescans must be idempotent or the shelf fills with
  copies. Check: unit test on dedupe key. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A9. A watched folder auto-imports new book files and ignores non-books.
  Check: unit test on scan/dedupe logic; SAF wiring screenshot.
  Status: PARTIAL (SAF picker + scan/dedupe wired and dedupe unit-proven; live folder pick needs device)
- A10. A corrupt/unsupported file fails with a plain message, no crash, and
  adds nothing. Check: unit test with garbage bytes. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)

## Reader
- A11. Reader renders chapter text in dark, light, sepia, true-black.
  Check: four screenshots, same chapter. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A12. Paged mode and scroll mode both show the same place in the book.
  Check: unit test on position mapping + screenshots. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A13. Page-turn animation options (slide/fade/curl/none) are selectable and
  persist. Check: settings screenshot + persistence unit test.
  Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A14. Font size, line spacing, margins, and font choice (incl. a
  calligraphy/display face) change the rendered page and persist.
  Check: screenshots at two sizes/faces + persistence test. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A15. Saved place survives app kill: write place, drop all in-memory state,
  reload from disk, place is identical. Why: losing a reader's place is the
  worst failure a reader app can have. Check: persistence unit test that
  re-instantiates the store from the same file. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A16. Bookmarks can be added, listed, jumped to, removed; they persist.
  Check: unit test + screenshot. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)

## Audio player
- A17. Player shows cover-driven colors, title, chapter, position/duration,
  play/pause, skip back/forward, speed, sleep timer, bookmarks.
  Check: screenshot with synthetic audiobook state. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A18. Speed control offers 0.75x–2.0x and persists per book.
  Check: unit test + screenshot. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A19. Sleep timer stops playback after the chosen minutes (and end-of-
  chapter option). Check: unit test on timer logic with fake clock.
  Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A20. Exact resume: position saved on pause/stop is the position restored.
  Check: persistence unit test (same mechanism as A15). Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A21. Background/lock-screen controls exist via a media session service.
  Check: manifest/service present + APK inspection; live lock-screen
  behavior cannot be proven without a device. Status: PARTIAL (MediaSessionService in manifest/APK; live lock-screen needs device)

## Pairing and sync
- A22. Same title+author ebook and audiobook auto-pair; subtitle/edition
  words and punctuation differences do not block a strong match.
  Check: unit tests. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A23. A weak match (same title, different author; or same author, similar
  title) does NOT auto-pair; it asks. Check: unit tests + pairing-prompt
  screenshot. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A24. Manual pair and unpair work and persist; unpairing keeps both books
  and their own progress. Check: unit tests. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A25. Listening moves text progress: audio position -> chapter + fraction
  -> text position in that chapter by word count. Chapter exact, within
  chapter close. Check: unit tests with synthetic chapters/durations,
  including chapter boundaries (start/end). Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A26. Reading moves audio place: text position -> chapter + word fraction
  -> audio timestamp. Check: unit tests, round-trip A25->A26 lands within
  a small tolerance. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A27. Edge cases never crash or jump books: audiobook with no chapter
  markers, ebook with more/fewer chapters than audio, narrator skips
  front matter, different editions (chapter counts differ). Sync degrades
  to whole-book fraction and says so in state. Check: unit tests.
  Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A28. Sync-here pin: pinning text place to current audio time learns an
  offset; later syncs in that book apply it and land closer.
  Check: unit test: pin, move, sync, error shrinks. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)

## Read-aloud voices
- A29. Read-aloud speaks the current chapter sentence by sentence and the
  reader highlights the sentence being spoken. Check: unit test on sentence
  segmentation/highlight state + screenshot; actual audio output cannot be
  heard in this environment. Status: PROVEN live on emulator for
  highlight advance with the downloaded Piper pack (run 53084665522,
  screenshots 26/27); audible output itself is device-only (emulator
  recording carries no audio)
- A30. Male and female voice options are both offered to pick from, preview
  text is shown, choice persists. Check: voices screenshot + persistence
  test. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A31. Voice packs are downloadable, not bundled, so the APK stays small;
  pack sizes are shown before download. Check: APK size evidence + voices
  screenshot. Piper engine integration status stated plainly, never faked.
  Status: PROVEN (pack handling A40/A41/A44; female pack downloaded,
  checksum-checked, installed and used for read-aloud highlight live
  on emulator run 53084665522; hearing it is device-only)

## External entries
- A32. Nook/Kindle/Audible/Libby entries can be added with manual progress
  and open the relevant app (package intent, plain fallback if absent).
  Check: unit test on intent target mapping + screenshot. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A33. No account, no syncing, no DRM stripping anywhere in the app.
  Check: code/manifest audit in verify script (no account permissions, no
  network permission needed for slice 1 core except voice-pack download).
  Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)

## Whole-app
- A34. User-facing text contains no personal identifiers and no
  internal/process wording. Check: grep audit in verify script over
  strings/UI source. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A35. `scripts/verify-all.sh` runs unit tests + screenshot tests, writes
  evidence/screenshots/*.png and a plain report, exits non-zero on any
  failure. Every run, all tests. Check: run it; report in evidence/.
  Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)
- A36. A debug APK builds and its size is recorded. Check: assembleDebug
  output + file size. Status: PROVEN (verify-all 2026-12-31: 62 tests 0 fail, 16 screenshots)

## Slice 2/3 (built 2026-12-31, Muse-implemented)
- Legal free-source search: 7 built-ins, one search box, download to
  shelf, borrow-only labelled. Core parsers unit-proven (17 tests);
  live endpoints checked 2026-12-31 (Gutenberg/OpenLibrary/Wikisource/
  Feedbooks/Unglue 200; Standard Ebooks OPDS 401 patrons-only, stated
  not bypassed; LibriVox title search needs near-exact title, author
  fallback added). Sources toggle/reorder/add OPDS/RSS/website, test
  connection, backup/restore, website browse + save-to-shelf prompt:
  built, screenshot 15. Live in-app search/download on device UNPROVEN.
- Royal Road follows: RSS parse/new-chapter/read marks/saved place
  unit-proven (17 tests with YouTube), chapters open in Royal Road,
  screenshot 16. Live RSS follow + chapters screen PROVEN on
  emulator run 53084665522. No scraping, no offline text.
- YouTube shelf: link parse/thumbnail/embed/saved timestamp
  unit-proven; official player embed + open-in-YouTube; no download/
  background. Official embed loads with no configuration error and
  place saves, PROVEN on emulator run 53084665522; moving-picture
  frames are black in emulator screenshots, not claimed.

## Finishing units (2026-12-31, Muse-implemented)
- A37. A zip of chapter MP3s (the LibriVox download shape) imports as ONE
  audiobook: chapters in natural order (2 before 10), titles from ID3 or
  cleaned filenames, book title/author from ID3 album/artist or the zip
  name, cumulative chapter start/end times, total duration > 0.
  Why: a zip is how LibriVox ships a book; routing it to the EPUB parser
  (PK magic) made every LibriVox download fail. Check: ZipImportTest with
  a synthetic zip built in-test. Status: PROVEN (ZipImportTest 6/6; verify-all 2026-12-31 75 tests 0 fail)
- A38. Zip import is safe: entries with absolute or `..` paths are never
  written outside the book folder; non-audio entries are ignored; entry
  count and uncompressed size are capped; a corrupt zip, an empty zip,
  and a zip with no audio each fail with a plain message and add nothing.
  Why: a downloaded archive is untrusted input. Check: ZipImportTest
  traversal/corrupt/empty/no-audio cases + extraction writer test.
  Status: PROVEN (verify-all 2026-12-31)
- A39. Chapter audio files persist: after import, each chapter knows its
  file, the player queues the chapter files in order, and saved place
  (chapter + position) survives store reload. Check: store round-trip
  test with chapter files + player wiring compile/screenshot.
  Status: PROVEN unit/wiring (verify-all 2026-12-31); live zip
  playback not driven on emulator (MP3 chapter playback proven)
- A40. Voice-pack manifest is exact: male (Ryan) and female (Lessac)
  Piper packs carry real download size and SHA-256 from the publisher's
  release; a downloaded pack whose bytes do not match the checksum is
  rejected with a plain message and never installed. Why: a corrupt or
  swapped 67 MB download must not become the reading voice.
  Check: VoicePackTest checksum accept/reject. Status: PROVEN (VoicePackTest 7/7; female pack re-downloaded+re-hashed match)
- A41. A verified pack extracts safely (tar.bz2, traversal entries
  rejected) into its own folder containing model .onnx, tokens.txt and
  espeak-ng-data; a pack missing any of those is reported not ready.
  Check: VoicePackTest extraction + readiness cases. Status: PROVEN (verify-all 2026-12-31)
- A42. Read-aloud engine choice is explicit, never a silent swap: if the
  chosen gender's Piper pack is installed and ready, the Piper engine
  speaks; if it is missing/corrupt/not ready, the system voice speaks
  AND the app says so in plain words. Check: VoicePackTest decision
  table + voices screenshot showing engine state. Status: PROVEN (verify-all 2026-12-31, screenshot 12 refreshed)
- A43. Piper speech is sentence-by-sentence with the same segmentation
  and highlight callbacks as the system voice, speed control maps to
  the engine, preview uses the chosen engine, stop actually stops.
  Check: unit tests on segmentation/speed/queue logic with a fake
  synthesizer. Status: PROVEN live on emulator run 53084665522
  (pack download/install, offline-ready state, preview invoked,
  male plain fallback, female reselected, highlight advances);
  audible output capture is device-only (no audio in emulator
  screen recording)
- A44. The APK bundles no voice pack; the speech engine native library
  is arm64-only. Pack sizes shown in the app match the manifest.
  Check: verify script APK inspection + voices screenshot.
  Status: PROVEN (verify audits A44 PASS; APK 58.8 MB debug incl. 24.2 MB arm64 engine lib, no pack files)

## Emulator-live proof (owner order 2026-12-31 20:44 EST)
- A45. The final APK installs and runs live on an Android emulator
  here, driven through the real UI: shelf, import/open synthetic
  EPUB, reader page turn + theme, saved place after force-stop/
  relaunch; audiobook play/pause/seek/speed with progress persisting;
  pairing/sync if reachable; read-aloud highlight advancing and the
  Piper pack path as far as the emulator allows; sources screen + one
  live legal search/download if emulator network works; Royal Road
  and YouTube screens; external-entry tap handled gracefully.
  Evidence: live screenshots in evidence/emulator-screenshots/, live
  recording evidence/video/emulator-live.mp4, logcat with no
  FATAL EXCEPTION for com.oneshelf.reader, EMULATOR-PROOF.md with
  exact image/ABI/APK hash/commands/pass-fail per flow, rerun script
  scripts/emulator-proof.sh. The screenshot-sequence video alone is
  not final proof. Status: PROVEN via authorized GitHub route:
  run 53084665522 on commit c1cdea68b61b3d0b90be72c47340a7acffac6771,
  35 PASS / 0 FAIL / 2 SKIP (audible capture, lock-screen),
  47 live screenshots, 903.7s live recording, 0 FATAL EXCEPTION.
  Local route proven impossible here (no /dev/kvm; exact error in
  evidence/emulator-boot.log). Full record: EMULATOR-PROOF.md

## Hard exclusions (never built)
Pirate-site search; add-any-website search templates; scraping any site;
bypassing logins/paywalls/DRM; downloading/background-playing YouTube
audio; publishing; spending money; creating accounts.
