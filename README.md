<p align="center">
  <img src="branding/sonora.svg" alt="SONORA logo" width="112">
</p>
<h1 align="center">SONORA</h1>
<p align="center">Play your FLAC library on Android, stream YouTube Music, Qobuz, addons and Drive links, follow synced lyrics with offline Romaji, and see where the sample rate changes.</p>
<p align="center">
  <strong><a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/download/v1.5.0/SONORA-1.5.0-ARM64.apk">Download SONORA 1.5.0 for Android (ARM64) · APK</a></strong><br>
  <a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/download/v1.5.0/SONORA-1.5.0-Universal.apk">Universal build (all ABIs)</a> · Android 8.0+ · GPL v3
</p>
<p align="center">
  <a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/tag/v1.5.0">Release notes and SHA-256</a> ·
  <a href="#start-listening">Quick start</a> ·
  <a href="#version-benchmarks">Benchmarks</a> ·
  <a href="#compare-players">Compare players</a> ·
  <a href="#build-from-source">Build from source</a>
</p>

## Player layouts

In SONORA 1.5.0, open Now Playing and tap the layout icon to choose Default, Vinyl, Poster or Video. Video is available when the current YouTube Music item has a playable video stream. Tap **Apply** to save your choice.

### Portrait

| Default | Vinyl | Poster |
|:---:|:---:|:---:|
| ![Default with centered transport controls](docs/screenshots/player-default.jpg) | ![Vinyl with the album cover on a record](docs/screenshots/player-vinyl.jpg) | ![Poster with a curved artwork edge](docs/screenshots/player-poster.jpg) |

### Landscape

| Default | Vinyl | Poster |
|:---:|:---:|:---:|
| ![Default in landscape](docs/screenshots/player-default-wide.jpg) | ![Vinyl in landscape](docs/screenshots/player-landscape.jpg) | ![Poster in landscape](docs/screenshots/player-poster-wide.jpg) |

<details>
<summary>Now Playing layout picker</summary>

<img src="docs/screenshots/player-picker.jpg" alt="Layout picker with Vinyl selected and the Apply button" width="270" />

</details>

<details>
<summary>Library and original v1.0 player</summary>

| Home | Albums |
|:---:|:---:|
| ![Local picks](docs/screenshots/player-home.jpg) | ![Album grid](docs/screenshots/player-albums.jpg) |

| v1.0 Home | Now Playing | Synced lyrics | Signal Path |
|:---:|:---:|:---:|:---:|
| ![Local album picks](docs/screenshots/sonora-v1-home-redmi.png) | ![Playing 24-bit FLAC](docs/screenshots/sonora-v1-player-redmi.png) | ![Japanese lyrics with Romaji](docs/screenshots/sonora-v1-lyrics-redmi.png) | ![96 kHz source and 48 kHz app stream](docs/screenshots/sonora-v1-signal-redmi.png) |

</details>

## Which APK should I download?

Both builds are the **same app with the same engine and features** — the only
difference is which CPU architectures are bundled inside:

| Build | File size | Use it when |
|---|---|---|
| **ARM64** | smaller (~24 MiB) | Your phone/tablet has a 64-bit ARM processor — this covers almost every Android phone from the last several years (check "Processor" in your device's About screen, or any device-info app) |
| **Universal** | larger (~41 MiB) | Your device is 32-bit ARM (older phones), an x86 tablet, an emulator image, or you simply don't know your device's CPU architecture |

If you're unsure which one you need, download the **Universal** build — it runs
on everything. Picking the wrong one is safe to fix: the ARM64 build simply
won't install on a 32-bit-only device, so just grab Universal instead. Both
builds are signed with the same release key, so you can switch between them
later with a normal in-place update and keep your library and sign-ins.

> **Installing from GitHub:** SONORA is distributed outside the Play Store, so
> Android/Play Protect may show an "unknown developer" warning during install.
> That's expected for any sideloaded build signed with a personal key — tap
> **Install anyway** when prompted, or install with `adb install`.

## Start listening

1. Download **SONORA-1.5.0-ARM64.apk** (most phones) or **SONORA-1.5.0-Universal.apk** (any ABI) and open it on your Android device. Follow the installation prompts.
2. Go to **Library → Local folders (SAF)**, select your music folder, and allow access. SONORA saves the index on your device for future launches.
3. Play a track and tap the mini-player. Tap the badge below the seek bar to compare the source file, the app stream, and the output Android reports.

**Switching from a debug build?** Export your playlists and listening history in Settings first. Android blocks updates signed with a different key, and uninstalling clears local app data. After installing the release, grant folder access again and restore your JSON backup.

## What changed since v1.0?

| | v1.0 APK | v1.5.0 |
|---|---|---|
| Now Playing | Original player with lyrics and queue | Choose Default, Vinyl or Poster, with a two-pane landscape view and blurred music-video backgrounds |
| Playlists | Build playlists from local tracks | Import public Spotify playlists without a Spotify login and match tracks by title, artist and duration across local, Qobuz, addon and YouTube Music sources |
| Sources | Local music folders | Local FLAC first, then Qobuz (FLAC), user-configured addons (FLAC/AAC), YouTube Music streaming, and shared Google Drive links pasted or imported in Search |
| Audio engine | Native libFLAC to Direct PCM or AAudio; other supported formats use Media3 | Keeps native FLAC, adds a local/addon lossy PCM bridge, 64-bit-float DSP with PCM24/32 and Bit-Perfect bypass, plus Direct USB for supported UAC1 DACs with optional verified Feature Unit control |

Spotify supplies the track list. Playback depends on a match in your library or a connected service.

## Features

- **Local library** · Search by song, album, artist, or genre. Browse CUE albums, mark favorites, reorder the queue, and see your yearly or all-time listening stats in Replay.
- **Streaming** · YouTube Music (sign in with the in-app WebView; songs and music videos play in SONORA's own engine), Qobuz FLAC, BitChord-compatible music addons (FLAC/AAC), and shared Google Drive links (Search → **Import Drive link**, or paste a link into search). All of it lands in the same queue as local files.
- **Audio** · Play FLAC with libFLAC through Direct PCM (AudioTrack) or AAudio (Oboe). Auto mode uses the formats Android reports for your output. Gapless transitions require matching formats. Media3 handles other supported files and all streaming sources. Hi-res files play at their source rate with no upsampling — the Signal Path sheet shows the reported stream rate.
- **Lyrics** · Read embedded lyrics or sidecar `.lrc` files, display Romaji offline, and cache lyrics by provider. Lyrics auto-detect across every configured provider when a song opens. During playback, controls slide away after five seconds of inactivity in Lyrics. Tap once to bring them back without seeking.
- **Privacy** · Local playback needs no account. Optional online lyrics searches send details such as the title and artist to the provider you choose. Your music files stay on your device.

The **Hi-Res** badge identifies FLAC files with a bit depth of at least 24 bits and a sample rate of at least 96 kHz. **MIX** means only some tracks on the album qualify. Check Signal Path to see whether the output retains the source rate.

## Audio engine comparison

### Architecture: v1.0 vs v1.2.5

![SONORA audio engine architecture comparison: v1.0 vs v1.2.5](docs/diagrams/sonora-audio-engine-v1.0-v1.2.5.svg)

| Layer | v1.0 | v1.2.5 |
|---|---|---|
| FLAC decode | Native libFLAC engine | Native libFLAC engine retained |
| DSP precision | Original EQ and output processing | Double-precision internal DSP; packed PCM24 and integer PCM32; Bit-Perfect mode bypasses EQ/DSP/replay gain |
| Other local/addon audio | Media3 fallback | Local MP3/Opus/AAC and lossy addon streams can decode through MediaCodec into the native PCM ring and output path |
| Output routes | Direct PCM through AudioTrack or AAudio through Oboe | Same Android routes, plus Direct USB for compatible UAC1 playback interfaces |
| Rate negotiation | Android output formats and supported-rate fallbacks | Native/direct routes require the source rate; USB clock rate is set and read back where supported, with no rate conversion |
| DAC controls | Android route volume | Direct USB starts at −35 dB with a 20 ms ramp. Hardware volume requires explicit opt-in and readback |
| DSD | No DSF/DFF or DoP support | DSF/DFF demux and DoP packing foundations; DSD playback is not yet connected to the playback pipeline |
| Signal Path | Source and Android client stream details | Adds discovered USB DAC descriptors, capabilities and Bit-Perfect evidence |

### Audio engine capability comparison

![Feature comparison of the UAPP, SONORA v1.2.5 and Poweramp audio engines, including decode paths, DSP, direct USB, PCM, DSD, rate handling and DAC controls. This is not a sound-quality score.](docs/diagrams/audio-engine-feature-comparison-uapp-sonora-poweramp.svg)

The comparison combines SONORA's implementation with the developers' published specifications for [UAPP](https://www.extreamsd.com/index.php/products/usb-audio-player-pro), [UAPP on Google Play](https://play.google.com/store/apps/details?id=com.extreamsd.usbaudioplayerpro), and [Poweramp](https://powerampapp.com/). Their published sample-rate and DSD ceilings depend on the DAC and output route; they have not been tested on this phone. SONORA's DSD/DoP components are not connected to playback, and the [AB13X observations](UAC_TEST_LOG.md) apply to the specific builds tested.

### Historical playback benchmark: v1.0 vs v1.2.1

![Historical background playback benchmark on Redmi Note 13 Pro 5G. Median app CPU and memory for libFLAC and Media3, comparing SONORA v1.0 with v1.2.1.](docs/screenshots/redmi-audio-versions.png)

<details>
<summary>How we measured playback</summary>

These measurements are from the local v1.2.1 debug build, not v1.2.5. SONORA played a 30-second FLAC file in the background with the screen on. We reopened the file for each run in the order A–B–B–A–A–B, where A used native FLAC and B forced Media3.

After about four seconds of warm-up, we measured app CPU time over roughly eight seconds and sampled proportional set size (PSS). We checked that playback advanced and the wired headset stayed active. These measurements cover the app process. They cannot establish battery life, sound quality or the physical DAC rate.

</details>

## Historical version benchmarks

### Startup and UI

![Redmi debug builds compared. The local v1.2.1 build took longer to launch and render frames during tab switches and album scrolling. Memory use was slightly lower in both scenarios.](docs/screenshots/redmi-versions.png)

<details>
<summary>How we measured startup, frame time and memory</summary>

We repeated the v1.0 UI tests on the same Redmi using the installed v1.2.1 debug build. For v1.0 we used the revised UI rows. We averaged `am start -W` TotalTime after force-stopping the app before each launch.

After a warm-up, we reset `gfxinfo` before each scenario. We cycled through Home → Library → Albums → Search → Home, then tested the album grid separately with alternating 400 ms swipes. We sampled total PSS with `dumpsys meminfo` after each scenario. The sessions ran on different days, so background activity and cache state may account for some of the difference.

</details>

## Compare players

| Player | Audio output | When to consider it |
|---|---|---|
| **SONORA 1.5.0** | Native FLAC, Android AudioTrack/AAudio, plus direct USB isochronous output for compatible UAC DACs | You want local FLAC, YouTube Music/Qobuz/addon/Drive streaming, synced Romaji, offline YTM downloads, video playback and a visible signal path. |
| [USB Audio Player PRO](https://www.extreamsd.com/index.php/products/usb-audio-player-pro) | Dedicated USB driver and HiRes support on selected phones | You use an external USB DAC or play DSD files. |
| [Neutron](https://neutroncode.com/apps/player) | Direct USB output and 32/64-bit audio processing | You use parametric EQ, crossfeed or a network library. |
| [Poweramp](https://powerampapp.com/) | AAudio, Hi-Res and USB Exclusive Driver | You switch between devices with different EQ presets. |

This is an engine capability comparison, not a performance or sound-quality benchmark. For SONORA, see the [limits of the USB tests](docs/UAC_RELEASE_REVIEW.md). UAPP and Poweramp specifications are from their developers.

<details>
<summary>Original v1.0 audio and QA results</summary>

![Redmi benchmark showing lower median app CPU for Media3 and lower median memory for libFLAC.](docs/screenshots/redmi-benchmark.png)

</details>

**Known limitations** · Direct USB streams native FLAC to compatible UAC1 stereo PCM endpoints. The AB13X exercised Adaptive mode on earlier builds. Synchronous and asynchronous playback with explicit feedback still need hardware validation. UAC2/UAC3 support is limited to diagnostics. Implicit feedback is unsupported. DSD/DoP playback, native high-resolution decoding for WAV, AIFF, ALAC, and APE, and UPnP/DLNA, SMB, or WebDAV library sources are not yet available. Bit-perfect status describes software/system evidence. SONORA cannot measure the physical DAC bit stream. Google Drive links must be shared as anyone-with-the-link, and very large files may hit Drive's download-warning page.

## Build from source

Use JDK 17, Android SDK platforms 36 and 37, Build Tools 35.0.0, NDK 27.2.12479018, and CMake 3.22.1. Set the SDK path in `ANDROID_HOME` or `local.properties`. On Windows, use `gradlew.bat` in place of `./gradlew`.

For shared Windows checkouts with the optional local helper, run `powershell.exe -NoProfile -File ./build-sonora.ps1`. It builds the current local sources, including uncommitted edits, into `app/build/outputs/apk/debug/app-debug.apk` (ARM64, `com.sonora`). The script queues callers and retries if source files change during compilation. Add `-Install` to install and compare SHA-256 with the device, `-Serial DEVICE_ID` to select a device, or `-Clean` to regenerate app outputs after a build system change. Edits made after completion require another build.

~~~sh
./gradlew :app:assembleDebug :core-audio:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
~~~

To build signed release APKs, put your keystore settings in a gitignored `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword` — see `keystore.properties.example`), then run `./gradlew :app:assembleRelease` for the ARM64 build and `./gradlew :app:assembleRelease -PsonoraUniversal=true` for the Universal (all ABIs) build. The official signing key stays outside this repository.

| Module | Role |
|---|---|
| [:app](app) | Jetpack Compose, Room, SAF, and MediaSession |
| [:core-audio](core-audio) | Decoding and audio output, JNI, and format negotiation |
| [:prototype](prototype) | Separate diagnostics app for native audio tests |

[SVG logo](branding/sonora.svg)

## Design inspiration and attribution

The Default, Vinyl and Poster Now Playing layouts (including their landscape variants) were inspired by **ReChord** and [Mochy Music](https://github.com/realidkroo/Mochy-Music). Some motion ideas — sheet and slider motion, and the animation-speed approach — also come from Mochy Music. Further adapted UI components (including BitChord glass navigation, Home shelves and lyric rendering) are credited in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

Sources:

- [ReChord](https://github.com/Sanketh2o11/ReChord) — Default, Vinyl and Poster layout inspiration, including landscape.
- [BitChord](https://github.com/kenzojulian111/BitChord/tree/d2dfa4410246d551cf3c9c9327df28cc52039b3b) — glass navigation, Home shelves, lyric rendering and the music-addon protocol. See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for the adapted components.
- [Mochy Music](https://github.com/realidkroo/Mochy-Music) — artwork palette, player background, and sheet/slider/lyric motion ideas.

This is layout and interaction inspiration, not a copy of their code. SONORA's playback stack is its own: an `EngineCoordinator` routes local FLAC to a native libFLAC engine (Direct PCM via AudioTrack, or AAudio via Oboe) in `core-audio`, with Media3 as the fallback for other sources, and the Qobuz, YouTube Music and BitChord-compatible addon clients are implemented in SONORA itself.

## Acknowledgments & References

The Direct USB branch includes four C++ files for packet sizing and feedback from [MagosVox/libuac](https://github.com/MagosVox/libuac/tree/71d82fd14a1a93d28b0807c5744dfe901df9cf21) at `71d82fd14a1a93d28b0807c5744dfe901df9cf21`. Only attribution and license comments changed. The [MPL-2.0 sources and GPL-3.0 distribution notes](core-audio/third_party/MagosVox-libuac/UPSTREAM.md) include instructions for the standalone native tests. U4 uses the packet sizer for an explicit 440 Hz debug test on the verified AB13X profile. U7 uses the same packet sizer for native FLAC playback. U10 links the feedback decoder and filter for eligible asynchronous endpoints. The legacy USB output and DoP remain disabled.

**Remove IEMs before the first playback or tone test.** The AB13X hardware gain measured 0 dB. Each music session starts at a target of −35 dB with a 20 ms ramp. Audio Pipeline → Raw provides the access button, switch, volume control and live report. Hardware control is opt-in per attachment. Test volume keys and driver handover with IEMs removed. Stop playback before running the separate U4 tone at −40 dB. See the [test log](UAC_TEST_LOG.md).

Direct USB defaults to ON. While a playback DAC is detected, SONORA sends native FLAC through usbfs only at the source sample rate. Missing permission, unsupported sources or formats, and transport failures stop playback. SONORA does not retry through the Android mixer. The AB13X accepts 48 kHz S16LE stereo only. A 48 kHz/24-bit track keeps its sample rate and is packed to 16 bits. Other rates require a DAC that supports them. Non-unity software gain and fades change sample values. Raw reports integer passthrough only for eligible rendered packets. Android routing becomes available when Direct USB is switched off or disconnected and may resample. Unplug pauses by default. See the [USB release review](docs/UAC_RELEASE_REVIEW.md) for remaining physical checks, the position estimate and the two-minute profiler.

The [Direct USB study](docs/UAC_U1_AUDIT.md) consulted [ostrichbat2k/libusbdac](https://github.com/ostrichbat2k/libusbdac) for descriptors and fallback, [johnneerdael/usbdac](https://github.com/johnneerdael/usbdac) for interface ownership and volume safety, and [nExtCamera/libuac](https://github.com/nExtCamera/libuac) for Android file descriptors. These projects and [libusb](https://github.com/libusb/libusb) remain references only. SONORA uses Android `UsbDeviceConnection` with native usbfs. See [third-party notices](THIRD_PARTY_NOTICES.md#direct-usb-source-import-u3) and the [test log](UAC_TEST_LOG.md).

## License and contributions

SONORA uses the [GNU GPL v3](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) for component licenses. When reporting a playback issue, include your device model, Android version, source format, and active backend. Leave out personal library data and raw device logs.
