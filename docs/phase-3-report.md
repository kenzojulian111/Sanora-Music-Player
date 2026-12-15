# Phase 3 · 15 December 2026

| Scope | Result |
| --- | --- |
| Room 7 → 8 | DEVICE-VERIFIED on Redmi 2312DRA50G. LibraryMigrationTest used MigrationTestHelper with a copy of the Phase 0 database. All 11 existing table snapshots matched, including 219 tracks and 156 albums. Both imported tables started empty. The initial serializer linkage error was resolved by packaging room-migration in debug. |
| Public Spotify import | DEVICE-VERIFIED. PublicPlaylistLiveTest imported 50 entries from Today’s Top Hits via the public embed without Spotify login. Room returned all 50. Larger playlists may expose only a subset. ISRC enrichment uses optional MusicBrainz lookups and is disabled by default. |
| Matching | UNIT-VERIFIED. Local FLAC, Qobuz ISRC before title, ATV filtering, failure handling and TTL. The device test used synthetic local metadata for the first imported row. |
| UI | BUILD-VERIFIED. Imported playlists, source labels, progress and retry. Interactive playback from the UI remains UNVERIFIED. |
| Remote audio | UNVERIFIED. No live Qobuz credentials used. YTM matching is injectable for tests only. No private Google session extraction. |

Device log from SonoraImportQA

    rows=50 [{"step":"local","outcome":"MATCH"}]
    [{"step":"local","outcome":"MISS"},{"step":"qobuz_title","outcome":"UNAUTH"},{"step":"ytm_atv","outcome":"UNAUTH"},{"step":"resolution","outcome":"NO_SOURCE"}]

The second pass removed the synthetic candidate. No user files were deleted. This checks selection and does not establish actual sound or remote failover. Full playback gate remains UNVERIFIED.

Build with -PisolatedQa=true :app:assembleDebug :app:assembleDebugAndroidTest for com.sonora.streamingqa. Run com.sonora.data.LibraryMigrationTest and com.sonora.data.PublicPlaylistLiveTest with AndroidJUnitRunner on that package. The migration fixture is a private local test asset. Keep it out of source control.

The standard build uses com.sonora and was checked separately. 96 app and 37 core-audio JVM tests passed.
