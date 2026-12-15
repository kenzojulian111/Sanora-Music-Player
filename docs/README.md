# SONORA documentation

The [app configuration](../app/build.gradle.kts) at `8966b6e` declares **1.2.1 (4)**, minimum API 26 and target API 36. The latest [Phase 13 QA report](QA_REPORT.md) covers **1.2-rc1 (2)**. Its test counts, checksums and release hold apply to that candidate. Release qualification for 1.2.1 is unverified here.

## Where to start

| Question | Read |
| --- | --- |
| What changed and what remains open? | [Progress](UPDATE_1.2_ROADMAP.md), [changelog](CHANGELOG_1.2.md), [limitations](KNOWN_LIMITATIONS.md) |
| How does audio reach the device? | [Routing](AUDIO_ROUTING.md), [PCM contract](PCM_DATA_CONTRACT.md), [integrity](AUDIO_INTEGRITY.md), [DSP and EQ](DSP_AND_EQ.md), [Signal Path](AUDIO_PIPELINE.md) |
| Which features are implemented? | [Connected services](STREAMING_INTEGRATIONS.md), [lyrics](LYRICS_AND_ROMAJI.md), [design system](DESIGN_SYSTEM.md) |
| What was measured? | [RC device results](DEVICE_VALIDATION.md), [route matrix](audio-validation/PHASE_1_ROUTE_MATRIX.md), [integrity tests](audio-validation/PHASE_2_INTEGRITY.md), [resampler measurements](audio-validation/PHASE_3_RESAMPLER.md) |
| What was proposed? | [Engineering roadmap](SONORA-Update-1.2-Engineering-Roadmap.md), [motion specification](SONORA-Motion-Design-Specification.md), [streaming proposal](streaming.md) |
| What predates the candidate? | [v1.0 tests](qa-and-performance-report.md), [baseline audit](BASELINE_AUDIT.md), [build](baseline/build.md), [storage](baseline/storage.md), [device](baseline/device.md) |

## Library upgrades

[LibraryDatabase](../app/src/main/java/com/sonora/data/LibraryDatabase.kt) registers consecutive migrations through [schema 8](../app/schemas/com.sonora.data.LibraryDatabase/8.json). The [baseline migration table](baseline/storage.md) covers versions 1–6.

| Upgrade | Change | Evidence |
| --- | --- | --- |
| 6 → 7 | Adds `ReadingOverride` for per-track readings | RC device checks compared counts and integrity. Individual rows were not compared. |
| 7 → 8 | Adds `imported_playlists` and `imported_playlist_tracks` with unique positions per playlist and cascading deletion | The [instrumentation test](../app/src/androidTest/java/com/sonora/data/LibraryMigrationTest.kt) compares rows and checks that both new tables start empty. It skips when the local v7 fixture is missing. |

For 1.2.1, record the build and device alongside migration results from isolated v5, v6 and v7 copies. Report skipped fixtures separately from passes. Compare saved rows, Room schema validation and SQLite integrity after each upgrade.

## Device checks to repeat on 1.2.1

- Repeat the RC rapid-seek sequence and record XRuns during seeks and steady playback separately. The RC recovered with 35 XRuns and zero ring starvations. The cause remains open.
- Measure Now Playing on a release-like build with startup, rotation and diagnostics timed separately. The RC mixed debug sample had a 200 ms frame-time p95.
- Check wired, Bluetooth and USB transitions, continuous screen-off playback and provider playback. Report client rate, mixer rate and physical output evidence separately.
