# Native audio prototype: technical investigation

Scope: isolated prototype, not integrated into SONORA UI. Existing Media3 playback must not run concurrently with native output. Prototype acceptance requirements are pending: user message ends at section 5.

## Findings

- Oboe Exclusive is endpoint access, not a guarantee of exclusive ownership of every output path. Other endpoints can still produce audio. It does not prove bit-perfect output or eliminate vendor/hardware processing.
- Request AudioApi::AAudio explicitly. API 26 support exists but device behavior varies. Report unavailable AAudio rather than silently switching to OpenSL ES.
- Request SharingMode::Exclusive; inspect getSharingMode even on successful open. A successful open can differ from requested settings. On exclusive open failure, attempt Shared and retain original failure and fallback reason.
- Explicitly disable Oboe sample-rate conversion (SampleRateConversionQuality::None), channel conversion and format conversion. Do not assume defaults are transparent. Set source sample rate and channel count. Validate returned values before playback.
- Request integer output matching decoded precision where supported; consider I16, I24 or I32 only after checking API/endpoint support and exact packing. A float fallback requires an explicit precision/conversion diagnostic; 32-bit FLAC integers cannot all be represented exactly by float32. No implicit gain changes, ReplayGain, EQ or normalization.
- AAudio stream settings describe the application stream, not a verified DAC clock or the entire downstream signal path. An accepted source rate alone does not prove that the HAL or hardware avoids conversion.
- If the source rate cannot open, first fail transparently. A later explicitly selected endpoint-rate conversion policy is separate from exclusive-to-shared fallback. Do not silently force 48 kHz.

## Proposed architecture

Kotlin PlaybackController -> JNI NativeEngine -> libFLAC worker -> bounded preallocated SPSC PCM ring -> Oboe data callback -> AAudio endpoint.

Use official libFLAC as candidate decoder, pinned stable release with license review and minimal build options. Decode from a duplicated Storage Access Framework content FD, supporting bounded read/seek callbacks where the provider allows seeking. Handle non-seekable providers explicitly. Do not rely on filesystem paths for content URIs.

Read STREAMINFO before opening output. Keep source bit depth/sample rate/channel count separate from actual stream fields. Decode on a worker thread. Validate precision conversions, sign extension and interleaving using fixtures before connecting output.

Audio callback only consumes preallocated PCM, updates lock-free counters, and zero-fills on underrun. No JNI, logging, disk I/O, mutex waits, decoder calls, stream recreation or allocations in callback. Collect diagnostics outside callback. Verify atomic types are lock-free for target ABIs.

Serialize open/start/pause/stop/seek/close on a control thread. A seek stops consumption, coordinates decoder and resets ring with generation tracking. On disconnect, enqueue an event; close/reopen outside callbacks and preserve a safe source position. Release streams, worker, FD and decoder on all error paths. Release exclusive endpoint when no longer needed.

Kotlin owns audio focus and noisy-route handling. Native controller reacts to focus loss; no automatic ducking/gain processing in fidelity mode. Existing ExoPlayer service must be inactive for prototype sessions.

## Diagnostics contract

Source: FLAC STREAMINFO, duration when known, decoded PCM representation.
Requested: API, rate, channels, format, sharing/performance mode, device ID, conversion policy.
Actual: API, rate, channels, format, sharing/performance mode, device ID, buffer capacity/size/burst, available xrun counter.
Events: open failures, shared fallback, disconnect/reopen, route change, ring starvation, xruns and terminal errors. Distinguish app starvation from endpoint xruns and unknown counters.

Use AudioManager.getDevices(GET_DEVICES_OUTPUTS), AudioDeviceCallback and AudioDeviceInfo sampleRates/encodings/channelCounts. Empty capability arrays mean unspecified, not unsupported. AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE is a primary-output hint, not a guaranteed native rate of every route. Register/unregister callbacks with lifecycle. Snapshot active stream after opening and after each recreation; routing notifications do not prove unchanged configuration.

## Validation plan (pending user acceptance criteria)

- Host tests: ring wraparound, producer/consumer bounds, underrun silence, EOS drain, seek generation, PCM conversion boundary values and decoder error propagation.
- Decode known FLAC fixtures (16/24-bit, 44.1/48/96 kHz, mono/stereo), compare PCM and STREAMINFO with known fixture truth.
- Physical device only: actual exclusive vs shared, audio focus, screen-off behavior if required, route removal, unsupported source format/rate, lifecycle/resource release. Never infer hardware behavior from build success.
- No bit-perfect claim without independent end-to-end measurement.

## Sources consulted

- https://github.com/google/oboe/blob/main/docs/FullGuide.md (sharing modes, conversion defaults, realtime callbacks)
- https://developer.android.com/ndk/guides/audio/aaudio/aaudio
- https://xiph.org/flac/api/group__flac__stream__decoder.html

Toolchain currently lacks NDK and CMake packages; select and pin compatible stable versions after prototype scope is confirmed. Research of Oboe/libFLAC release pins and native build integration remains outstanding.
