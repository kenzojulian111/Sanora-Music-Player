# SONORA 1.2 progress

The [engineering roadmap](SONORA-Update-1.2-Engineering-Roadmap.md) defines the phases and exit criteria. Each phase has a separate commit on main. [Changelog](CHANGELOG_1.2.md) records implementation and evidence for each checkpoint.

| Phase | Evidence | Status |
| --- | --- | --- |
| 0 · Audit and baseline | [Inventory](BASELINE_AUDIT.md), [ownership](ARCHITECTURE.md), [build](baseline/build.md), [storage](baseline/storage.md), [device](baseline/device.md) | BUILD-VERIFIED and UNIT-VERIFIED. Live backup and speaker DEVICE-VERIFIED |
| 1 · Routing | [Audio routing](AUDIO_ROUTING.md), [test matrix](audio-validation/PHASE_1_ROUTE_MATRIX.md), [known limits](KNOWN_LIMITATIONS.md) | IMPLEMENTED, BUILD-VERIFIED, UNIT-VERIFIED. Speaker DEVICE-VERIFIED. External routes UNVERIFIED |
| 2 · Playback integrity | [PCM](PCM_DATA_CONTRACT.md), [ownership](AUDIO_INTEGRITY.md), [validation](audio-validation/PHASE_2_INTEGRITY.md) | BUILD-VERIFIED, UNIT-VERIFIED. Device checks pending Phase 13 |
| 3 · DSP | [Processing order](DSP_AND_EQ.md), [measurements](audio-validation/PHASE_3_RESAMPLER.md) | BUILD-VERIFIED, UNIT-VERIFIED. Device checks pending Phase 13 |
| 4 · EQ and AutoEQ Studio | [Profile editor and solver](DSP_AND_EQ.md) | BUILD-VERIFIED, UNIT-VERIFIED, Redmi smoke tested |
| 5 · Signal Path | [Evidence and export](AUDIO_PIPELINE.md) | BUILD-VERIFIED, UNIT-VERIFIED. EQ slot integrated |
| 6 · Design system | [Glass, reduced effects and Redmi measurements](DESIGN_SYSTEM.md) | Implemented · frame budget follow-up |
| 7 · Navigation and mini-player | Saved routes, gesture arbitration and accessibility actions | Implemented · 7 Redmi checks passed |
| 8 · Now Playing | Three layouts, animated Vinyl, saved selection and orientation | Redmi and forced-size UI checks passed. Frame timing needs more profiling. |
| 9 Library and queue | PlaybackConnection and SonoraSessionPlayer preserve duplicate entry IDs. Reorder tested on Redmi. | Partial. Verify permission loss, duplicate scans and migration against the archived baseline. |
| 10 Lyrics | Room v7, Japanese reading modes and separate overrides. Concurrent cache and override test passed. | Partial. Cache language/version metadata, ambiguous names and provider review remain open. |
| 11 Background | Session metadata, artwork cache, focus, wake lock and transport actions | Partial. Repeat screen-off, lockscreen artwork, process recovery and thermal checks on this build. |
| 12 Connected services | Settings offers external handoff and opt-in Android session controls with Vinyl and Poster | Partial. Provider login, search and integrated playback remain open. |
| 13 Release qualification | Device, performance and release checks | Pending |

## Audit against engineering exit criteria

The phase numbers identify implementation checkpoints. Phase 5 landed before Phase 4. The following checks remain open even where an earlier build passed.

| Phase | Evidence reviewed | Remaining checks |
| --- | --- | --- |
| 1 | OutputNegotiation, route matrix and requested versus actual stream diagnostics | Wired, Bluetooth and USB route changes on real endpoints |
| 2 | DecoderCore and EngineCoordinator ownership and seek generation tests | Repeated background interruptions and extended decode stress |
| 3 | DSP bypass vectors and host resampler measurements | Sustained CPU and callback cost on the target phone |
| 4 | Equalizer tests and short device A/B trials | Plot tolerance and persistence across multiple physical routes |
| 5 | PipelineReport and the four visible Signal Path stages | Compare snapshots during real route fallback and verify exported PNG |
| 6 | Shared glass, palette and reduced effects | Frame budget and text contrast across artwork |
| 7 | Dock, interrupted gestures and navigation tests | Manual accessibility review and navigation during extended playback |
| 8 | Three player themes and forced portrait and landscape tests | Frame times during reflow and visual review of interrupted animation |

## Phase 12 scope

Settings presents Qobuz, Spotify, YouTube Music and Apple Music. Open launches the installed provider. Get app opens its store listing. Authentication and subscription checks remain in that app. There is no SONORA provider authentication, catalogue search, playlist sync or streaming entitlement in this build. The requested in-app login, search and playback workflow is still pending provider-specific SDK, registration, subscription, branding and playback permission review.

After Android notification access is enabled, Control selects an external media session for the visible settings panel. SONORA uses session-reported titles, artwork, playback state and advertised transport controls. No external audio enters the FLAC engine. No provider token, notification content or listening history is persisted. Disconnect clears the selection. Revoke the system permission separately in Android settings. The device test covered the handoff panel and access entry point only. Live provider transport, permission revocation and Qobuz installation remain unverified.
