# SONORA 1.2 engineering changes

## 1.2.1 · source snapshot `8966b6e`

The app declares version code 4. Room schema 8 adds imported playlists and tracks. Search includes [provider destinations](STREAMING_INTEGRATIONS.md). See the [documentation index](README.md) for the scope of migration and device evidence.

## Phase 13 · 15 December 2026

Vinyl now keeps the portrait disc inside the artwork area and shows the Hi-Res mark for qualifying sources in both orientations. Added physical-device rate and seek coverage. See [QA results](QA_REPORT.md) and [Redmi measurements](DEVICE_VALIDATION.md) for the open release checks.

## Motion review and phases 9 through 12

The [motion specification](SONORA-Motion-Design-Specification.md) guides the UI. Play and pause share a 165 ms icon morph. Dragging a slider takes priority over animated progress. Artwork and metadata transition independently. Vinyl accelerates to one revolution per 1.8 seconds and coasts to a stop on pause. The tonearm lifts during track replacement. Album cards share their cover with detail pages. Lyrics, queue elevation, EQ curves and Signal Path stages use short transitions.

The public checkout passed debug assembly, 77 app and 34 core JVM tests. App lint reported zero errors and 19 warnings. The matching debug and instrumentation APKs installed over the existing Redmi 2312DRA50G installation. All 20 PlaybackUiTest cases passed in 73.023 seconds. A single cold launch took 1693 ms according to am start -W. No sustained refresh-rate claim follows from these UI tests. Direct record scrubbing, needle dragging and continuous shared bounds across Activity recreation remain outside this pass.

## Phase 8 — Now Playing layouts

- Swipe between Default, Vinyl and Poster in the layout dialog. Apply saves the choice locally. Cancel leaves playback and the saved choice alone.
- The record label rotates during playback while the player is resumed. The arm moves on play and pause. Reduced effects stop decorative rotation. The preview uses a stationary record.
- The landscape header and both panes share the same cutout-safe width. The full disc sits below the header. The right pane scrolls on short displays. Manual rotation is temporary on supported phones.
- Redmi 2312DRA50G debug verification used a silent 24-bit 96 kHz FLAC fixture with placeholder art. Checked portrait and landscape, selection across restart and playback progress across rotation. Six targeted UI tests passed, including theme selection and wide header bounds. App and core unit tests passed (77 + 34). App lint reported 19 warnings and no errors.
- Debug gfxinfo reported 229 janky frames out of 1,306 (17.53%, p95 48 ms) during startup and rotation. A separate steady Vinyl sample reported 0 of 2,224 by the current metric (legacy 48.29%, p95 26 ms). These samples do not establish sustained 120 Hz.

## Phase 7 · Navigation and mini-player

Home, Library, Albums and Search keep their own saved root state. Switching tabs clears the detail stack. Back unwinds the actual visited pages, then returns to Home. Reopening a page already on the stack pops to it. No new external deep links are registered.

The mini-player and Now Playing observe the same session state. Tap or pull up to expand. The close control or a downward drag returns to the dock. Horizontal track changes require 72 dp of travel and horizontal dominance throughout the gesture. Previous is also available as an accessibility action. Cancellation settles interrupted pulls. Saved state includes the open player and active panel.

Redmi 2312DRA50G passed seven Compose checks covering dock navigation, state restoration at 17 seconds, diagonal swipes, tab reversal, scrubbing, artwork drag, queue reordering and lyrics scrolling. The tests use controlled playback state. The debug build passed 77 app and 34 core unit tests. Lint reported zero errors and 19 existing warnings.

## Phase 6 · Design system

Shared glass tokens, scalable dock controls, artwork sampling cache and a persistent Reduced effects setting. See [design notes](DESIGN_SYSTEM.md).

## Phase 4 · 14 December 2026

Following 64cde9e, [AutoEQ Studio](DSP_AND_EQ.md) adds a 15-band editor, measurement import, offline solver, profile slots, APO exchange and hold-to-bypass. No new dependencies or database migrations.

The debug build passed with 77 app and 34 core JVM tests. Lint reported 0 errors and 19 existing warnings. Host C++ vectors passed. Both EqualizerDeviceTest cases passed on Redmi 2312DRA50G, covering tab navigation, shelf selection, gain editing, profile persistence and live A/B. For the optional live test, place an eight-second stereo 24-bit 96 kHz FLAC at cache/eq-fixture.flac in the debug app. The test used a 440 Hz tone at −80 dBFS and restored the selected profile.

| Client | Rate | Frames before and after six A/B changes | XRuns | Starvations |
| --- | --- | --- | --- | --- |
| Direct PCM | 96000 Hz | 23040 → 72960 | 0 | 0 |
| AAudio | 96000 Hz | 15360 → 65280 | 0 | 0 |

Both sessions retained the seek generation and session ID. These short runs measure client playback only. Hardware bypass, acoustic matching and sustained load remain unverified.

## Phase 5 · 14 December 2026

Following c6887dd, [Signal Path](AUDIO_PIPELINE.md) adds live renderer evidence, separate signal stages and a PNG export. Phase 4 remains pending. No dependency or schema changes. All 105 JVM tests passed. Android instrumentation was compiled for Phase 13.

## Phase 3 · 14 December 2026

Following 4854f25, AAudio and AudioTrack share the [DSP core](DSP_AND_EQ.md). Device profiles add an optional dither flag, off by default. No database or dependency changes. Native EQ coefficients and combined headroom are tested. The editor belongs to Phase 4.

All 103 JVM tests passed. App lint recorded 19 warnings and zero errors. The host native suite passed alongside four conversion benchmarks. Device measurements remain scheduled for Phase 13.

## Phase 2 · 14 December 2026

Following d2e250c, native FLAC validates metadata and frame continuity, separates corrupt input from EOF, protects seek generations and records callback timing. Playback ownership now covers service replacement, transient focus loss and interrupted opens. Signal Path exposes the native report. No dependency or library schema changes.

Next comes conditional DSP and downsampling.

## Phase 1 · 14 December 2026

This checkpoint follows Phase 0 commit b873376168529ca32e49ffc88e519eadfdb1484b. The Phase 1 commit containing this entry identifies the tested product files. The local working checkout also contains earlier unpublished changes. No dependency, database schema, library entry or account integration changed. Existing device preferences retain compatibility with previous route keys.

- HardwareAudioProfiler, PlatformRoutes and DeviceAudioProfileStore distinguish the routed endpoint from available devices and retain evidence for capabilities. StreamNegotiator and OutputNegotiation try source-rate PCM first and record rejection, downgrade and USB mixer results.
- The native and AudioTrack engines, JNI snapshots and Signal Path UI separate requests from observations. The C++ rate guard rejects upsampling. ProviderRead, ProviderInput and DecoderCore bound stalled reads and isolate canceled workers from the active decoder.
- EngineCoordinator, SonoraSessionPlayer and PlaybackService preserve the playback head across route changes, revoke stale play commands, publish final diagnostics and tie wake intent to active playback. The prototype closes old native engines on IO.

The same wrapper tasks completed in 1 minute 8 seconds with 95 JVM tests passing and no failures or skips. App lint returned 0 errors and the same 19 warnings. The local log is `tools/v12-final.log`. Gradle packaged unstripped native debug libraries in both phases. Windows native primitive tests passed. The route matrix separates simulated results from pending physical observations. Both Android native suites and 18 instrumentation tests passed. Built-in speaker playback, session correlation and partial wake lock release on pause were verified. External routes and candidate screen-off testing are deferred to Phase 13.

## Phase 0 · 14 December 2026

The audit, [architecture](ARCHITECTURE.md), [limitations](KNOWN_LIMITATIONS.md) and baseline records establish the starting point for the roadmap. This documentation checkpoint starts at public commit 39ff77e44dde929360766b576302036e07ff53c2. Production inputs, dependencies, database and user settings are unchanged.

The original build passed with 68 JVM tests, 0 failures and 0 skips. App lint returned 0 errors and 19 warnings. Build logs and hashes identify the frozen artifacts. Both archived databases passed host integrity and migration checks. After reconnection the device baseline confirmed a valid v6 backup and speaker playback.
