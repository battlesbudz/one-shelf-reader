# One Shelf — Emulator-Live Proof

## Gate
Owner order 2026-12-31 20:44 EST: run the actual app live on an
Android emulator, driven through the real UI, with live screenshots
and a live screen recording. A screenshot-sequence video is not
final proof. Owner addition 20:54 EST: GitHub Actions emulator is
authorized. Owner decision 20:57 EST: public repo for emulator proof.

## Result: PASS
- Repository: https://github.com/battlesbudz/one-shelf-reader
  (public, no license file; audited before push: no secrets, no
  personal identifiers, no local.properties, build outputs excluded)
- Workflow run: 53084665522
  https://github.com/battlesbudz/one-shelf-reader/actions/runs/53084665522
- Commit: c1cdea68b61b3d0b90be72c47340a7acffac6771
- Artifact: emulator-proof, id 18379802900, 92,128,366 bytes
- Workflow steps all success: unit tests, shipping APK build,
  emulator APK build, ffmpeg install, emulator live proof,
  artifact upload.
- Driver results: 35 PASS, 0 FAIL, 2 SKIP
  (evidence/emulator-proof-results.txt)

## Emulator
- GitHub Actions Ubuntu runner with KVM enabled (udev rule).
- reactivecircus/android-emulator-runner@v2: API 35, google_apis,
  x86_64, Pixel 6 profile, 4096 MB RAM, 512 MB heap, 8192 MB disk,
  headless, SwiftShader, no snapshot, animations disabled.
- Device reported by the app host: Android 15, SDK 35,
  abilist x86_64,arm64-v8a, model sdk_gphone64_x86_64,
  device emu64xa (evidence/emulator-proof-metadata.txt).

## Local route attempt (why GitHub was primary)
Local host has no /dev/kvm and no vmx/svm. Emulator 37.4.5.0 and the
API 35 google_apis_playstore x86_64 system image were downloaded
directly (sdkmanager cannot fetch through the sandbox proxy), and
boot failed with the exact error in evidence/emulator-boot.log:
"ERROR | x86_64 emulation currently requires hardware acceleration!"
"KVM requires a CPU that supports vmx or svm". GitHub runners expose
KVM, so the authorized GitHub route carried the proof.

## APKs (same app code, ABI disclosed)
- Shipping APK (arm64-v8a only): one-shelf-debug.apk,
  58,837,970 bytes,
  SHA-256 e88599414dc52432cae84d3adffe69cd9cd88b683b8fde346c67e3581fe0ba06
- Emulator variant (arm64-v8a + x86_64 native libs, built with
  -Poneshelf.abis=arm64-v8a,x86_64; same code/features):
  one-shelf-emulator.apk, 86,227,821 bytes,
  SHA-256 d7aaf7cc1545218f01594905756b38a427c9366da024faa9b9599a96d04be217
  This is the APK installed and driven on the emulator.
- No voice pack is bundled in either APK. The sherpa-onnx 1.13.8
  AAR is fetched in CI from the publisher release and
  checksum-verified (SHA-256
  b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471).

## Commands
- Driver: python3 scripts/emulator_proof.py "$GITHUB_WORKSPACE/one-shelf-emulator.apk"
- The driver seeds synthetic EPUB/MP3 into /sdcard/Download with
  adb push (labelled seeding only); import itself happens through
  the real in-app file picker, tapping the exact filename in
  Downloads. All other flows are real UI taps by exact label.
- Screen recording: adb screenrecord in 150-second segments,
  joined with ffmpeg into evidence/video/emulator-live.mp4
  (903.7 seconds, 21,894,904 bytes, 7 segment parts retained).
- Logcat: cleared before flows, saved to
  evidence/emulator-logcat.txt; 0 FATAL EXCEPTION lines.

## Flows proven live (35 PASS)
Install; seed; launch/shelf; EPUB import via picker; reader text;
next chapter; dark theme; saved place after force-stop/relaunch
(50% through, chapter two); MP3 import via picker; auto-pairing
(Read + Listen badge, Paired detail); player opens; play advances
(7s); seek +30s (50s, chapter two); pause; speed 1.25x; sync:
player Read lands at listened chapter two; player progress and
speed persist after relaunch; voices screen male+female with plain
system-voice fallback stated; Piper female Lessac pack downloads,
checksum-checks and installs through the in-app Download button;
offline Piper voice ready reported; Piper preview invoked; male
voice selectable with plain fallback reason ("male voice pack is
not downloaded yet"); female Piper voice reselected; read-aloud
sentence highlight advances with the Piper pack (Stop voice state,
highlight screenshot changed between captures); sources manage
screen with built-ins; live legal-source search for
"Pride and Prejudice"; live download to shelf ("Added"); downloaded
book on shelf with cover; Royal Road follow added from live RSS
(The Perfect Run); Royal Road chapters screen; YouTube shelf entry
with saved place 1:30 (real public Blender Foundation video);
YouTube official-player screen with no configuration error, player
tapped to start, place saved; external Kindle entry tap handled
gracefully ("That app is not installed on this device."); live
screen recording; logcat crash check.

Evidence inspected visually: synced reader at chapter two, male
selected with plain fallback, read-aloud highlight moving from the
opening sentences to a later sentence, YouTube player screen with
no error, external graceful message, final shelf with External
Proof Book (Kindle), paired Clockwork Harbor at 50%, and the
downloaded Pride and Prejudice cover.

## Bugs found by emulator proof and fixed
- Player Back/Read buttons sat under the status bar (untappable):
  statusBarsPadding added.
- YouTube embed loaded bare gave "Video player configuration
  error" (Error 153, no referrer): embed now loads inside a page
  with a real base URL.
- Plain messages (not-installed, place saved) expired before they
  could be read: snackbar duration is now Long.
- Concurrent library saves raced on one temp file and crashed the
  app (NoSuchFileException on library.json.tmp during MP3 import):
  saves are serialized with unique temp files, view-model saves run
  in order on a single-parallelism dispatcher, and a permanent
  concurrent-save unit test covers it.

## Honest remainder (device-only / not driven)
- SKIP audible output capture: emulator screen recording carries
  no audio. Piper pack state, preview invocation, Stop voice, and
  advancing sentence highlight are proven live; hearing the voice
  needs a real device.
- SKIP lock-screen media controls: media-session service is in the
  APK; live lock-screen behavior needs a real device.
- Watched-folder live folder pick was not driven on the emulator
  (SAF picker + scan/dedupe logic unit-proven).
- LibriVox zip-of-chapters live playback was not driven on the
  emulator (import/safety/order/metadata unit-proven; player queue
  wiring proven; MP3 chapter playback proven live).
- YouTube video frames: the official embed loads with no
  configuration error and the player was tapped; the captured
  player area is black in screenshots, so moving-picture playback
  is not claimed from screenshots alone.
