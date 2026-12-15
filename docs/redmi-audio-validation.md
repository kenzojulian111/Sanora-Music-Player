# Redmi Exclusive mode and the 96 kHz output path

> Historical test. Raw device logs are kept locally. See the [v1.0 results](qa-and-performance-report.md) for the current build.

On December 12, 2026 (device date), we retested 24-bit/96 kHz FLAC playback with Force Shared off. We inspected the stream, mixer and hardware abstraction layer (HAL) without changing the app shell or audio pipeline.

**Both the wired headset and speaker opened in Shared mode.** The app stream ran at 96 kHz, while the mixer and HAL output ran at 48 kHz. The physical DAC clock remains unknown.

## A. Verified results

ADB reported status `device` for a Redmi Note 13 Pro 5G, model `2312DRA50G`, running Android 16 (API 36), build `OS3.0.303.0.WNRIDXM`. Installing the diagnostic APK with `adb install -r` returned **Success**. The activity and service ran without a crash in the test logs. The listener confirmed the tone was audible. The listening check did not measure fidelity.

The project fixture `tools/fixtures/test-24-96000.flac` contains a 30-second synthetic stereo tone (2,880,000 frames). The first attempt returned `ENOENT` because the file was missing from the app's `filesDir`. Playback succeeded after we copied it there with `run-as`.

The launcher passed `--ez shared false`. Native logs confirmed the Exclusive request, and the UI dump showed `checked="false"`.

| Layer | Source or request | Observed result |
| --- | --- | --- |
| Source STREAMINFO | 24-bit FLAC, 96,000 Hz, stereo | 24-bit, 96,000 Hz, 2 channels |
| Decoder PCM / ring buffer | Signed I32, left-aligned source bits, interleaved stereo | I32, unity gain, no app DSP or sample rate conversion |
| Oboe/AAudio stream | Exclusive, 96,000 Hz, I32, stereo, LowLatency | **Shared, 96,000 Hz, I32, stereo, performance mode None** |
| AAudio hardware getters | No override | **48,000 Hz, I24, 2 channels** |
| Active AudioFlinger mixer | System configuration | **48,000 Hz, PCM_FLOAT, stereo** |
| Framework output to HAL | Framework configuration | **48,000 Hz, PCM_24_BIT_PACKED, stereo** |
| Physical endpoint / DAC clock | Unmeasured | **No independent verification** |

I24 describes the packed 24-bit format the platform reported. Mixing, gain and vendor effects may still affect the precision of the original samples.

The first run used wired headset ID `2068` (h2w), session `18745` and track `1948`, as recorded in the initial audio policy and AudioFlinger dumps. The run with the added hardware getters used speaker ID `3`. Both routes returned Shared/96 kHz/I32 and used mixer output 13 at 48 kHz.

The final speaker run used PID `11037`, UID `10398`, session `18785`, track `1951` and port `2086`. The final AudioFlinger dump placed SONORA's active 96 kHz/I32 track on thread `AudioOut_D`, I/O handle `13`, type MIXER, at 48 kHz.

The stream stayed in `Started` throughout the 30-second run. The log recorded zero stream XRuns, zero callback starvation events, `decodeError=0` and `disconnected=0`. At the end of the file, the log showed `eof=1` and state `Stopped`. The service reported that it released the endpoint, `AAudioStream_close` returned 0, and the activity stayed alive. Global FastMixer counters include system history and cannot isolate SONORA stream XRuns.

## B. Requests the platform did not grant

- Opening the stream returned `AAUDIO_OK` with Shared mode. The fallback message was `Endpoint returned Shared despite Exclusive request` and the Exclusive error was `none`.
- The platform downgraded the request during a successful open. This left the app's explicit Shared retry after an open error untested.
- The platform returned performance mode None for the LowLatency request.
- The client stream retained 96 kHz. The framework reported 48 kHz at the HAL boundary.

## C. Limits of the test

We did not measure the DAC clock, effective analog precision, resampler filter quality, clipping, noise, distortion or internal HAL/vendor DSP processing beyond the reported boundary. We did not compare loopback samples bit for bit. The evidence cannot establish bit-perfect playback, AudioFlinger bypass or physical 96 kHz output.

Other rates, formats or routes may still support Exclusive mode. This investigation did not repeat tests for 16-bit/44.1 kHz, 24-bit/48 kHz, rate changes, audio focus interruptions, prolonged background playback or disconnect recovery. The prototype lacked pause and resume at the time.

## D. Interpreting the HAL diagnostics

The 48 kHz primary output hint and `AudioDeviceInfo` rates of `[48000]` describe the route profile. A Shared stream can accept 96 kHz while the framework mixes at the 48 kHz output rate.

AAudio hardware getters report platform values. They cannot measure the physical endpoint directly. A value of 0 or Unspecified means the information is unavailable. Public app APIs expose only part of the mixer configuration, so we matched the active track across `dumpsys media.audio_flinger` and `dumpsys media.audio_policy`.

The final AAudio dump showed no Exclusive or Shared MMAP endpoint. AudioFlinger showed the active track, consistent with AAudio using AudioTrack and the mixer. The successful open exposed neither a vendor reason nor an error code for the downgrade.

## E. Exclusive mode on this device

We checked the actual mode after opening each stream. **Neither tested route granted Exclusive mode** for an AAudio Exclusive/LowLatency request at I32/96 kHz. The test did not automatically change MMAP properties, security settings, routing or device effects.

## F. Source sample rate

The source, requested stream and actual stream all ran at 96,000 Hz. The mixer, hardware getters and HAL output all reported 48,000 Hz. We could verify retention of the source rate only as far as the client stream.

## G. Downstream conversion

The active I32/96 kHz track fed a float/48 kHz mixer with packed I24/48 kHz output to the HAL. This configuration strongly indicates **resampling from 96 to 48 kHz in the framework mixer** and downstream format conversion. SONORA's session effects also used 48 kHz float for both input and output. We did not identify the filter or measure any additional resampling inside the HAL.

The dump showed enabled vendor effects, including MiSound and Volume listener for Music. We left them enabled and did not measure their impact on the signal. We added no EQ, DSP, normalization, manual sample rate conversion or gain adjustment to SONORA.

## Changes and build results

- The changes to `prototype/src/main/cpp/engine.cpp` displayed the requested sample rate and channel count, added `getHardwareSampleRate`, `getHardwareChannelCount` and `getHardwareFormat`, and labeled the limits of mixer inspection. All readings ran on the diagnostic path, outside the real-time callback.
- Raw evidence stayed in the local `docs/device-logs/` directory. The app shell and dependencies stayed unchanged, with Oboe 1.11.2, libFLAC 1.5.0, NDK r27c and CMake 3.22.1.
- The first incremental build reused the old binary, so we excluded that run from hardware getter results. We rebuilt the native library with CMake, repackaged the APK and verified the new hardware labels after installation.
- `gradlew.bat assembleDebug :prototype:lintDebug --console=plain` reported **BUILD SUCCESSFUL in 20s** for both app modules. Of 89 actionable tasks, 3 ran and 86 were up to date. Prototype lint reported **0 errors and 7 existing warnings**. The initial build also reported an SDK XML tools version warning.
- The APK at `prototype/build/outputs/apk/debug/prototype-debug.apk` measured 13,343,178 bytes. Its SHA-256 was `32C089915FD61D4083F9D50CD5E07F35F59E66F2D63C40635A662960E11C78C4`.

At the end of this test, the engine had yet to reach the main UI. This report updates the installation status and device tests documented in the [initial prototype build report](native-prototype-validation.md).

We recommended displaying the source, client stream and platform hardware separately, including Shared mode and the downstream 48 kHz rate. Avoid adding sample rate conversion or DSP to hide the difference. Run loopback tests across a controlled set of routes and formats before making further fidelity claims.
