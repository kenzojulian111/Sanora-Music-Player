# SONORA native prototype — build and validation

## Architecture

Separate :prototype application (com.sonora.prototype), ARM64, Kotlin/Compose diagnostic harness -> NativePlaybackService controller -> JNI NativeEngine -> C++ libFLAC decoder worker -> preallocated SPSC I32 ring -> Oboe callback -> AAudio.

Original :app and its Media3 implementation are retained. The prototype does not link Media3. Stop the original app before testing; do not run both engines together.

## Pinned dependencies

- Oboe 1.11.2, vendored source under prototype/src/main/cpp/vendor/oboe-1.11.2 (Apache 2.0; upstream license retained).
- libFLAC 1.5.0, vendored source under prototype/src/main/cpp/vendor/flac-1.5.0 (upstream licenses retained). Only libFLAC built; Ogg, tools, C++ wrapper, documentation and examples disabled.
- NDK 27.2.12479018 (r27c), CMake 3.22.1, C++17, arm64-v8a.
- Existing AGP 8.13.2 / Gradle 8.13 / Kotlin 2.3.10 / local JDK 17 retained. compileSdk/targetSdk 36, minSdk 26.

Archive SHA256:
- Oboe: fcd94c23221770dd720c458c0f49794c4adbb94568ccdf5aaa05a3bcb1e46bf6
- FLAC: aea54ed186ad07a34750399cb27fc216a2b62d0ffcd6dc2e3064a3518c3146f8

## Behavior and limits

Reads FLAC STREAMINFO and decodes to exact left-aligned signed I32 PCM at unity gain. Mono/stereo only. Requests source rate and channels; disables Oboe format/channel/rate conversions. Requests AAudio Exclusive/LowLatency/I32, retries Shared on open failure, and reports successful open returning Shared. Unsupported I32/rate is currently a transparent failure rather than reduced precision or silent resampling. Android or vendor processing downstream is not verified.

Callback only reads ring and writes PCM/silence with lock-free counters. Decoder, prebuffering, logging, diagnostics and lifecycle work run outside callback. EOF drains and releases endpoint. Foreground service supports screen-off/background execution, audio focus loss stops playback, noisy route stops, and disconnect recovery attempts reopen from beginning once. Recovery behavior is implemented but not verified with audio on hardware. No seek/pause or MediaSession integration in this minimal lab.

Device inspection reports AudioDeviceInfo rates/encodings/channels, route add/remove events and primary-output rate hint. Empty capabilities mean unknown. Stream report separates source/requested/actual properties and includes xrun/starvation/disconnect/decoder counters. No bit-perfect or global AudioFlinger bypass claim.

## Verified results

- :prototype:assembleDebug and :app:assembleDebug: BUILD SUCCESSFUL (1m36s initial native build).
- Subsequent :prototype:assembleDebug :prototype:lintDebug :app:testDebugUnitTest: BUILD SUCCESSFUL (56s). Lint: 0 errors, 7 warnings (not suppressed).
- Native ARM64 tests executed via adb shell on Redmi: PASS, 12 assertions for integer alignment and exclusive-failure retry policy. These tests do not validate actual output fallback or decoding correctness.
- Original app's four queue/seek unit tests remain successful.
- ADB device: model 2312DRA50G, product garnet_id, Android 16/API 36.
- APK install rejected: INSTALL_FAILED_USER_RESTRICTED (Install canceled by user). No prototype audio diagnostics are available yet.

## Pending physical audio matrix

All following remain NOT VERIFIED: FLAC 16/44.1, 24/48, 24/96 output; track/rate switching; Exclusive success; real exclusive failure and Shared retry; forced Shared path; focus interruption; background playback; stream disconnect/recovery; audible PCM correctness; clipping/precision measurement. Three 30-second low-level synthetic stereo FLAC fixtures exist under tools/fixtures. Their encoded subtype/rate were checked using soundfile; they have not been decoded by this engine on hardware.

Enable USB installation on Redmi and permit the APK prompt. Install prototype-debug.apk, use Open FLAC (SAF) or debug fixture launcher, and collect adb logcat -s SonoraNative AAudio Oboe. Force Shared is a separate test control, not evidence of natural Exclusive failure. Record actual stream properties for each source before claiming support.

## Integration gate

Do not replace SONORA's player UI yet. First complete device matrix and PCM/ring stress tests. Then extract native engine behind a Kotlin playback interface, unify audio focus/service ownership, add native seek/state recovery, adapt Media3 session controls to that single engine, and retain the old engine only as an explicitly selected alternative (never concurrent output).
