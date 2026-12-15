# SONORA Android UI roadmap

The [UI blueprint](sonora-blueprint.md) defines each screen and how it connects to local playback. This roadmap tracks work since December 13, 2026. The device test history below records the results for each phase.

## Implementation phases

| Phase | Focus | Status |
|---|---|---|
| 1 | Liquid Glass and backdrop renderer | Complete |
| 2 | Floating navigation and mini-player | Complete |
| 3A | Player gestures, springs, and release velocity | Complete |
| 3B | Cover transitions between the mini-player and Now Playing | Complete |
| 4A | Now Playing layout and typography | Complete |
| 4B | Dynamic backdrop, palette, and artwork gradients | Complete |
| 5 | Elastic seek and volume sliders | Complete |
| 6 | Queue, drag to reorder, and collapsible controls | Complete |
| 7A | Staggered lyric animation, blur, glow, and stable line wrapping | Complete |
| 7B | Word timing, Romaji, and lyrics providers | Complete |
| 8A | Home | Complete |
| 8B | Library, Albums, and Search | Complete |
| 9 | Album and playlist details | Complete |
| 10A | Signal Path visualization | Complete |
| 10B | Replay, Profile, and Settings | Complete |
| 11 | Performance, battery, GPU, and audio stability | Complete |
| 12A | Tab selection, motion direction, and animation interruption | Complete |
| 12B | Drag from the dock, cover motion, and release velocity | Complete |
| 12C | Sticky Play button, Queue, and lyric focus | Complete |
| 12D | Redmi benchmarks | [Results and outstanding targets](qa-and-performance-report.md) |

## Version 1.0 on Redmi

Albums containing FLAC tracks at 24-bit and 96 kHz or higher display a Hi-Res badge on the cover. Albums that also contain tracks of other quality levels carry a MIX badge. The filter found 14 albums during testing. Signal Path reports the output route separately.

During synced lyrics playback, the controls slide down after five seconds without touch input. The first tap restores the controls without seeking. Manual scrolling pauses tracking and sharpens the text. Tap **Follow** to return to the active line. See [focus mode with Romaji](screenshots/sonora-v1-lyrics-redmi.png).

## Component implementation

Paths are relative to the [SONORA UI directory](../app/src/main/java/com/sonora/ui/).

| Phase | Area | Behavior and implementation |
|---|---|---|
| 1 | Liquid Glass | `components/LiquidGlass.kt` and `components/backdrop/` capture content beneath the dock. Blur starts at API 31 and the lens at API 33. Older versions use a dark tint. |
| 2 | Navigation | `GlassPillMotion.kt` and `GlassSelectionPill.kt` handle spring motion, deformation, drag, haptics, and the active lens. `SonoraAppScaffold.kt` retains Home, Library, Albums, and Search. |
| 2 | Mini-player | `MiniPlayerGestures.kt` and `GlassNowPlaying` handle press animations, fading at clipped title edges, and buffering feedback. Swipe in either direction to skip one track or drag up to open the player. |
| 3 | Player transitions | `PlayerSheetMotion.kt` combines drag from the mini-player, release velocity, and spring motion. The cover moves from the measured thumbnail position to full size and back. |
| 4A | Now Playing | The 20 sp title and 18 sp artist alternate scrolling. The player supports text transitions, local favorites, and a menu. Cover height adapts to the space the controls need. The technical badge and Signal Path use SONORA diagnostics. |
| 4B | Artwork colors | `ArtworkPalette.kt` and `PlayerBackdrop.kt` sample local covers, animate backdrop changes over 550 ms, apply opacity gradients, and use neutral colors when tinting is off. |
| 5 | Seek and volume | `PlayerSliders.kt` serves the player, Queue, and Lyrics. A Compose spring tracks the engine position. Elasticity at both ends is purely visual. Seek and Android media volume changes take effect on release. |
| 6 | Queue | `QueueCanvas` uses session indices to distinguish duplicate tracks, scrolls at the edges, and sends one command on release. Queue changes cancel an active drag. |
| 7A | Lyrics | Staggered motion, glow, blur, and pause dots. `SyncedLine.kt` keeps words in place with a fixed layout and layer scaling. Long pauses in standard LRC remain estimates. |
| 7B | Word timing and Romaji | Highlights follow word timestamps from Enhanced LRC, LyricsPlus, or TTML. LRC without word timing uses line highlights. Room caches Romaji and provider selections. |
| 8A | Home | Top Picks snaps to card starts, prioritizes named releases with covers, and selects Hi-Res tracks from metadata. Recents has four rows, 44 dp covers, playback indicators, and long-press menus. Show all opens Albums. |
| 8B | Library | The screen has 54 dp links, gold icons, local counts, Room stats, and a horizontal playlist shelf. Liked Music comes first, followed by pinned playlists, other playlists, and New playlist. |
| 8B | Albums and CUE | The two-column grid shares album cards with Home through `ShelfCards.kt`. Format badges use colors from the artwork, darkened for monochrome covers. |
| 8B | Search | Filters include All, Songs, Albums, Artists, and Playlists. All shows three shortcuts per group and song results. Tap a group heading for all matches. Room’s song query handles genres. |
| 9 | Albums and playlists | `library/CollectionDetailScreen.kt` uses an artwork palette, a sticky Play button, and the SONORA collage. |
| 10A | Signal Path | `nowplaying/SignalPathSheet.kt` displays three stages and badges from SONORA diagnostics. A 96 kHz stream alone cannot establish mixer bypass. |
| 10B | Replay | `replay/ReplayScreen.kt` offers a gold year selector, stats, and local PNG export. Dynamic export palettes remain open. |
| 10B | Profile and Settings | `profile/ProfilePopoverSheet.kt` and `settings/SettingsScreen.kt` use SONORA surfaces with edge highlights and rounded corners. |
| 11 | Testing | Review the results below before concluding that motion and memory use meet their targets. |

## Integration boundaries

Compose sends commands through `PlayerViewModel` and the SONORA session. UI actions use local track IDs. Room stores the library, listening history, playlists, and lyrics. `EngineCoordinator`, `SonoraSessionPlayer`, and `PlaybackService` handle playback.

## Phases 6–8B on Redmi 2312DRA50G

- On December 13, 2026, the debug app and test APKs built successfully. All 49 app unit tests passed. App lint reported 0 errors and 18 warnings. Both APKs were installed as in-place updates. A single cold start after testing took 1,568 ms.
- All 14 instrumentation tests passed in 30.324 seconds. Tests used sample data and covered Queue indices, one command on release, synced lyrics, manual scrolling, cached word timing, and opening the fourth album and a playlist from Search filters. This run did not measure remote lyrics retrieval or the percentage of slow frames.
- [Home](screenshots/sonora-phase8-home-redmi.png) showed the spiral and a 24-bit/96 kHz spotlight. Library listed 219 songs, 159 albums, 101 artists, 1 folder, and 0 CUE albums. This collection could not demonstrate a populated CUE album.
- [Albums](screenshots/sonora-phase8-albums-redmi.png) showed 16-bit and 24-bit badges. The [grid position](screenshots/sonora-phase8-scroll-redmi.png) survived a round trip to Library. [Search](screenshots/sonora-phase8-search-redmi.png) found the album and song GHOST. Switching tabs preserved the Albums filter and query. The Playlists filter showed an empty state for the same query.

## Phases 4A, 4B, and 5 on Redmi 2312DRA50G

- The debug app and test APKs built successfully. All 45 app unit tests passed. App lint reported 0 errors and 18 warnings in configuration, dependencies, and the manifest. Installation used an in-place update. All 10 device tests passed in 23.995 seconds. A single cold start after testing took 1,683 ms.
- [Now Playing](screenshots/sonora-phase4-player-redmi.png) showed GHOST in stereo FLAC at 24-bit, 96.0 kHz, and 3101 kbps. The device reported Wired Headset and Platform Mixer. An opaque base kept Home text hidden during palette changes. A white cover used a neutral backdrop. A device test also checked badge text contrast on a cyan palette.
- The [seekbar during a drag](screenshots/sonora-phase5-seek-redmi.png) grew thicker and showed a position preview. Dragging past the end of the track sent one seek command on release. After a manual seek from 0:12 to 2:09, MediaSession reported 129,744 ms while paused. After the next drag, the position stayed at 1:01 through opening and closing Queue.
- With a wired headset connected, the volume slider changed `STREAM_MUSIC` from 106 to 81 and back to its initial value of 106 out of 150. GPU and long-term stability measurements were scheduled for phase 11.

## Phases 3A and 3B on Redmi 2312DRA50G

The previous debug build succeeded. All 8 device tests passed in 21.434 seconds, including partial drags, direction reversals, cover geometry, and playback position restoration. Motion tests used sample data.

## Phase 2 on Redmi 2312DRA50G

Phase 2 followed section 7 of the [UI blueprint](sonora-blueprint.md). The dock combines a 54 dp mini-player and 58 dp navigation bar with a 6 dp gap. Content stays visible underneath. On API 33+, the selection lens uses glass and icon layers during motion. List screens use the measured dock height, including system navigation, scan status, and the mini-player. The mini-player reads progress directly from lifecycle-aware playback state.

- The debug app, test APK, unit tests, and lint checks completed successfully. All 44 unit tests passed. Lint reported 0 errors and 18 warnings.
- After updating both APKs, two consecutive device runs passed all 7 tests in 20.978 and 16.148 seconds. Scaffold tests used sample data to check all four tabs, transport buttons, short drags, expansion, and a position of 0:17 after reopening. Cold starts after the runs took 1,579 ms and 1,770 ms respectively.
- A manual check with GHOST in 24-bit/96 kHz FLAC showed the [dock over bright and dark artwork](screenshots/sonora-phase2-dock-redmi.png). Swiping from Home to Albums, dragging the mini-player up, then dragging the cover down restored the Albums scroll position. The screen showed Wired Headset and Platform Mixer.
- Phase 3 covered `PlayerSheetMotion` and cover transitions. Controlled GPU profiling remained scheduled for phase 11. This phase did not include hands-on testing below API 33.

## Initial verification before phase 2

From the SONORA root, run `.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug`. On the Redmi, use `adb install -r` for each APK to preserve user data, then run `adb shell am instrument -w com.sonora.test/androidx.test.runner.AndroidJUnitRunner`.

- The final build of this phase succeeded. All 44 app unit tests passed with no failures or skips. App lint reported 0 errors and 18 warnings.
- Both APKs were installed on the Redmi 2312DRA50G. All 6 device tests passed in 13.561 seconds. Coverage included swiping and dragging the mini-player, dragging down on the cover, Signal Path, the provider list, profile editing, and the Japanese lyrics cache. A single cold start after testing took 1,511 ms.
- Visual inspection on the Redmi covered the Home logo, glass over cover art, Library, and Now Playing with 24-bit/96 kHz FLAC. Output was Phone Speaker through Platform Mixer. After the final revision, the top controls were visible during 24-bit/48 kHz playback with Wired Headset. This session did not measure HAL bypass.
- A mixed debug session before the final fix recorded 105 janky frames out of 1,382 (7.60%), a p95 frame time of 73 ms, and one PSS reading of 289,793 KiB. To evaluate the target of less than 1% jank, reset `gfxinfo` and repeat the same scrolling sequence.
- Check dragging the mini-player to full screen, dragging down on the cover, swiping between tabs, Queue during track changes, Japanese lyrics, and Replay export. Record automated test results separately from visual checks.
