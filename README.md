# SONORA

**A local-first FLAC music player for Android.** SONORA combines a searchable music library, playback history, synchronized lyrics, and a native audio engine with transparent source and output diagnostics.

> The audio engine is under active development. Device validation currently covers bounded playback, seek, pause/resume, and sample-rate switching on a Redmi Note 13 Pro 5G. See [validation notes](docs/).

## Features

- Scan music folders and keep the library in a Room database.
- Read FLAC metadata and sidecar `.lrc` lyrics and `.cue` sheets.
- Browse and play tracks with queue and playback history support.
- Use a native libFLAC decoder with Oboe/AAudio output, with a Direct PCM/AudioTrack backend available for diagnostics.
- Inspect source, client stream, and platform output information separately.
- Exercise the native engine in a standalone prototype app.

Feature availability depends on the selected app/backend path. The standalone `:prototype` app is a diagnostics harness and is not the main player UI.

## Project modules

| Module | Purpose |
| --- | --- |
| `:app` | SONORA Android player, library scanning, Room storage, and playback service |
| `:core-audio` | Shared Kotlin/JNI audio layer and native FLAC engine |
| `:prototype` | Standalone native engine test and diagnostics app |

## Requirements

- Android Studio with Android SDK 36
- JDK 17
- Android NDK `27.2.12479018`
- CMake `3.22.1`
- Android device or emulator running Android 8.0 (API 26) or later

The native engine is currently configured for `arm64-v8a`.

## Build

On Windows:

```powershell
.\gradlew.bat :app:assembleDebug :prototype:assembleDebug
```

On macOS or Linux:

```bash
./gradlew :app:assembleDebug :prototype:assembleDebug
```

Install the main app with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Install the diagnostics app separately with:

```bash
adb install -r prototype/build/outputs/apk/debug/prototype-debug.apk
```

The two apps are separate playback clients. Stop one before testing the other to avoid competing audio sessions.

## Audio behavior and diagnostics

SONORA reports the properties it can observe at each layer: encoded source, requested and actual client stream, and platform mixer/output route. Android or device firmware may resample or process audio after the client stream. A matching source and client sample rate does not establish the physical DAC rate or bit-perfect output.

The native engine includes lock-free PCM buffering and a decoder worker. Playback controls and lifecycle operations run outside the real-time audio callback. See [core engine notes](docs/core-engine-completion.md) and the [Redmi routing report](docs/redmi-audio-validation.md) for measured behavior and limits.

## Tests and validation

Run the project checks with:

```bash
./gradlew :core-audio:assembleDebug :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :prototype:assembleDebug
```

Native test targets and device validation procedures are documented in [`docs/`](docs/). Hardware-specific results should be read with their device, route, and test-scope limits; they are not universal guarantees.

## Dependencies and licenses

SONORA uses AndroidX, Jetpack Compose, Media3, Room, Kotlin Coroutines, Oboe, and libFLAC. Native dependency source and license files are maintained in the project. Review the applicable upstream licenses before redistributing builds.

## Contributing

Issues and pull requests are welcome. Include the Android version, device model, selected audio backend, source format, and relevant diagnostics when reporting playback problems. Do not attach private music files, personal library dumps, or unredacted device logs.

## License

No top-level project license is currently declared. Unless a license is added, the SONORA project code is not granted an open-source redistribution license. Third-party components retain their own licenses.
