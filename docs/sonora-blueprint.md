# SONORA UI blueprint

SONORA uses Jetpack Compose, Kotlin, and a C++ audio engine. All music comes from the local library. Home, Library, Albums, and Search share one catalog. The [roadmap](frontend-roadmap.md) tracks implementation, device tests, and screenshots.

## 1. Screen behavior

| Screen | Intended behavior |
|---|---|
| Home | Top Picks features local releases. Recents shows four rows per page. Mood cards start a queue from the library. |
| Library | Show listening stats from Room, local sources, playlists, and a shortcut to listening history. |
| Albums | Show a two-column grid with artwork and format labels. Distinguish albums where every track qualifies as Hi-Res from those with mixed quality. |
| Album and playlist details | Use a gradient derived from the artwork. Keep Play between the top controls as the list scrolls. |
| Search | Group Room results by song, album, artist, and playlist. Each filter opens the full group. |
| Now Playing | Fill the top of the screen with cover art. Keep metadata, playback position, volume, and Signal Path in sync with the active session. |
| Queue | Show the queue inside the player. Support drag to reorder, auto-scroll near the edges, and collapse the controls on scroll. |
| Lyrics | Highlight each line or word in time with the music. Offer Romaji, provider selection, and offline access to saved lyrics. |
| Replay | Calculate yearly and all-time stats from listening history. Let listeners preview, save, and share a PNG. |
| Profile and Settings | Manage the local profile, audio settings, Storage Access Framework (SAF) folders, and local backups. |

## 2. Design and navigation

Use a black background, white text, gold accents, and sans-serif type. Use tabular figures for time, stats, and audio specifications. Keep the original [SONORA logo](../branding/sonora.svg) colors on Home and the launcher icon. Check text contrast against bright, dark, and monochrome covers.

The dock combines the mini-player and four navigation tabs. Capture the content scrolling underneath, adjust contrast, then apply blur, refraction, edge highlights, and shadows. An early black layer at 72% opacity obscured the content under the entire dock. Check that text stays legible over bright covers and that underlying textures remain visible.

| Initial design parameter | Value |
|---|---|
| Blur radius for regular and frosted glass | 8 dp and 16 dp |
| Lens height and strength | 0.5 and 0.5 |
| Maximum lens size | 48 dp |
| Surface opacity | 40% |
| Resolution scale for regular and frosted glass | 33% and 25% |

Use the lens on API 33+, blur on API 31+, and dark surfaces on older versions. Keep icons and labels sharp on every version.

## 3. Motion and interaction

Swipe the mini-player horizontally to skip one track. Drag up to open the player and down to close it. Carry the release velocity into the spring animation. When the gesture reverses direction, continue from the visible position. Measure the thumbnail and available space above the controls to determine the cover animation’s endpoints.

Use springs to follow playback progress and add elasticity at the ends of each slider. Send the seek position or volume on release. While dragging a track in Queue, update the order locally. On release, check the latest session order and cancel the move if the queue changed.

Keep words in place as lyric emphasis changes. Use a single timed animation to move the lines. Set the duration to 150–580 ms based on the interval between lines. Stagger each subsequent line by an additional 3.8% of that duration, up to five lines.

After five seconds of playback without touch input, slide the controls down. The first tap restores them without seeking. Keep the active line sharp and soften the others. During manual scrolling, prioritize readability and suspend automatic tracking until the listener opts back in. Show dots during instrumental breaks and cache Romaji by track and provider.

## 4. Signal Path

Keep audio quality assessment separate from presentation. Read the codec, bit depth, sample rate, channel count, and bitrate from the file. Report the decoder, gain, output backend, and actual stream format. For the final stage, show the physical route, reported sample rate, mixer type, XRuns, and starvations.

This example illustrates how the app stream and Android output can differ.

| Stage | Example |
|---|---|
| Source File | FLAC · 24-bit · 96 kHz · 3042 kbps · Stereo |
| Audio Engine & Stream | libFLAC 1.5.0 · Unity Gain 0.0 dB · Direct PCM · 24-bit Packed · 96000 Hz |
| Hardware Output | Wired Headphones · 48000 Hz · Platform Mixer · Android resampling · XRuns 0 · Starvations 0 |

Matching source and app stream rates alone cannot establish mixer bypass. Distinguish player conversion from Android conversion. Mark any values the device does not report.

## 5. Architecture

```mermaid
flowchart TD
    UI[Jetpack Compose] --> VM[PlayerViewModel]
    VM --> DB[Room]
    VM --> Lyrics[Local lyrics and provider cache]
    VM --> Connection[PlaybackConnection]
    Connection --> Session[PlaybackService and SonoraSessionPlayer]
    Session --> Engine[EngineCoordinator]
    Engine --> Native[NativeFlacPlaybackEngine]
    Engine --> Media3[Media3]
    Native --> Decoder[DecoderCore and ring buffer]
    Decoder --> Output[Oboe or Direct PCM]
    Output --> Device[Android and audio device]
```

## 6. Integration boundaries

| Component | Responsibility |
|---|---|
| `EngineCoordinator` | Keep one playback engine active and manage playback position. |
| `NativeFlacPlaybackEngine`, `DecoderCore` | Decode FLAC and fill the ring buffer. |
| `HardwareAudioProfiler`, `StreamNegotiator` | Detect device capabilities and choose the output format. |
| `PlaybackService`, `SonoraSessionPlayer` | Handle background playback, MediaSession, and notifications. |
| `LibraryDatabase`, `FlacLibraryScanner` | Maintain the library, listening history, playlists, and SAF folder metadata. |
| `JapaneseRomajiConverter`, `CachedLyricsEntity` | Generate transliterations offline and store lyrics. |

Use one catalog and one playback session. Online accounts, music streaming, and video playback are outside the scope of SONORA. Listeners choose whether to fetch additional lyrics.

## 7. Implementation order and complexity

| Phase | Work | Priority |
|---|---|---|
| 1–2 | Glass, renderer, navigation, and mini-player | Core |
| 3A–4B | Gestures, cover transitions, Now Playing, and palette | Core |
| 5–7B | Sliders, Queue, lyrics, and Romaji | High |
| 8A–8B | Home, Library, Albums, and Search | High |
| 9–10B | Detail screens, Signal Path, Replay, Profile, and Settings | Medium |
| 11 | RAM, GPU, frame timing, battery, and audio stability | Required |
| 12A–12D | Tab transitions, player, detail screens, lyrics, and final verification | Required |

Initial estimates rated palette selection, cover sizing, and lyric pauses as low complexity. Navigation, the mini-player, catalog screens, sliders, diagnostics, lyric layout, and Queue were medium complexity. The glass renderer, selection lens, player transitions, word timing, and audio quality assessment need the most testing. Test gesture conflicts, scrolling during track changes, and memory use on physical devices.
