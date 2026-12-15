# Phase 1 verification · 15 December 2026

Scope requested for this run excludes live Qobuz. The full exit gate remains UNVERIFIED.

| Check | Evidence | Status |
| --- | --- | --- |
| Debug APK, library and lint | Gradle BUILD SUCCESSFUL in 2m, lint 0 errors and 27 warnings | BUILD-VERIFIED |
| JVM suites | 82 app and 34 core-audio tests, zero failures, errors or skips | UNIT-VERIFIED |
| HttpFlacInputSourceTest | Five offline cases with an intercepted OkHttp response and vendor input-VA.flac. A 32-byte ring wraps across 13-byte reads. MD5, forward and backward Range seeks, reconnect, cancellation, virtual 250/500/1000 ms retry and exhaustion passed. | UNIT-VERIFIED |
| Standalone arm64 executables on Redmi 2312DRA50G | sonora_native_tests, sonora_core_tests and sonora_resampler_tests exited 0. Decoder suite passed 2,987,620 assertions using 16/44100, 24/48000 and 24/96000 fixtures, including seek, pause, recovery and FD/thread checks. Temporary binaries and fixtures removed. | DEVICE-VERIFIED |
| Qobuz API signatures, login and quality UI, native HTTP integration, network handoff, SEEKTABLE fallback and real retry latency | Reader tested in isolation. No live playback or end-to-end integration evidence. | UNVERIFIED |
| Physical output and Qobuz sessions at 16/44100 and 24/192000 | No relevant AudioFlinger or policy trace. Installed com.sonora versionCode 2 preserved because debug APK has versionCode 1. | UNVERIFIED |

Run from the project root with JDK 17 and the project Android SDK.

    .\gradlew.bat :core-audio:assembleDebug :core-audio:testDebugUnitTest :app:assembleDebug :app:testDebugUnitTest :app:lintDebug

Follow-up — guarded the free-space calculation against concurrent seek resets. A sixth reader test observes that the producer stops at capacity and resumes at the low watermark. All six passed in the combined build (85 app tests, 37 core-audio tests). The virtual retry clock does not measure cellular recovery. No claim about HAL output follows from decoder tests.
