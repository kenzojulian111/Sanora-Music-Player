# Phase 1 route validation · 14 December 2026

Windows BUILD-VERIFIED and UNIT-VERIFIED. Redmi 2312DRA50G speaker DEVICE-VERIFIED and Android suites INSTRUMENTATION-VERIFIED. See [routing policy](../AUDIO_ROUTING.md) and [baseline](../baseline/device.md).

## Automated evidence

| Check | Result |
| --- | --- |
| JVM | 67 app and 28 core tests passed. Zero failures, errors or skips. Includes 20 coordinator, 10 profiler and plan, 5 negotiation and 2 provider tests. |
| Negotiation | Source rate first, preserving integers before float, manual backends, matching mixer masks, no synthetic or higher rate, fallback order, shared grants, open failures and disconnection covered with simulated inputs. |
| Lifecycle | Virtual time covered duplicate events, a 150 ms debounce, stale replacement, 40 concurrent opens, interrupted handoffs, pause, seek, stop, errors, release and wake intent. A 96,017-frame checkpoint at 96 kHz survived replacement. A rate change used elapsed time. |
| Native primitives | Windows x64 C++17 host test passed. It checked one million concurrent ring samples, 1,000 generation resets, counter wrap, position bounds, PCM packing, filter behavior and rejection of upsampling. |
| Android | 18 of 18 instrumentation tests passed in 40.582 s. Both ARM64 executables passed. The decoder suite completed 2,964,135 assertions in 10.914 s including reference PCM, 100 seeks, 50 switches, gapless, malformed input, simulated stalls and resource checks. |

## Device cases

| Endpoint or action | Required observation | Status |
| --- | --- | --- |
| Built-in speaker | Both source rates opened at the client. Android mixed at 48 kHz. See below. | DEVICE-VERIFIED |
| Wired analog | Insert during playback and while paused. Check generation, resumed source frame, one renderer and actual sharing. Unplug under the noisy policy. | UNVERIFIED |
| USB audio on API 34+ | Match the returned integer format and channel mask. Capture preference acceptance, readback, routed ID and cleanup. Record unsupported or empty lists separately. | UNVERIFIED |
| USB attach and detach | Confirm one reopen for a burst of notifications, no surprise resume and no permission prompt for Android routing. Verify a non-audio USB device has no effect. | UNVERIFIED |
| Bluetooth and HDMI | Compare selected media route with opened output. Record missing hardware and codec information as unknown. | UNVERIFIED |
| Screen on and off | Repeat play, pause, seek, disconnect and reconnect. Inspect the actual wake lock while playing, after pause, at EOF and after service stop. | UNVERIFIED |

## Speaker evidence

Cold launches measured 1,767, 1,748 and 1,569 ms. The existing completed scan job retained the same enqueue time across a controlled cold start. The before and after library rows matched for tracks, folders, playlists, membership, favorites and cached lyrics. Playback added one history row and one event. Private logs, captures and backups stayed off Git.

| Source | Client | Session from AudioFlinger | Output thread |
| --- | --- | --- | --- |
| 16-bit 44.1 kHz | Shared AAudio I16 at 44.1 kHz | 35849 | AudioOut_D, 48 kHz MIXER |
| 24-bit 96 kHz | Shared AAudio I24 at 96 kHz | 35857, 35865, 35881 | AudioOut_D, 48 kHz MIXER |
| 24-bit 96 kHz | AudioTrack packed 24 at 96 kHz | 35873 | AudioOut_25, 48 kHz MIXER |

The UID, client rate and concurrent audio policy dump matched each active session. Signal Path showed the Exclusive request, Shared grant, device ID 3 and the 96 to 48 kHz mismatch. AAudio exposed no client session ID in the app. Auto → Direct PCM → Auto progressed from 47.04 to 49.40 to 51.86 seconds. Shuffle and repeat advanced from 62.36 to 67.42 seconds. A manual next moved from 44.1 to 96 kHz. A simulated noisy event paused at 31.26 seconds. The power log recorded wake lock release on pause. Sampled XRuns, underruns, ring starvation and provider timeouts were zero. The speaker was muted. These observations cannot establish audible continuity or DAC bypass. Further physical runs are deferred to Phase 13.

## Reproduction

Use the [baseline Gradle tasks](../baseline/build.md) without `--rerun-tasks`. Host primitives require a C++17 compiler and threads. The Windows check used portable Zig 0.13.0 with `zig c++ -std=c++17 -O1 -g0 core-audio/src/main/cpp/native_tests.cpp -o native_tests.exe` and ran that executable. For the ARM64 tests use the two CMake executables and the three fixtures listed in the build record. On a compatible test device, after placing them in `/data/local/tmp/sonora/` with executable permissions, run these checks.

```text
adb shell /data/local/tmp/sonora/sonora_native_tests
adb shell /data/local/tmp/sonora/sonora_core_tests /data/local/tmp/sonora/test-16-44100.flac /data/local/tmp/sonora/test-24-48000.flac /data/local/tmp/sonora/test-24-96000.flac
adb shell dumpsys media_session
adb shell dumpsys media.audio_policy
adb shell dumpsys media.audio_flinger
adb shell dumpsys power
```

For each route, align the session ID, playback generation and timestamp with the app's Signal Path snapshot. Keep the requested and opened rates, channels, formats, sharing, stage-specific fallback reason, XRuns and starvation counts separate. Preserve the checkpoint before and after a route change. Leave unavailable counters blank. No physical bit-perfect, latency or dropout result is established here.
