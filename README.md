<p align="center">
  <img src="branding/sonora.svg" alt="SONORA logo" width="112">
</p>
<h1 align="center">SONORA</h1>
<p align="center">A local FLAC player for Android with synced lyrics, offline Romaji, and a live view of your audio path.</p>
<p align="center">
  <strong><a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/download/v1.0/SONORA-v1.0.apk">Download SONORA 1.0 for Android · APK</a></strong><br>
  Android 8.0+ · ARM64 · 29.2 MiB · GPL v3
</p>
<p align="center">
  <a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/tag/v1.0">Release notes and SHA-256</a> ·
  <a href="docs/qa-and-performance-report.md">Redmi test results</a> ·
  <a href="docs/engine-comparison.md">Compare audio engines</a>
</p>

| Home | Now Playing | Lyrics focus | Signal Path |
|:---:|:---:|:---:|:---:|
| ![Local album and track picks](docs/screenshots/sonora-v1-home-redmi.png) | ![Playing a 24-bit FLAC track](docs/screenshots/sonora-v1-player-redmi.png) | ![Japanese lyrics with Romaji](docs/screenshots/sonora-v1-lyrics-redmi.png) | ![96 kHz source and 48 kHz app stream](docs/screenshots/sonora-v1-signal-redmi.png) |

Captured on a Redmi Note 13 Pro 5G. Open a screenshot for a closer look, or explore the [album grid](docs/screenshots/sonora-phase8-albums-redmi.png) and [search results](docs/screenshots/sonora-phase8-search-redmi.png).

## Start listening

1. Download **SONORA-v1.0.apk** and open it on your Android device. Follow the installation prompts.
2. Go to **Library → Local folders (SAF)**, select your music folder, and allow access. SONORA saves the index on your device for future launches.
3. Play a track and tap the mini-player. Tap the badge below the seek bar to compare the source file, the app stream, and the output Android reports.

**Switching from a debug build?** Export your playlists and listening history in Settings first. Android blocks updates signed with a different key, and uninstalling clears local app data. After installing the release, grant folder access again and restore your JSON backup.

## What's New Since v1.0

- **Streaming & Waterfall Playback**: Added Qobuz FLAC streaming (`QobuzApiClient`, `HttpFlacInputSource` with `libFLAC`), YouTube Music WebView cookie login + `InnerTube` (`YtmInnerTubeClient`, `YtmCatalogProvider`, Opus/AAC stream resolution), and automatic **Local FLAC → Qobuz → YouTube Music** waterfall resolution.
- **Stateless Spotify Playlist Import**: Import public Spotify playlists without logging in to Spotify (`SpotifyPublicPlaylistParser`) and match tracks against your local library or connected streaming providers.
- **DSP & Equalizer Bridge**: Added `SonoraDspAudioProcessor` (Media3 → `PcmRing` passthrough and optional EQ) alongside the Squig Equalizer sheet.
- **Connected Services UI**: Manage Qobuz, YouTube Music (with profile switching), and MediaSession Companion directly from Settings.

## Features

- **Local library** · Search by song, album, artist, or genre. Browse CUE albums, mark favorites, reorder the queue, and see your yearly or all-time listening stats in Replay.
- **Audio** · Play FLAC with libFLAC through Direct PCM (AudioTrack) or AAudio (Oboe). Auto mode uses the formats Android reports for your output. Gapless transitions require matching formats. Media3 handles other supported files.
- **Lyrics** · Read embedded lyrics or sidecar `.lrc` files, display Romaji offline, and cache lyrics by provider. During playback, controls slide away after five seconds of inactivity in Lyrics. Tap once to bring them back without seeking.
- **Privacy** · Local playback needs no account. Optional online lyrics searches send details such as the title and artist to the provider you choose. Your music files stay on your device.

The **Hi-Res** badge identifies FLAC files with a bit depth of at least 24 bits and a sample rate of at least 96 kHz. **MIX** means only some tracks on the album qualify. Check Signal Path to see whether the output retains the source rate. On our Redmi, SONORA converted 96 kHz to 48 kHz for both the speaker and wired headphones.

## Redmi test results

| Check | Result |
|---|---|
| Redmi 2312DRA50G · Android 16 · HyperOS 3 | 219 tracks, 159 albums, 101 artists |
| JVM and Android instrumentation tests | 86 passed, 0 failed, 0 skipped |
| Two native C++ suites | Both passed, including 100 rapid seeks and 50 file switches |
| Cold launch · debug build | 1,822 and 1,827 ms |
| 95th percentile frame time · debug build | 13 ms in Albums, 26 ms switching tabs, 48 ms in Lyrics |
| Native audio counters at inspection | 0 underruns, 0 starvations, 0 decode errors |

**Version 1.0 limitations** · The APK supports ARM64 only. Lyric animations still drop some frames. SONORA has no standalone USB driver, DSD/DoP output, or USB hardware volume control. Bit-perfect playback depends on the device, route, and Android audio policy.

The [QA report](docs/qa-and-performance-report.md) compares CPU and memory use for libFLAC and Media3 playing the same FLAC file. The [comparison with UAPP, Neutron, and Poweramp](docs/engine-comparison.md) covers USB drivers, DSP, and output limitations using the developers’ documentation. We have yet to benchmark those three apps on the same device.

## Build from source

Use JDK 17, Android SDK 36, Build Tools 35.0.0, NDK 27.2.12479018, and CMake 3.22.1. Set the SDK path in `ANDROID_HOME` or `local.properties`. On Windows, use `gradlew.bat` in place of `./gradlew`.

~~~sh
./gradlew :app:assembleDebug :core-audio:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
~~~

To build a release APK, run `./gradlew :app:assembleRelease` and sign the APK with your own key. The official signing key stays outside this repository.

| Module | Role |
|---|---|
| [:app](app) | Jetpack Compose, Room, SAF, and [MediaSession](docs/app-session-integration.md) |
| [:core-audio](core-audio) | [Decoding and audio output](docs/core-audio-architecture.md), JNI, and [format negotiation](docs/universal-audio-architecture.md) |
| [:prototype](prototype) | Separate diagnostics app for native audio tests |

[Library, lyrics, and gapless playback](docs/library-and-gapless-engine.md) · [UI blueprint](docs/sonora-blueprint.md) · [UI roadmap and tests](docs/frontend-roadmap.md) · [SVG logo](branding/sonora.svg)

## License and contributions

SONORA uses the [GNU GPL v3](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) for component licenses. When reporting a playback issue, include your device model, Android version, source format, and active backend. Leave out personal library data and raw device logs.
