# One Shelf — Plan

Personal Android ebook/audiobook reader. Approved 2026-12-31. The owner
does not test; Scout builds and tests everything, with screenshots and a
rerunnable verify suite (scripts/verify-all.sh). Assertions register:
docs/ASSERTIONS.md. Codex implements; Muse coordinates/verifies.

## Slice 1 (building now)
Unit 1: scaffold + pure-Kotlin core (models, JSON persistence, shelf
search/filter/dedupe, pairing, sync math, sentences, sleep timer,
external-service map) + parsers (EPUB/PDF-info/MP3-ID3-CHAP/M4B) + unit
tests on synthetic books in testdata/.
Unit 2: Compose UI — shelf (grid/list, search, filters), reader (themes
dark/light/sepia/true-black, paged/scroll, animations, font size/spacing/
margins/face incl. calligraphy, bookmarks, saved place), player
(cover-driven colors, chapters, speed, sleep timer, skips, bookmarks,
exact resume, media-session service), pairing prompt + manual pair/unpair,
sync flip read<->listen, voices screen (male/female pick + preview,
voice-pack manager, system TTS engine behind VoiceEngine interface),
external entries (Nook/Kindle/Audible/Libby open-app + manual progress),
file-picker import, watched-folder (SAF tree, scan on launch + rescan).
Unit 3: Robolectric native-graphics screenshot tests rendering real
screens with synthetic data into evidence/screenshots/; verify-all.sh
green end to end; assertions updated from evidence only.

Voice decision (evidenced 2026-12-31): Piper en_US lessac-medium pack is a
real 67,230,653-byte download from sherpa-onnx releases; sherpa-onnx
Android tarball is 34,019,286 bytes (native libs would bloat the APK and
audio output cannot be proven in this environment). Slice 1 therefore
ships the voice-pack manager UI (real pack names/sizes, download state)
+ system TTS behind the same VoiceEngine interface, male/female choice,
sentence-following highlight. Piper engine = next unit, named, not faked.

Environment: Java 21; Android SDK ~/android-sdk (35/36, build-tools 35);
Gradle 8.14.3 cached; Maven/Google reachable via proxy; RAM tight
(~8GB) so Gradle heap capped, workers=2, in-process Kotlin compiler.
No emulator/device: screenshots are Robolectric native-graphics renders
of the real Compose screens; lock-screen/background playback and audible
TTS output are stated limits, not claimed.

## Later slices (recorded, not built yet)
2. Legal free-source search (Gutenberg, Standard Ebooks, LibriVox, Open
   Library, Wikisource), settings-customizable sources: toggle/reorder,
   add OPDS/RSS catalogs, saved legal website sources browsed in-app with
   save-to-shelf prompt on direct book files. No search templates, no
   scraping/indexing, no login/paywall bypass.
3. Royal Road follows: RSS new-chapter alerts, saved place, chapters open
   in Royal Road (no Premium; online reading).
4. YouTube shelf: saved place, official player online; no downloading,
   no audio extraction, no background play.

## Hard exclusions
Pirate-site search; add-any-website search templates; scraping any site;
bypassing logins/paywalls/DRM; YouTube download/background audio;
publishing; spending; accounts. No personal identifiers or internal
wording in user-facing text (audited in verify-all.sh).
