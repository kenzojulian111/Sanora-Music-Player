# Phase 0 baseline audit — 2026-12-15

Scope is the SONORA main worktree at da32253 with existing local edits. Per streaming.md line 685, implementation awaits audit review. Results from the separate public-v1 checkout do not establish this baseline.

## Modules and tasks

settings.gradle.kts line 17 includes :app and :prototype, both depending on :core-audio. The app uses com.sonora, versionCode 1. The prototype has a separate package. Both audio and app currently support API 26. The spec lists 34. Retain runtime guards pending a compatibility decision. CMakeLists.txt lines 13–14 include Oboe 1.11.2 and libFLAC 1.5.0.

Gradle resolved all five tasks with the following dry run. Build, tests, lint and playback remain UNVERIFIED for main.

    .\gradlew.bat :core-audio:assembleDebug :core-audio:testDebugUnitTest :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --dry-run

## Code inventory and gaps

    rg -n 'DecoderCore|PcmRing<|class EngineCoordinator|class NativeFlacPlaybackEngine|class Media3FallbackEngine|object HardwareAudioProfiler|object StreamNegotiator|AudioRouteSnapshot' app/src/main core-audio/src/main -g '!**/vendor/**'

| Evidence | Finding and required verification |
| --- | --- |
| decoder_core.h lines 15, 20, 113 | DecoderCore interleaves and left-aligns samples into PcmRing<1<<18>. Compare valid bits after reversing alignment against a real decoded fixture. Literal byte equality to planar right-aligned FLAC buffers would require changing the ring representation. |
| engine.cpp lines 47–49, 70, 88–91 | Existing no-SRC path calls Dsp64.writeBlock. Verify unity output, reject upsampling and enforce performance None for the music path. |
| EngineCoordinator.kt line 34, NativeFlacPlaybackEngine.kt line 16, Media3FallbackEngine.kt line 15 | Reuse existing ownership and generation logic. Verify track and route transitions with EngineCoordinatorTest. |
| HardwareAudioProfiler.kt line 152, DirectPcmAudioOutput.kt lines 78–105 | USB discovery, preference, readback and cleanup exist. Confirm route ID and distinguish acceptance from physical measurement. |
| StreamNegotiator.kt lines 14–53, OutputNegotiation.kt line 49 | Exact rates precede lower rates. USB preference can precede Oboe. Lower rates are enumerated without the full §1.3 rejection gate. Remove silent narrowing for high precision sources and test the route matrix. |
| SonoraPlaybackEngine.kt lines 24, 82 and PipelineReport.kt line 18 | Extend ClientStreamInfo and AudioSignalPathDiagnostics for source, requested and actual formats, bypass evidence and health. No separate AudioRouteSnapshot found. |

## Room baseline — DEVICE-VERIFIED

Redmi 2312DRA50G, API 36. Captured com.sonora database and WAL while stopped. SQLite backup at app/src/androidTest/assets/phase0-db/sonora-library.db passed integrity_check. Local Git exclusion protects private library and history data. Use a sanitized copy for publication. LibraryDatabase.kt line 73 and PRAGMA user_version both report 7.

| Table or view | Rows |
| --- | ---: |
| tracks | 219 |
| AlbumEntity (album and album artist) | 156 |
| folders | 1 |
| history | 32 |
| playback_events | 81 |
| cached_lyrics | 9 |
| favorites, playlists, playlist_tracks, ReadingOverride | 0 each |

32 tracks report 24-bit/96 kHz. The approximate counts in the spec differ from this snapshot. No rescan or migration was performed.

## Review decisions

The stack excludes libsamplerate while §1.3 requires it. Recommend retaining existing Sinc64 behind the rejection gate. Preserve integer I32 for 32-bit FLAC since float cannot represent every signed 32-bit value. The proposed five Phase 0 suites are PcmRingTest, StreamNegotiatorTest, EngineCoordinatorTest, UnityBypassBitIdentityTest and DownResampleGateTest. Capture AudioFlinger and audio policy for the same playing session before claiming DEVICE-VERIFIED playback. Physical DAC output remains UNVERIFIED.
