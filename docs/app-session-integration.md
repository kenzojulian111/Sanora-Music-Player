# SONORA app and playback session integration

## App and service boundary

`MainActivity` hosts the Compose UI, requests audio-library permission, and wires SAF folder and backup document pickers. `PlayerViewModel` observes Room tracks, folders, play history, favorites, playlists, search results, scan work, replay analytics, and persisted playback preferences. `PlaybackConnection` connects to the `MediaSession` in `PlaybackService` with a `MediaController`; UI transport actions go through the session instead of calling an audio renderer directly.

`PlaybackService` constructs `SonoraSessionPlayer` and `EngineCoordinator`, handles audio focus and `ACTION_AUDIO_BECOMING_NOISY`, and records meaningful play events. `SonoraSessionPlayer` maps local `Track` entries and CUE frame bounds to Media3 `MediaItem`s, exposes queue/repeat/shuffle commands, and schedules native gapless pre-open when enabled.

## Backend and routing settings

The stored native backend preference is `Auto`, `AAudio`, or `DirectPcm`. Auto tries the negotiated Direct PCM and AAudio candidates in [format and rate order](universal-audio-architecture.md). Force Media3 is a separate diagnostic setting for non-native comparison. The settings and Signal Path surfaces show the selected backend and the latest source/client/platform diagnostics. A backend change reopens a native source and seeks to the reported current position.

FLAC selection checks session MIME and filename hints, obtains the SAF display name for opaque URIs, then checks resolver MIME and finally the `fLaC` stream signature. The same selection applies to pre-open. Recognized FLAC is assigned to the native decoder unless Force Media3 is selected. Sources without a FLAC match go to Media3.

## Queue and history behavior

The session preserves the active item during shuffle and drag reordering. Queue changes and repeat toggles can cancel the preopened decoder while it is still pending. If the decoder already started buffering the next track, that transition plays out and the updated repeat policy applies afterward. Listening totals are written to Room by the service history writer, and replay views derive yearly and all-time summaries from local playback events.

## Lifecycle and offline lyrics cache

The controller position ticker is now started with Lifecycle.repeatOnLifecycle(STARTED) from MainActivity. It publishes every 100 ms during playback. Media3 events handle idle changes such as a seek or a track change. The ticker suspends when the Activity stops. The playback service, native engine and MediaSession remain independent of this UI ticker. The hardware volume poll in Now Playing uses the same started-state lifecycle boundary.

Room schema version 6 adds cached_lyrics, keyed by (trackId, providerId), with the raw lyric payload, Romaji JSON and cache timestamp. The provider sheet offers local lyrics, LRCLIB, LyricsPlus, BetterLyrics, BetterLyrics Portato, Unison, KuGou and Genius. The app stores successful responses per provider and reuses matching Romaji offline. A local source change invalidates its cached payload. Remote searches require network access.

On December 13, 2026, the updated APK installed on Redmi 2312DRA50G and opened to Home with local track rows visible. The collected log window had no fatal exception or scan-worker message. The device's run-as environment would not execute sqlite3, so the exact Room row count and direct migration contents were not independently queried.

## Local data and backup

Room stores track metadata, persisted SAF folder grants, favorites, playlists, aggregate play counts/listening time, and timestamped playback events. SAF backup export/import writes playlists, favorites, aggregate history, and playback events as local JSON. It does not copy audio files or SAF permissions.

The initial scan policy schedules a scan only when the track table is empty and at least one saved folder exists. Adding a folder schedules a scan immediately. Manual incremental and full rescans use unique WorkManager work and scanner `lastModified`/file-size cache checks. Routine activity resume only refreshes permission state.
