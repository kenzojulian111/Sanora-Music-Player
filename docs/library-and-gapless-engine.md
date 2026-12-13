# SONORA library scanning and gapless playback

## Library scanning

`FlacLibraryScanner` keeps SAF content URIs and traverses only saved trees. It reads FLAC STREAMINFO and Vorbis comments, caches embedded artwork byte ranges, and stores sample rate, bit depth, channel count, duration, genre, ReplayGain, and embedded lyrics. A sidecar `.lrc` takes precedence over embedded lyrics while scanning. CUE image sheets are parsed against the source FLAC sample rate and total frame count, then represented as frame-bounded track rows that refer back to the source document.

Incremental scanning reuses metadata when the provider's nonzero modified timestamp and file size are unchanged. A full rescan bypasses that cache. Folder removal deletes the folder's indexed tracks and releases its persisted read grant; it does not delete source audio.

The startup gate is `trackCount == 0 && savedFolderCount > 0`. Existing libraries therefore load from Room without starting a routine SAF walk. Adding a saved folder explicitly enqueues a scan.

The verified Redmi library contains 481 tracks and 189 albums. The December 13, 2026 verification log shows no scan start during the cached launch and local fixture playback session. This does not measure time to first render.

## Playback queue and frame handling

The session facade keeps one active queue index and passes CUE start/end frames in media item extras. For matching-rate/channel native FLAC files, `setNextTrack` preopens the next decoder and uses the native boundary to switch without replacing the output stream. Rate or channel changes require a sequential engine reopen. The decoder and output consumer are serialized during seek, stop, and close. Direct PCM pauses and parks its writer around seek, flushes the `AudioTrack`, resets the playback-head epoch, and resumes from the requested source frame.

Shuffle leaves the active queue prefix in place and only shuffles items after the current track. Shuffle and repeat cancel the preopened decoder while it is still pending. Once the decoder starts buffering the next item, the transition takes priority and the current stream stays open.

## Lyrics persistence and current verification

Room schema version 6 adds a composite-key cached_lyrics table with raw lyrics, serialized Romaji lines and cachedAt. On the local lyrics view, enabling 文A reuses a matching local cache or generates and writes it. Existing Room data is preserved by the 5→6 migration; schema export is in app/schemas/com.sonora.data.LibraryDatabase/6.json.

On December 13, 2026, core audio assemble/tests, app assemble/tests, app lint and prototype lint passed. Lint reported zero errors, 38 warnings for app and 6 for prototype; remaining items include dependency/target recommendations, Compose/API advisories and prototype manifest metadata. The freshly built APK installed on Redmi 2312DRA50G after a retry and opened Home with local tracks visible; the captured log window contained no fatal exception or scan-worker message. A screenshot is saved at docs/screenshots/sonora-prompt2-redmi.png. The device would not execute sqlite3 under run-as, so the exact track count and migration table contents were not independently verified. The device session did not exercise lyrics caching or native FLAC playback.

## Diagnostics and verification boundaries

Signal Path presents three distinct reports: source file metadata, actual client stream configuration, and platform-reported route/hardware values. `XRuns`, starvations, decode errors, session ID, sharing mode, and route identifiers are shown when the platform exposes them. These reports describe software-observed configuration and do not independently verify physical DAC behavior.

Direct PCM requires the source's exact sample rate and an integer format reported as direct-supported. Unsupported direct rates currently fail playback rather than being resampled. Auto retries with Direct PCM only when the AAudio open itself fails.
