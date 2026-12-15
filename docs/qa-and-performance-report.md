# SONORA 1.0 testing and performance

December 13, 2026 · Redmi Note 13 Pro 5G · [Audio engine comparison](engine-comparison.md) · [Download and installation](../README.md)

All 86 JVM and Android tests passed, as did both C++ test suites. SONORA converted 24-bit/96 kHz FLAC to 48 kHz for wired headphones and the phone speaker. Album grid frame times improved. Lyrics still missed the 120 Hz frame budget.

## Hardware and software

| Component | Configuration |
|---|---|
| Device | Redmi 2312DRA50G, SM7435 SoC, ARM64, 7,476,696 KiB of RAM reported by the kernel |
| System | Android 16, API 36, HyperOS 3.0, 1220 × 2712 display set to 120 Hz |
| Library | 219 tracks, 159 albums, 101 artists, 1 folder, 0 CUE albums. The Hi-Res filter returned 14 albums. |
| App | SONORA 1.0 (1), `com.sonora`. Jetpack Compose, Room 2.8.4, WorkManager 2.12.0, Media3 1.8.0 |
| Audio | C++17, libFLAC 1.5.0, Oboe 1.11.2, Direct PCM via AudioTrack |
| Build | Windows, JDK 17, Gradle 8.13, AGP 8.13.2, Kotlin 2.3.10, SDK 36, NDK 27.2.12479018, CMake 3.22.1 |

The device ran the **debug build** for app tests. The signed release APK targets ARM64 to match the native library. It passed zip alignment and v2 and v3 signature checks. The phone’s debug installation used a different signing key, so we left it in place to preserve local data. We did not install the release build on this phone.

## Automated tests

| Suite | Passed | Failed | Skipped |
|---|---:|---:|---:|
| JVM · core-audio | 16 | 0 | 0 |
| JVM · app | 52 | 0 | 0 |
| [Android instrumentation](../app/src/androidTest/java/com/sonora/PlaybackUiTest.kt) | 18 | 0 | 0 |
| **Total** | **86** | **0** | **0** |

Instrumentation took 41.99 seconds. Tests covered mini-player drags, interrupted tab animations, seeking, queue order, list playback, contrast, Hi-Res badges, search, profile editing, lyrics selection, and caching across providers. The lyrics focus test verified that the first tap restores the controls without seeking. Some tests used sample data.

Gradle builds and lint completed successfully. App lint reported **0 errors and 19 warnings** in the ARM64 configuration. Findings included dependency and target SDK updates, ChromeOS x86_64 support, KAPT, and the exported MediaSession service.

We ran two additional ARM64 C++ test programs via ADB using the RelWithDebInfo build. Their internal checks are separate from the 86 tests above.

- [sonora_native_tests](../core-audio/src/main/cpp/native_tests.cpp) passed. One million samples passed through the ring buffer in order. The suite also covered index boundaries, 1,000 resets, PCM formats, and fallback policies.
- [sonora_core_tests](../core-audio/src/main/cpp/core_runtime_tests.cpp) passed 2,960,822 checks in this run. It used three 30-second FLAC files at 16-bit/44.1 kHz, 24-bit/48 kHz, and 24-bit/96 kHz. A simulated output consumed samples during 100 seeks spaced about 30 ms apart. Another test ran 50 cycles of opening a file, preparing the next track, and closing the stream. Coverage also included PCM comparisons, gapless transitions, empty files, truncated and corrupt streams, and a stalled pipe. File descriptor and thread counts returned to baseline. The simulated output cannot measure physical DAC latency.

## Native playback and Media3 on the Redmi

We played the same quiet, 30-second stereo FLAC file at 24-bit/96 kHz in both modes. SONORA ran in the background with the screen on, USB cable connected, and wired headphones active. Each run reopened the file, warmed up for about four seconds, measured process CPU time for about 8.2 seconds, and sampled proportional set size (PSS). We used the order A–B–B–A–A–B to reduce the effect of test order. A used Auto with libFLAC and Sinc64. B used Force Media3. Playback advanced throughout all six measurements.

| Mode | Median CPU (% of one core) | CPU range | Median PSS | PSS range |
|---|---:|---:|---:|---:|
| A · libFLAC → Sinc64 → Direct PCM at 48 kHz | 35.90% | 23.71–38.23% | 152.3 MiB | 150.7–164.5 MiB |
| B · Media3 ExoPlayer | 28.76% | 27.72–29.31% | 163.3 MiB | 153.4–172.3 MiB |

Media3 used less app CPU time at the median. The native path used less memory at the median. Both ranges overlapped. App CPU time includes native 96 → 48 kHz conversion and excludes work in separate Android codec and mixer services. Three short runs per mode cannot establish battery life, decoder efficiency in isolation, or sound quality.

<details>
<summary>All six runs and calculation method</summary>

| Run | Seconds | CPU ticks | PSS (KiB) |
|---|---:|---:|---:|
| A1 | 8.141 | 193 | 168398 |
| B1 | 8.188 | 240 | 176447 |
| B2 | 8.188 | 227 | 167202 |
| A2 | 8.218 | 295 | 155914 |
| A3 | 8.187 | 313 | 154309 |
| B3 | 8.172 | 235 | 157040 |

We calculated CPU usage as `100 × Δ(utime + stime) / (CLK_TCK × seconds)` using `/proc/PID/stat` through `run-as` on the debug build. The phone reported 100 ticks per second. Durations came from the host’s monotonic clock and include ADB latency. Calculations used unrounded durations. We divided TOTAL PSS from `dumpsys meminfo` by 1,024 to obtain MiB. Foreground UI samples are separate from these background measurements.

</details>

## Audio and stability

- The [speaker Signal Path screenshot](screenshots/sonora-v1-signal-redmi.png) shows a stereo 24-bit/96 kHz FLAC source at 3,481 kbps. Direct PCM received packed 24-bit samples at 48 kHz with 0 dB gain. Android did not report the physical DAC rate. XRun, starvation, and decode error counters read zero at capture time.
- All three native runs on wired headphones used AudioTrack at 48 kHz with zero underruns and starvations when checked. Media3 does not expose the native ring counters. On a 96 kHz track with lyrics, seeking to 180,753 ms placed the playback head at frame 17,352,288. At pause, 211,433 ms into the track, the underrun, starvation, and decode error counters still read zero.
- In [earlier testing](redmi-audio-validation.md), AudioFlinger placed a 96 kHz session on a 48 kHz mixer. The [direct_pcm profile](hal-direct-pcm-inspection.md) in Android’s audio policy describes an available configuration. We have no evidence of mixer bypass on the 3.5 mm jack, an external USB DAC, or a dedicated audio player.
- During a background playback check, MediaSession advanced from 111,320 to 141,360 ms with the audio wake lock active. The screen stayed on. This check provides no measurement of battery use or Compose activity with the screen locked.

## Startup and UI performance

Two cold launches with `am start -W` reported TotalTime values of 1,822 and 1,827 ms, compared with one baseline run of 2,083 ms. These values measure Activity launch time. The library loaded from the cached catalog. No SONORA scan worker was visible at inspection. The [automatic startup scan](library-and-gapless-engine.md) requires an empty catalog and a saved folder.

After warm-up, we reset `dumpsys gfxinfo com.sonora` for each scenario. The tab test cycled through Home → Library → Albums → Search → Home three times. The album test used five pairs of up and down swipes, each lasting 400 ms. For lyrics focus, we observed the same passage near the end of a song for about 13 seconds after the controls disappeared.

| Debug scenario | Janky frames / total | Legacy jank | Frame time p50 / p90 / p95 / p99 (ms) | GPU p95 | PSS |
|---|---:|---:|---:|---:|---:|
| Tabs · baseline | 0 / 1,848 | 48.16% | 13 / 22 / 29 / 48 | 10 ms | 243.0 MiB |
| Tabs · revised | 0 / 1,770 | 53.22% | 11 / 19 / 26 / 53 | 6 ms | 247.3 MiB |
| Album grid · baseline | 0 / 1,820 | 17.25% | 12 / 15 / 16 / 18 | 10 ms | 277.7 MiB |
| Album grid · revised | 0 / 1,986 | 24.87% | 10 / 12 / 13 / 16 | 7 ms | 283.6 MiB |
| Lyrics · baseline | 107 / 536 (19.96%) | 87.31% | 25 / 38 / 46 / 61 | 21 ms | — |
| Lyrics · revised | 25 / 322 (7.76%) | 77.64% | 17 / 44 / 48 / 57 | 25 ms | 248.1 MiB |

Android’s current and legacy counters use different definitions of jank. A zero count in the current metric does not guarantee every frame finished within 8.33 ms. **All three scenarios missed the p95 target of 8 ms.** Lyrics had a smaller proportion of janky frames after the revision, while p95 rose from 46 to 48 ms. Temperature, background processes, frame count, audio routing, and device state varied. Measurements from one phone running a debug build cannot predict release performance across devices.

## Reproduce the checks

Use JDK 17 and run the following commands from the project root. On Windows, use `gradlew.bat`. Install both the debug app and test APK on a test device before running instrumentation.

~~~sh
./gradlew :core-audio:assembleDebug :core-audio:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w com.sonora.test/androidx.test.runner.AndroidJUnitRunner
adb shell am force-stop com.sonora
adb shell am start -W com.sonora/.MainActivity
adb shell dumpsys gfxinfo com.sonora reset
# Run one UI scenario before collecting results.
adb shell dumpsys gfxinfo com.sonora
adb shell dumpsys meminfo com.sonora
~~~

Use the [engine comparison procedure](engine-comparison.md) to test other players under equivalent conditions.
