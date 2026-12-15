# Phase 0 storage audit

The [baseline audit](../BASELINE_AUDIT.md) records snapshot results and device status. The [library report](../library-and-gapless-engine.md) describes two historical catalogs, first 481 tracks and 189 albums, then 219 tracks and 159 albums. Both archived databases are version 5. Neither establishes the current library, Android grants, artwork usage or version 6 lyrics cache size.

## Room and migrations

[LibraryDatabase.get](../../app/src/main/java/com/sonora/data/LibraryDatabase.kt) opens a singleton through Room 2.8.4 using the application context. The file is `databases/sonora-library.db` under the app data directory, typically `/data/user/0/com.sonora/` for the primary user. The [v6 schema](../../app/schemas/com.sonora.data.LibraryDatabase/6.json) has identity hash `2c147fb1fdac97c3bd52ca06172a23b4`. The builder registers all five steps without destructive fallback.

| Step | Change |
| --- | --- |
| 1 → 2 | Create history, favorites, playlists and playlist_tracks if absent |
| 2 → 3 | Add genre and year to tracks, create playback_events with time and track indexes |
| 3 → 4 | Add discNumber, discTotal, replayGainAlbum and embeddedLyrics to tracks |
| 4 → 5 | Add addedAt to tracks with default zero |
| 5 → 6 | Create cached_lyrics keyed by trackId and providerId, indexed by trackId |

`LibraryDao` owns tracks, folders, the album and artist views, aggregate history, favorites, playlists, membership and lyrics. [PlaybackHistoryDao](../../app/src/main/java/com/sonora/data/history/PlaybackHistory.kt) owns individual events. Playback settings, profile, lyrics selections and device profiles use SharedPreferences (`sonora_playback_settings`, `sonora_local_profile`, `lyrics`, `audio_devices`).

**Host SQL check passed.** An in-memory Python check using SQLite 3.49.1 created databases from the v1, v2, v3 and v5 exports. For each it inserted a synthetic track, ran the remaining `execSQL` statements in order and compared columns, keys, defaults, indexes and views with a fresh v6 schema. All four paths matched, preserved the original track fields, returned one album and passed `PRAGMA integrity_check`. The v1 and v2 exports share a hash and already include the four v2 tables. There is no standalone v4 export. Opening a migrated copy through Android Room remains UNVERIFIED.

## Folder access and scanning

[MainActivity](../../app/src/main/java/com/sonora/MainActivity.kt) opens the system tree picker. [FlacLibraryScanner](../../app/src/main/java/com/sonora/data/FlacLibraryScanner.kt) takes a persisted read grant and stores the URI and display name in Room. Android owns the grant. Compare saved trees privately against persisted read permissions for this app and user, then query each root as the app. Report only saved, matched and readable counts. A saved row alone cannot establish access.

[PlayerViewModel](../../app/src/main/java/com/sonora/player/PlayerViewModel.kt) queues a startup SAF scan only for zero tracks and at least one saved folder. Adding a folder or refreshing schedules WorkManager. With audio permission these requests can include MediaStore first. SAF scans recurse for FLAC, prefer matching LRC over embedded lyrics and add CUE segments alongside the source. Incremental scans reuse rows when size and a positive modification time match. A full scan bypasses reuse.

Each source commits upserts and missing track deletions together. A failed tree query aborts before that tree commits, but a successful partial listing can prune valid rows. Explicit folder removal deletes indexed tracks and the folder, then attempts to release access. Related history, playlist and cache rows have no cascading foreign keys. Some errors log document URIs, so keep raw logs private.

## Cache measurements and recovery

- [ArtworkLoader](../../app/src/main/java/com/sonora/ui/ArtworkLoader.kt) has a 32 MiB memory LRU and trims disk files toward 256 MiB. Sum regular file lengths under `cache/sonora-artwork` to match Settings. These limits describe policy only.
- [OfflineLyrics](../../app/src/main/java/com/sonora/data/OfflineLyrics.kt) keeps each raw text plus optional Romaji payload below 1,800,000 bytes. On v6 count `cached_lyrics` rows and sum `length(CAST(rawLyrics AS BLOB)) + length(CAST(romajiJson AS BLOB))` with an empty total of zero. Report `tracks.lyrics` and `tracks.embeddedLyrics` separately. Text may repeat. Payload sizes exclude SQLite overhead.
- Count `tracks` and `AlbumEntity` on the same snapshot. Room groups by album and albumArtist. The [UI album key](../../app/src/main/java/com/sonora/ui/library/LibraryInsights.kt) substitutes artist when albumArtist is blank, so Settings may differ.

The manifest disables Android backup and [extraction rules](../../app/src/main/res/xml/data_extraction_rules.xml) exclude private data from cloud and device transfer. Settings → Export JSON saves playlists, membership, favorites, aggregate history and playback events. Import JSON merges version 1 records by ID in one transaction. Tracks, folders, preferences, grants, caches and audio are omitted.

Before any upgrade, preserve the private database with its matching WAL and any journal or SHM files while writers are stopped. Keep preferences separately. Store the files and checksums outside source control. On a disposable copy, use SQLite backup to produce a standalone database. Check integrity, user version, Room identity and aggregate counts. Test recovery in an isolated app profile with the matching APK stopped and no stale sidecars. Open the restored copy through Room and compare counts again. Reauthorize any missing trees through the picker. Keep the original installation and snapshot intact.
