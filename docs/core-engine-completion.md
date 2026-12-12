# Core native engine completion

Status: **implemented and verified for this prototype milestone** on Redmi Note 13 Pro 5G (`2312DRA50G`, Android 16/API36, ADB `18c5350e`). This supersedes the earlier primitives-only status. No `:app` files or Compose components were changed.

## Runtime architecture and state contract

`DecoderCore` is now the live libFLAC producer and owner of the tested `PcmRing<1<<18>`. It is shared by Oboe and Direct PCM, not a test-only simulation. States: Idle=0, Prepared=1, Playing=2, Paused=3, Draining=4, Stopped=5, Error=6. The C++ control mutex serializes open, pause, resume, seek, close, position snapshots and poll-driven transitions. Decoder EOF/error events are atomic; only control polling changes lifecycle state in response. Open prepares/prefills; Oboe starts immediately through the same resume operation; Direct stays Prepared until its AudioTrack is initialized.

Callback and `readRingPcm` contain no locks, allocation, JNI API calls, sleeps, logging or disk operations. Atomic active-consumer counts plus a sequentially consistent gate let control wait until any prior read finishes before resetting indices. libFLAC and its scratch storage execute only on the decoder worker/control path. Direct PCM remains the explicitly approved managed blocking feeder with preallocated direct buffer and native transition; it is not represented as a hard realtime callback.

Pause gates ring consumption and requests Oboe pause or parks the Direct feeder and pauses AudioTrack, preserving queued PCM and decoder/ring position. Resume restarts the existing output without closing it. Direct retains partially written buffers across pause. Generation changes discard only the old partial buffer after explicit seek/flush acknowledgement.

Seek validates descriptor seekability before changing state, clamps to [0,total], gates consumers, cancels/joins the worker, flushes the ring, increments seekGeneration, and calls libFLAC flush/seek_absolute. Flush is needed because cancellation can leave the decoder ABORTED; STREAMINFO remains intact. At exact totalFrames, EOF is represented directly instead of calling libFLAC on the first frame beyond the source. libFLAC's seek callback can enqueue the first target block; this is included in decoded accounting and checked against reference PCM. Source descriptor ownership is duplicated once and transferred to libFLAC's FILE decoder; finish/delete closes it. Close joins the worker before deleting decoder.

The Oboe path pauses/flushes and records a new frames-read baseline without reopening its stream. Direct seek parks the feeder, pauses/flushes AudioTrack, resets playback-head normalization, seeks the native core, then resumes only if it had been playing. Seek while paused remains paused. Backend/track changes stop/join the managed consumer before native reset and close old output before opening the next one. Stale Direct completion callbacks are guarded by a playback token.

## Telemetry and meaning

JNI APIs: nativePause, nativeResume, nativeSeekToFrame, nativeCanSeek, nativeGetState, nativeGetTotalFrames, nativeGetSampleRate, nativeGetRingSubmittedFrames, nativeGetSeekGeneration, nativeGetSeekBaseFrame, nativeGetActualPlaybackFrame, nativeGetPositionMs, nativeGetDurationMs. nativeUpdateDirectHead supplies the platform head from the service control executor.

- ringSubmittedFrames is an absolute source-frame counter starting at seekBaseFrame. It counts frames removed from the ring into an output/feeder buffer, including a possible pending partial AudioTrack write; it does **not** prove physical presentation.
- Oboe actualPlaybackFrame uses seekBaseFrame plus getFramesRead minus the baseline captured after flush. Direct uses the verified C++ PlaybackHead32 normalizer on AudioTrack playbackHeadPosition; reset occurs on new output/seek flush.
- Actual is clamped against submitted and total using the tested helper. Position/duration use the source rate. Direct snapshots refresh on the control executor, normally every two seconds and after test commands; a getter alone does not call back into Java to force a fresher head reading.
- These are platform output counters, not independently measured DAC timestamps. At pause the output head can settle by a small burst after the request; ring consumption is already stopped. Silence inserted by the platform/callback during starvation can affect hardware counters; no sample-accurate acoustic timeline is claimed under underrun. Source, client and platform/HAL configuration remain separate.

Return codes: 0 success, -1 invalid lifecycle state, -2 nonseekable source, -3 decoder/seek error, -4 output error. Native pull retains -1 drained EOF, -2 invalid pull, -3 decode failure. Corrupt/truncated data sets Error; report/control poll gates the reader and joins/releases native resources. Service then releases managed output. Polling is outside realtime threads.

## Build and installation

`gradlew.bat :prototype:assembleDebug :prototype:lintDebug --console=plain`: **BUILD SUCCESSFUL in 49s**, 52 actionable tasks, 14 executed / 38 up-to-date. Lint: **0 errors, 10 warnings** (existing API constant/dependency/icon warnings, not suppressed). See [build log](device-logs/core-runtime-build.txt).

Two intermediate builds failed because CMake cache/toolchain inputs had future timestamps after the environment timezone/clock change; Ninja repeatedly reported dirty manifest. Future timestamps on project build/CMake input artifacts were normalized to current UTC, without content/system-property changes. Subsequent build passed. Initial ADB commands delivered to the top Activity were not reliable test triggers; verification explicitly used a fresh task via flag 0x18000000. onNewIntent handling was also added. Failed attempts were not counted as successful controls.

Final APK `prototype/build/outputs/apk/debug/prototype-debug.apk` was installed with **adb install -r: Success**, then both backend sequences were rerun. SHA256 `4BD6844262B2D3BE1A2C0AD3FD800F711F8C73B143C1DD5D1AB7F3D25794D3F4`.

## ARM64 native tests executed on Redmi

[Runtime results](device-logs/core-runtime-tests.txt): **PASS, 71,301 assertions** in that run (assertion count depends on scheduling because progress/empty-read checks are included).

- Production DecoderCore opens each real 16/44.1, 24/96, 24/48 fixture and compares consumed samples byte-for-byte with a separate full libFLAC reference decode.
- Four lifecycle cycles per fixture (12 total): start, read, pause, verify no consumption, resume, forward seek to 10 seconds, backward seek to 1 second, negative seek, seek above total, exact EOF state.
- Generation increments and submitted/base/actual resets are asserted; first post-seek samples match reference and contain no stale ring data.
- Full source drain checks all frames of all three files against reference PCM. Actual-position assertions here use a **simulated output counter**, not hardware measurements.
- Malformed input rejection, truncated-stream Error, reopening a good source, nonseekable valid FLAC pipe returning -2 with unchanged state/generation.
- /proc/self/fd and /proc/self/task counts stable after closes; no duplicated descriptor or decoder thread leak observed in this bounded suite. This is not a universal zero-leak guarantee.
- libFLAC prints expected diagnostics for malformed/truncated inputs; they are retained in the log rather than hidden.

[Primitive results](device-logs/core-primitives-tests.txt): **PASS**, 1,000,000 ordered concurrent ring samples across uint32 index wrap; 1,000 quiescent reset/generation checks; playback-head wrap/reset, seek/position clamps; 18 previous PCM packing/alignment/fallback assertions.

Native targets: sonora_core_tests (links production DecoderCore/libFLAC), sonora_native_tests. Built with existing NDK r27c/CMake3.22.1; pushed to /data/local/tmp and executed via adb shell, no emulator.

## Hardware playback controls

The final APK was installed before the final runs. Original com.sonora was force-stopped before prototype playback. Each sequence remained within the same prototype PID `27065`.

### Oboe / AAudio

[Final log](device-logs/core-final-oboe.txt), and [longer first control capture](device-logs/core-oboe-controls.txt):

- 16/44.1 -> 24/96 -> 24/48 sequential opens all return true/Playing without process restart/crash.
- PAUSE / RESUME return 0. In the longer run submitted remained 90,846 throughout pause; platform position settled from 85,554 to 86,436 before remaining stable.
- Forward seek to 882,000 returns 0, base/actual 882,000 (20,000ms), generation1; backward seek to 44,100 returns 0, base/actual 44,100 (1,000ms), generation2.
- Last 48 kHz track seeks to 1,392,000 then drains to submitted=actual=total=1,440,000; state Stopped, position30,000ms. Output closes. Observed starvation/decodeError/disconnected remained0.
- Exclusive request still returns Shared on this device; this milestone does not change the previous routing/fidelity conclusions.

### Direct PCM / AudioTrack

[Final log](device-logs/core-final-direct.txt), [longer control capture](device-logs/core-direct-controls.txt):

- 16/44.1 -> 24/96 -> 24/48 all open true/Playing with new AudioTrack sessions, same PID, Oboe unopened.
- PAUSE / RESUME return0. Longer run submitted stayed225,280 while paused, while actual settled192,000->195,840.
- Seek while paused to1,920,000 (20s at96k) returns0 and remains Paused; explicit resume starts playback. Backward seek96,000 returns0 and generation2, actual/base96,000.
- Final48k track seeks1,392,000, then EOF completion explicitly logs Stopped with submitted=actual=total1,440,000 and position30,000ms, followed by AudioTrack release.
- Observed underrun/starvation/decodeError counters0. Native/managed output configuration is not evidence of DIRECT routing or bit-perfect output; earlier MIXER48k finding is not superseded.

Commands (debug prototype launcher only; no UI additions):

```text
adb shell am start -f 0x18000000 -n com.sonora.prototype/.LabActivity --es fixture test-24-96000.flac --ez direct true
adb shell am start -f 0x18000000 -n com.sonora.prototype/.LabActivity --es command PAUSE
adb shell am start -f 0x18000000 -n com.sonora.prototype/.LabActivity --es command RESUME
adb shell am start -f 0x18000000 -n com.sonora.prototype/.LabActivity --es command SEEK --el frame 1920000
```

## Files and remaining limits

New: decoder_core.h, core_runtime_tests.cpp. Modified: core_primitives.h, engine.cpp, CMakeLists.txt, NativeEngine.kt, DirectPcmAudioOutput.kt, NativePlaybackService.kt, LabActivity.kt (ADB handling only), this report and device evidence. No main application integration.

Verified scope is bounded lifecycle/control/rate-switch testing, not an endurance certification. New listening confirmation, loopback precision/timing, arbitrary device disconnects, focus-loss stress, every possible SAF provider, long-duration head wrap on actual hardware, and prolonged resource profiling were not performed in this run. Counter-wrap math is unit tested. Cancel/join can still wait on a blocking provider read: nonseekable seek rejection is verified, but interruption of a stalled remote SAF provider is not guaranteed. For production, add provider cancellation/timeouts and extended device stress before adopting this engine in :app.
