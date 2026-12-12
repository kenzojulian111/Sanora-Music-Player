# Direct PCM prototype: implementation and Redmi verification

## Result

**Implemented, built, installed, played, and inspected on Redmi. The requested DIRECT 96 kHz routing was NOT obtained.** Public support queries report direct bitstream support, but the active PCM track goes to a 48 kHz MIXER thread. These are separate findings, not contradictory success claims.

Device: ADB `18c5350e`, status device, Redmi Note 13 Pro 5G / `2312DRA50G`, Android 16/API 36. Tests use `tools/fixtures/test-24-96000.flac`, 30 seconds, FLAC 24-bit/96 kHz/stereo. User confirmed audible sound for this Direct PCM test. This is listening confirmation, not a fidelity measurement. Original `com.sonora` was force-stopped; no properties, root settings, policy files, gain or vendor effects were changed.

## Implementation

- Existing libFLAC worker and preallocated lock-free SPSC I32 ring remain the single PCM producer. `openDirect()` closes the previous stream and skips all Oboe open/start operations. Normal AAudio backend remains available.
- A direct ByteBuffer is allocated and bound once on the control thread. `readDirectPcm(maxFrames, bytesPerSample)` uses its registered address; its hot native body has no JNI API calls, locks, allocation, logging, sleeps or I/O. The managed/native transition itself remains necessary. Return values: frames consumed, 0 empty, -1 drained EOF, -2 invalid request, -3 drained decode error.
- Packing uses upper 24 bits of left-aligned I32 into little-endian packed PCM, or all 32 bits into little-endian I32. No gain, dithering, SRC or DSP. 32-bit sources are never automatically truncated to packed 24-bit.
- DirectPcmAudioOutput queries profiles and both candidate support masks, prefers supported packed 24-bit for <=24-bit sources, otherwise supported I32; unsupported requests fail unless the explicit force toggle is selected. Forced mode tries I32 but does not guarantee DIRECT routing.
- Correction to requested API names: the support-mask API is **AudioManager.getDirectPlaybackSupport**, static and available since API 33. API 29 provides AudioTrack.isDirectPlaybackSupported (boolean only). Older platforms do not expose the same mask API. Integer packed-24/I32 AudioTrack output requires API 31+; older devices fail transparently.
- AudioTrack uses media/music, source rate/channel mask, MODE_STREAM, PERFORMANCE_MODE_NONE and a frame-aligned 4x minimum buffer. One urgent-audio writer thread pulls into the preallocated buffer, handles partial blocking writes, sleeps briefly on empty ring, checks native errors/DEAD_OBJECT, and drains playback head before EOF completion (5-second bounded drain timeout). Normal-loop diagnostics/string formatting/logging run on the service control executor, not writer.
- Stop pauses/flushes to unblock writes, joins the sole consumer, releases AudioTrack, then stops/joins native decoder. Track/backend changes perform that same ordering before reset. Focus loss and noisy route stop both backends; Direct device removal stops and requires explicit restart. Recovery is not claimed tested.
- Compose selector: AAudio (Oboe) / Direct PCM (AudioTrack), plus an explicit unsupported-format force toggle. UI displays source/native report and Direct query/client diagnostics; platform mixer/HAL still require correlated dumpsys inspection.

## Hardware evidence

Installed APK: adb install -r returned **Success**. Debug launch:

```text
adb shell am start -n com.sonora.prototype/.LabActivity --es fixture test-24-96000.flac --ez direct true
```

Force unsupported toggle was false. Query result:

```text
Support packed24=4 (DIRECT_BITSTREAM_SUPPORTED) I32=4 (DIRECT_BITSTREAM_SUPPORTED); force=false
```

Neither result is DIRECT_NOT_SUPPORTED or an offload bit. PCM encoding 21 (packed24) was selected. The framework constant name BITSTREAM_SUPPORTED does not mean this FLAC file was passed as compressed bitstream: libFLAC still decodes it to PCM.

Final APK run: [logcat](device-logs/direct-final-logcat.txt), [AudioFlinger](device-logs/direct-final-flinger.txt), [audio policy](device-logs/direct-final-policy.txt). Session correlation:

```text
CLIENT AudioTrack rate=96000 channels=2 encoding=21 bufferFrames=30752 underruns=0 session=18945 routedDevice=2088
OUTPUT: Direct PCM; Oboe unopened

Output thread ... name AudioOut_25 ... type 0 (MIXER):
  I/O handle: 37
  Sample rate: 48000 Hz
  HAL format: 0x6 (AUDIO_FORMAT_PCM_24_BIT_PACKED)
  Processing format: 0x6 (AUDIO_FORMAT_PCM_24_BIT_PACKED)
  Output devices: 0x4 (AUDIO_DEVICE_OUT_WIRED_HEADSET)

track 1970 active=yes client=28829/10398 session=18945 port=2123 format=00000006 SRate=96000
```

The policy log independently assigns session 18945 to output 37, flags 0x8 (deep buffer), not DIRECT. Historical DIRECT thread entries also exist in the dump; they are not the current track and cannot establish success. The active track's session/port is the decisive evidence.

| Layer | Verified configuration |
| --- | --- |
| Source | FLAC 24-bit / 96000 Hz / stereo |
| Decoder/ring | signed I32, left-aligned source bits |
| Client AudioTrack | packed24 / 96000 Hz / stereo, performance NONE requested |
| Active platform output | MIXER AudioOut_25 / handle 37 / 48000 Hz |
| Framework-HAL boundary | packed24 / 48000 Hz / wired headset |
| Physical DAC precision/clock | Not independently measured |

The mismatch supports downstream framework resampling 96->48 kHz. In contrast to the previous AAudio run on AudioOut_D, this run uses deep-buffer AudioOut_25, whose reported processing format is packed24. Effect internals may still use float; vendor Volume listener and other effects remain visible. No bit-perfect or AudioFlinger bypass claim is made. No hidden/reflection API was used to force a private DIRECT flag; PERFORMANCE_MODE_NONE and successful support queries do not themselves request/guarantee that flag.

Initial full run session 18929 completed with `Direct PCM EOF drained` and AudioTrack destructor/release logs. See [complete initial log](device-logs/direct-playback-complete-logcat.txt). Observed underruns, ring starvation, and decode errors were 0. Final-run completion is captured in final log. Activity did not crash during these runs.

## Build and tests

- `gradlew.bat :prototype:assembleDebug :prototype:lintDebug --console=plain`: **BUILD SUCCESSFUL in 19s**, 52 actionable tasks (3 executed / 49 up-to-date). [Build log](device-logs/direct-build.txt).
- Lint: **0 errors, 10 warnings**. Seven existing warnings remain; three InlinedApi warnings concern API31 encoding constants after a runtime API31 check, which lint does not infer through Kotlin check(). Kotlin also warns about the deprecated API29 boolean fallback. No warnings were suppressed.
- Native tests run on ARM64 Redmi: **PASS, 18 assertions**, including packed24/I32 min/max/zero/negative packing plus existing alignment and fallback policy tests. [Test output](device-logs/direct-native-tests.txt). These are not fidelity or stress tests.
- APK: `prototype/build/outputs/apk/debug/prototype-debug.apk`, SHA256 `D0183CB856A2D122CE50DF6C2085FA6967EAD263916B520E392ADC34B5522D8D`. Reinstalled successfully after the final build.

## Files changed

New: `prototype/src/main/java/com/sonora/prototype/DirectPcmAudioOutput.kt`, this report, and captured device logs. Modified: `engine.cpp`, `pcm_policy.h`, `native_tests.cpp`, `NativeEngine.kt`, `NativePlaybackService.kt`, `LabActivity.kt`. Dependencies, Gradle stack, application shell and main app files remain unchanged.

## Limits and next technical decision

Verified playback uses packed24, not the I32 output candidate; I32 packing is unit-tested but its AudioTrack hardware route is not validated. Forced unsupported query, physical unplug/reconnect, focus interruption, track/backend switching stress, all sample-rate permutations and bit-accurate loopback remain unverified. Do not generalize this wired-headset result to every route/profile.

Keep this as an experimental comparison backend. Vendor policy advertises Direct PCM and public queries confirm support, but the requested plain public AudioTrack Builder configuration does not bind this track to it. Investigate public route/mixer preference policy controls separately before adopting a production direct-output strategy; do not silently change DSP, force rates, use hidden flags, or claim DIRECT based only on support bits. No main player UI integration was performed.
