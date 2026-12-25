<p align="center">
  <img src="branding/sonora.svg" alt="SONORA logo" width="112">
</p>
<h1 align="center">SONORA</h1>
<p align="center">
  A music player for Android with native FLAC playback, synced lyrics and a parametric EQ for each output.
</p>
<p align="center">
  <strong>SONORA 1.2 Stable</strong> · Android 8.0+ · GPL v3<br>
  <strong><a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/download/v1.2-stable/SONORA-1.2-Stable-ARM64.apk">ARM64 APK · 23.8 MiB</a></strong> ·
  <strong><a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/download/v1.2-stable/SONORA-1.2-Stable-Universal.apk">Universal APK · 38.9 MiB</a></strong><br>
  <a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/tag/v1.2-stable">Release notes</a> ·
  <a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/download/v1.2-stable/SHA256SUMS.txt">SHA-256 checksums</a>
</p>
<p align="center">
  <a href="#version-comparison">Compare versions</a> ·
  <a href="#start-listening">Quick start</a> ·
  <a href="#player-layouts">Layouts</a> ·
  <a href="#audio-pipeline">Audio Pipeline</a> ·
  <a href="#eq-advanced">EQ Advanced</a> ·
  <a href="#replay">Replay</a> ·
  <a href="#build-from-source">Build from source</a>
</p>

| Default | Vinyl | Poster |
|:---:|:---:|:---:|
| ![Default with centered transport controls](docs/screenshots/player-default.jpg) | ![Vinyl with the album cover on a record](docs/screenshots/player-vinyl.jpg) | ![Poster with a curved artwork edge](docs/screenshots/player-poster.jpg) |

## Version comparison

**1.2 Stable is the current release.** It follows 1.5.0 despite its lower display number. Android uses version code **11** for this build, so it can update a 1.5.0 installation (code 10) signed with the same key. The older [v1.2.0 snapshot](https://github.com/kenzojulian111/Sanora-Music-Player/tree/v1.2.0) is a separate build. The links below point to the source for each version.

| Feature | [1.0](https://github.com/kenzojulian111/Sanora-Music-Player/tree/eaa46734490d1fa7240700a0530c18588e99336e) | [1.5.0](https://github.com/kenzojulian111/Sanora-Music-Player/tree/2fb1da3aafe1e2a3c89bbe71b7a0f2bb6a558d51) | [1.2 Stable](https://github.com/kenzojulian111/Sanora-Music-Player/tree/v1.2-stable) |
| --- | --- | --- | --- |
| Now Playing | Original player with lyrics and queue | Default, Vinyl, Poster and Video | All four plus Cassette, with an open reel deck in portrait and a cassette in landscape |
| Library | Local folders, CUE albums and playlists | YouTube Music video and downloads, Qobuz, addons, Drive links and Spotify playlist import | Filter local and YouTube Music playlists, review Spotify matches before saving and open Replay from the Library carousel |
| Lyrics | Synced lyrics, local LRC and offline Romaji | Automatic provider lookup and Furigana | Stricter song matching, manual search, LRC overrides and adjustable timing |
| Audio | Native FLAC and Signal Path | Overview and Raw with backend selection | Auto tries AAudio first. The panel shows the active output and warns when stream and device formats disagree. |
| Sound controls | ReplayGain and digital volume controls | AutoEQ Studio with saved profiles and APO import | EQ Advanced with draggable bands, searchable AutoEq presets and saved profiles by output |
| Replay | Yearly and all-time stats | Story cards and customizable image sharing | Weekly, monthly, yearly and lifetime rankings, listening patterns and a playable queue |

## Start listening

Choose **ARM64** for a phone with 64-bit ARM Android. Choose **Universal** for 32-bit ARM devices, x86 or x86_64 emulators, or if you're unsure. Both APKs contain the same features and use the same signing key.

1. Download one APK above and open it on your Android device. Local playback works without an account.
2. Open **Settings → Library & Folders → Add Folder**. Choose a music folder and grant access. SONORA indexes it on the device.
3. Open **Library → All tracks**, play a song and tap the mini-player. Tap the layout button in **Now Playing**, choose a layout and tap **Apply**.
4. Open **Lyrics** to follow the current line, or **Settings → Audio Pipeline** to see how the track reaches your headphones.

To find a setting quickly, search for terms such as `DAC`, `preamp`, `refresh rate` or `backup`.

## Player layouts

| Layout | What to try |
| --- | --- |
| **Default** | Keep the cover, track details and transport controls in view. |
| **Vinyl** | Play or pause to move the tonearm. Seek through the track to see it follow the grooves of the picture disc. |
| **Poster** | Drag along the curved edge of the artwork to seek. |
| **Video** | Open a supported YouTube Music video, choose an available resolution or switch to fullscreen. Audio-only items show artwork. |
| **Cassette** | Rotate the phone to switch between an open reel deck in portrait and a cassette in landscape. The tape packs follow playback progress. |

**Settings → Lockscreen Player** configures the lockscreen separately. **Appearance & Layouts** controls the player theme and motion.

<details>
<summary>Landscape and earlier player screenshots</summary>

### Landscape

| Default | Vinyl | Poster |
|:---:|:---:|:---:|
| ![Default in landscape](docs/screenshots/player-default-wide.jpg) | ![Vinyl in landscape](docs/screenshots/player-landscape.jpg) | ![Poster in landscape](docs/screenshots/player-poster-wide.jpg) |

| Home | Albums |
|:---:|:---:|
| ![Local picks](docs/screenshots/player-home.jpg) | ![Album grid](docs/screenshots/player-albums.jpg) |

| v1.0 Home | Now Playing | Synced lyrics | Signal Path |
|:---:|:---:|:---:|:---:|
| ![Local album picks](docs/screenshots/sonora-v1-home-redmi.png) | ![Playing 24-bit FLAC](docs/screenshots/sonora-v1-player-redmi.png) | ![Japanese lyrics with Romaji](docs/screenshots/sonora-v1-lyrics-redmi.png) | ![96 kHz source and 48 kHz app stream](docs/screenshots/sonora-v1-signal-redmi.png) |

</details>

## Library and lyrics

- **Local music:** browse folders, tracks, albums, artists and CUE albums. Search by title, artist, album or genre. Removing a folder from the index leaves the audio files in place.
- **Online sources:** open **Settings → Connected Services** for YouTube Music, Qobuz and configured music addons. Use **Search → Import Drive link** for a publicly shared Google Drive file. Available services depend on the build and account.
- **Playlists:** in Library, tap **+** next to **Made by you**, then **Import from Spotify link**. Paste a public playlist URL, review local and YouTube Music matches, and choose which songs to save. Spotify supplies playlist metadata, not audio for this import.
- **Downloads:** choose where new YouTube Music downloads go under **Settings → Storage & Cache**. Check progress and saved items in **Library → Downloads**. Changing the folder leaves earlier downloads where they are.
- **Lyrics:** use embedded lyrics, a sidecar `.lrc` file or a provider match. The active line stays centered with optional offline Romaji. If a match is missing or wrong, use **Search manually** or **Import .lrc**. A delay of **+500 ms** makes the lyrics appear half a second later. Online searches send track details to the selected provider.

## Audio Pipeline

Open **Settings → Audio Pipeline** during playback. **Overview** compares the source, the stream opened by the app and the route Android reports. **Raw** shows the active decoder, device ID, output format and available stream telemetry.

For native FLAC, **Auto** tries **AAudio (Oboe)** first. If the output cannot open and the route permits it, SONORA tries **AudioTrack (PCM)**. AudioTrack exposes fewer measurements. The selected preference and the backend actually playing can differ.

| Control or indicator | Meaning |
| --- | --- |
| **Hi-Res AUDIO** | A FLAC source of at least 24 bits and 96 kHz. **MIX** means only some tracks on an album qualify. |
| **Bit-Perfect Mode** | Requests the original rate and precision and bypasses EQ, ReplayGain and dither. Android may still convert audio downstream. |
| **No Android mixer** | Requires an exclusive or confirmed bit-perfect path for native FLAC. Playback can stop if neither is available. Turn it off to allow a shared route. |
| **Performance** | The stream's performance mode, independent of the phone's Battery Saver setting. |

For example, a stream can open at **96 kHz / 24-bit** while Android advertises only **48 kHz / 16-bit** for the device. SONORA flags the discrepancy because conversion is possible. The app cannot measure the physical signal leaving the DAC.

## EQ Advanced

1. Play a local FLAC track through the output you want to tune. Turn off **Bit-Perfect Mode** to use EQ. Without an active native output you can still preview a curve.
2. Open **Settings → EQ Advanced → Equalizer** and choose **Profile 1**, **2** or **3** before editing. Start with a blank curve, import an APO file, or select a preset through **Brands → Models**.
3. Double-tap empty space to add a band (up to 15). Drag horizontally for frequency and vertically for gain. Use the band chips and precision controls to adjust frequency, gain, Q and filter type. Adjust the preamp for headroom.
4. Turn on **Enable on this output** and tap **Save profile**. **Export saved** writes the saved settings to an APO text file.

The [AutoEq index](app/src/main/assets/autoeq/index.json) lists **6,033 models across 659 brands**. The app bundles 42 presets and caches other presets and measurement curves on demand. You can also import a measurement and a target curve. Device suggestions require a matching Bluetooth or USB name. Wired headphones on a 3.5 mm jack share the jack's profile.

## Replay

Swipe the cards at the top of **Library** for total listening time, top song, top artist and top album. Tap any card to open **Replay**. Choose **Weekly**, **Monthly**, **Yearly** or **Lifetime** to see rankings, genres and listening patterns. **Play your Replay** queues available top songs. **Share my Replay** previews a PNG you can save or share.

A play counts after 30 seconds of listening, or halfway through a track shorter than a minute. Pausing or seeking ahead adds no listening time. Older libraries can have lifetime totals without dated events, so the Library total may be higher than the Replay breakdown.

### Backup and restore

Open **Settings → Backup & Restore → Export data** to save a local JSON file with settings, listening history, playlists, favorites, EQ profiles, manual lyrics and timing offsets. Audio files, folder permissions and account credentials are excluded.

**Import data** checks the file before asking for confirmation. A current backup replaces the included data; a legacy backup only adds missing entries. The file size limit is 16 MiB. After a fresh install, grant access to your music folders again.

## Build from source

Use JDK 17, Android SDK platforms 36 and 37, Build Tools 35.0.0, NDK 27.2.12479018, and CMake 3.22.1. Set the SDK path in `ANDROID_HOME` or `local.properties`. On Windows, use `gradlew.bat` in place of `./gradlew`.

~~~sh
./gradlew testDebugUnitTest assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
~~~

This builds the debug app and the test APK, and runs the JVM tests. To run the instrumented tests on a connected device, use `./gradlew :app:connectedDebugAndroidTest`. Some hardware and account tests require separate fixtures or sign-in.

| Build | Gradle command | Architectures |
| --- | --- | --- |
| Debug | `./gradlew :app:assembleDebug` | arm64-v8a |
| Release | `./gradlew :app:assembleRelease` | arm64-v8a |
| Universal release | `./gradlew :app:assembleRelease -PsonoraUniversal=true` | arm64-v8a, armeabi-v7a, x86, x86_64 |

Both release commands write to `app/build/outputs/apk/release/`. Copy the ARM64 APK before running the Universal build.

For a signed release, configure the local `keystore.properties` using [the example](keystore.properties.example). Android requires the same signing key for an in-place update. Export a backup before uninstalling a build signed with a different key.

The AutoEq assets are already included. To regenerate them from the pinned upstream revision, use Python 3.10+ and run `python app/scripts/generate_autoeq.py` with network access.

| Module | Role |
|---|---|
| [:app](app) | Jetpack Compose, Room, SAF, and MediaSession |
| [:core-audio](core-audio) | Decoding and audio output, JNI, and format negotiation |
| [:prototype](prototype) | Separate diagnostics app for native audio tests |


## Earlier benchmarks

These results describe older debug builds on a Redmi Note 13 Pro 5G. There are no comparable release measurements here for 1.5.0 or 1.2 Stable. See the [audio engine diagram](docs/diagrams/sonora-audio-engine-v1.0-v1.2.5.svg) for the earlier architecture.

<details>
<summary>Playback, startup and UI measurements for v1.0 and v1.2.1</summary>

### Background playback

![Historical background playback benchmark on Redmi Note 13 Pro 5G. Median app CPU and memory for libFLAC and Media3, comparing SONORA v1.0 with v1.2.1.](docs/screenshots/redmi-audio-versions.png)

SONORA played a 30-second FLAC file in the background with the screen on. We reopened the file for each run in the order A–B–B–A–A–B, where A used native FLAC and B forced Media3.

After about four seconds of warm-up, we measured app CPU time over roughly eight seconds and sampled proportional set size (PSS). We checked that playback advanced and the wired headset stayed active. These measurements cover the app process. They cannot establish battery life, sound quality or the physical DAC rate.

### Startup and UI

![Redmi debug builds compared. The local v1.2.1 build took longer to launch and render frames during tab switches and album scrolling. Memory use was slightly lower in both scenarios.](docs/screenshots/redmi-versions.png)

We repeated the v1.0 UI tests on the same Redmi using the installed v1.2.1 debug build. For v1.0 we used the revised UI rows. We averaged `am start -W` TotalTime after force-stopping the app before each launch.

After a warm-up, we reset `gfxinfo` before each scenario. We cycled through Home → Library → Albums → Search → Home, then tested the album grid separately with alternating 400 ms swipes. We sampled total PSS with `dumpsys meminfo` after each scenario. The sessions ran on different days, so background activity and cache state may account for some of the difference.

[Original v1.0 benchmark](docs/screenshots/redmi-benchmark.png)

</details>

## Credits

- [ReChord](https://github.com/Sanketh2o11/ReChord) — Default, Vinyl and Poster layout inspiration, including landscape.
- [BitChord](https://github.com/kenzojulian111/BitChord/tree/d2dfa4410246d551cf3c9c9327df28cc52039b3b) — glass navigation, Home shelves, lyric rendering and the music-addon protocol. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for the adapted components.
- [Mochy Music](https://github.com/realidkroo/Mochy-Music) — artwork palette, player background, and sheet/slider/lyric motion ideas.
- [BitChord 1.11.1](https://github.com/kushagrasinghx/BitChord/tree/7fea3d11b6e76d142ff78ce36fd24034c820cac0) and [ReChord 1.31.0](https://github.com/dabestakoh/ReChord/tree/91f00c5f950a4d9b1def03ad6121c3ea7ff348b3) — player drag, spring release and artwork alignment.
- [AutoEq](https://github.com/jaakkopasanen/AutoEq) — headphone index, measurements and parametric presets. See the [pinned revision and MIT license](app/src/main/assets/licenses/autoeq.txt).
- [libFLAC](core-audio/src/main/cpp/vendor/flac-1.5.0) and [Oboe](core-audio/src/main/cpp/vendor/oboe-1.11.2) — native FLAC decoding and Android audio output.

## License and contributions

SONORA uses the [GNU GPL v3](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) for component licenses. When reporting a playback issue, include your device model, Android version, source format, and active backend. Leave out personal library data and raw device logs.
