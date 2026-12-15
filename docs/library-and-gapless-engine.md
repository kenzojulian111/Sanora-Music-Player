# SONORA library scanning and gapless playback

## Library scanning

`FlacLibraryScanner` keeps SAF content URIs and traverses only saved trees. It reads FLAC STREAMINFO and Vorbis comments, caches embedded artwork byte ranges, and stores sample rate, bit depth, channel count, duration, genre, ReplayGain, and embedded lyrics. A sidecar `.lrc` takes precedence over embedded lyrics while scanning. CUE image sheets are parsed against the source FLAC sample rate and total frame count, then represented as frame-bounded track rows that refer back to the source document.

Incremental scanning reuses metadata when the provider's nonzero modified timestamp and file size are unchanged. A full rescan bypasses that cache. Folder removal deletes the folder's indexed tracks and releases its persisted read grant; it does not delete source audio.

The startup gate is `trackCount == 0 && savedFolderCount > 0`. Existing libraries therefore load from Room without starting a routine SAF walk. Adding a saved folder explicitly enqueues a scan.

An earlier catalog had 481 tracks and 189 albums. The later v1.0 device run used a different catalog with 219 tracks and 159 albums. The December 13, 2026 verification log shows no scan start during the cached launch and local fixture playback session. This does not measure time to first render.

## Playback queue and frame handling

The session facade keeps one active queue index and passes CUE start/end frames in media item extras. For native FLAC files with the same rate, channel count and bit depth, `setNextTrack` preopens the next decoder and uses the native boundary to switch without replacing the output stream. Rate, depth or channel changes require a sequential engine reopen. The decoder and output consumer are serialized during seek, stop, and close. Direct PCM pauses and parks its writer around seek, flushes the `AudioTrack`, resets the playback-head epoch, and resumes from the requested source frame.

Shuffle leaves the active queue prefix in place and only shuffles items after the current track. Shuffle and repeat cancel the preopened decoder while it is still pending. Once the decoder starts buffering the next item, the transition takes priority and the current stream stays open.

## Lyrics persistence and current verification

Room schema version 6 adds a composite-key cached_lyrics table with raw lyrics, serialized Romaji lines and cachedAt. On the local lyrics view, enabling 文A reuses a matching local cache or generates and writes it. Existing Room data is preserved by the 5→6 migration; schema export is in app/schemas/com.sonora.data.LibraryDatabase/6.json.

The v1.0 instrumented tests check concurrent provider writes, word timing, offline readings and gesture interactions. See [Redmi test results](qa-and-performance-report.md) for the tested configuration.

## Diagnostics and verification boundaries

Signal Path shows source, actual client stream and platform route separately. On the Redmi speaker, a 96 kHz FLAC reached a 48 kHz client via the internal sinc converter. Direct PCM describes the AudioTrack backend. It cannot establish hardware mixer bypass on its own. See [output policy](universal-audio-architecture.md).
