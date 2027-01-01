# Bundled native speech engine

sherpa-onnx-static-link-onnxruntime-1.13.8.aar
- Source: https://github.com/k2-fsa/sherpa-onnx/releases/tag/v1.13.8
  (asset sherpa-onnx-static-link-onnxruntime-1.13.8.aar)
- SHA-256: b22c3fc1b6a45666d28892bb2f7694beeb77a8362d7ebd77c1a5431ec9435471
  (matches the publisher's release digest; re-verified on download
  2026-12-31 and by scripts/verify-all.sh on every run)
- License: Apache-2.0 (sherpa-onnx / k2-fsa).
- Only the arm64-v8a native library is packaged into the APK
  (abiFilters in app/build.gradle.kts). Voice model packs themselves
  are NOT bundled; they download in-app with checksum verification.
