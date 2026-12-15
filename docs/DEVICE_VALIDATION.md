# Redmi 2312DRA50G · 1.2-rc1 · 15 December 2026

> This run covers Room 6 → 7. See [library upgrades](README.md#library-upgrades) for the schema 8 test scope.

Installed com.sonora 1.2-rc1 debug with adb install -r after stopping the prototype. One cold launch took 1,790 ms total and 1,796 ms wait. Room opened an isolated copy of the saved v6 database, upgraded to v7 and passed integrity checks. Counts matched for tracks, folders, favorites, history, playlists, playlist_tracks, playback_events and cached_lyrics. ReadingOverride started empty. Row contents were not individually compared.

The Vinyl UI test used generated cover art and 24-bit 96 kHz metadata. Captures at 360 × 760 and 760 × 360 dp showed the entire disc and Hi-Res mark. Assertions check square bounds and portrait separation from the badge.

## Native playback

NativeRouteTest uses `test-qa<rate>.flac` in the app cache. Auto selected shared AAudio. AudioFlinger showed a 96 kHz client and 48 kHz speaker mixer. The source badge describes the file. Physical bit-perfect output is unverified.

| FLAC | Requested and actual client Hz | Encoding | Hardware Hz | XRuns | Starvations |
|---|---:|---|---:|---:|---:|
| 16-bit | 44100 | I16 | 48000 | 0 | 0 |
| 24-bit | 48000 | I24 | 48000 | 0 | 0 |
| 24-bit | 192000 | I24 | 48000 | 0 | 0 |
| 24-bit with rapid seeks | 96000 | I24 | 48000 | 35 | 0 |

The stress sequence issued 99 randomized seeks with 30 ms delays and a final 30 s seek. Playback advanced into the 31–33 s window with a new generation. The test checks recovery and logs counters. The 35 XRuns require investigation. Separate short 96 kHz EQ runs on Direct PCM and AAudio each logged zero XRuns and starvations.

MediaSession reported PLAYING over 65 seconds with progress advancing across display state changes. Continuous 60 s screen-off endurance remains unverified. A partial audio wake lock was present during playback. One PSS sample was 136,581 KiB. USB charging prevents a useful drain estimate. Aggregate debug gfxinfo showed 304 janky frames of 1,428 (21.29%) and p95 200 ms. This mixed sample includes startup and diagnostics. A controlled Now Playing benchmark remains open.

Wired, USB DAC, Bluetooth, route changes, long soak, isolated CPU and thermal measurements, and audible continuity remain unverified.
