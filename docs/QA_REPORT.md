# Phase 13 QA · 1.2-rc1 · 15 December 2026

> Historical candidate results. See [current version and outstanding checks](README.md) before using these artifact hashes or test counts.

**Release on hold.** SONORA 1.2-rc1, version code 2, package com.sonora, arm64-v8a. The measured build includes local working tree changes. See [device validation](DEVICE_VALIDATION.md) for the audio and frame timing findings.

| Check | Outcome |
|---|---|
| Gradle 8.13, JDK 17, clean app and core builds | Successful in 3m 16s. Debug APK, test APK, release APK and release bundle built. App outputs redirected to buildVinyl. |
| JVM debug | App 80 and core 34 passed. No failures or skips. |
| Device instrumentation | 25 passed, 0 failed, 1 skipped in 74.516 s. AndroidJUnitRunner included the opt-in YouTube Music live companion assumption in its 26 total. |
| Native debug executables on Redmi | All three exited 0. Core ran 2,987,570 assertions including PCM comparison, gapless, cancellation, seek, malformed streams and FD stability. Ring test covered one million ordered samples. Sinc64 passed four rate pairs. At 192 to 48 kHz alias measured -114.88 dB and median debug processing took 442.936 ms per audio second. |
| App debug lint | 0 errors, 20 warnings. 15 version notices, ABI coverage, exported service, kapt, target SDK and debug-only showWhenLocked on API 26. No new suppressions. |

## Package checks

The debug APK verified with the Android Debug certificate. Release APK and AAB are unsigned. Release signing and clean-install validation on a separate test profile remain open. Preserve the existing phone library.

| Artifact | SHA-256 |
|---|---|
| app-debug.apk | 8BD10AE979AB3173A23C2DEEC20CA6C3533A371365CE9A39FAA14B833B18F735 |
| app-release-unsigned.apk | AEBD49EB5B8DDC4F969CF838FBD9DEC162293B9906ADE30B925029242DBC0F7B |
| app-release.aab | C15366A129363E51E17B49351C78F332B6F9FBDBE797135131653BD36DB32CBD |

PlaybackService accepts trusted or same-package MediaSession controllers. The notification listener requires Android notification access. FileProvider is private and restricted to replay cache exports. Debug lab commands emit verbose state, so keep device logs private. Dependency review, export privacy checks and live provider revocation remain open.
