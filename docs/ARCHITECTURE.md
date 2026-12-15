# SONORA playback architecture

This [Phase 0 audit](SONORA-Update-1.2-Engineering-Roadmap.md) describes the source before the 1.2 routing changes. The app owns playback policy. One engine at a time owns decoding and output.

For the current implementation see [Phase 1 routing](AUDIO_ROUTING.md). The sections below describe the original v1.0 behavior. Shared retry now lives in [OutputNegotiation](../core-audio/src/main/java/com/sonora/core/audio/OutputNegotiation.kt). The native rate policy enforces the upper bound at the source rate.

## Service and library boundary

[MainActivity](../app/src/main/java/com/sonora/MainActivity.kt) renders Compose. [PlayerViewModel](../app/src/main/java/com/sonora/player/PlayerViewModel.kt) uses [PlaybackConnection](../app/src/main/java/com/sonora/playback/PlaybackConnection.kt) to connect a MediaController to the [foreground service](../app/src/main/java/com/sonora/playback/PlaybackService.kt). [SonoraSessionPlayer](../app/src/main/java/com/sonora/playback/SonoraSessionPlayer.kt) translates queue, mode, transport and seek commands for the coordinator. The service owns the session, notification, focus and partial wake lock. Transient loss and duck requests pause playback. A runtime receiver handles noisy events under the user's disconnect setting. IO workers build notification artwork and persist play history and individual events. The service tears down the session and releases the coordinator independently of UI visibility.

The [manifest](../app/src/main/AndroidManifest.xml) exports the launcher and the mediaPlayback service. Session admission checks controller trust. The debug build exposes lab controls. The sharing provider is private and grants individual URIs. Declared permissions cover media reads, legacy external reads through API 32, media foreground playback, networking, wake locks and audio settings from the core manifest. Android handles output discovery without a USB Host attachment filter. See [storage](baseline/storage.md) for Room, cache lifetimes, scanning and SAF grants.

## Engine ownership

[EngineCoordinator](../app/src/main/java/com/sonora/playback/EngineCoordinator.kt) in `:app` serializes handoffs on the service main scope. It cancels and joins observers, closes the previous engine under `NonCancellable`, then constructs the next. [EngineRouting](../app/src/main/java/com/sonora/playback/EngineRouting.kt) recognizes FLAC by MIME type, filename or `fLaC` header. The coordinator probes URIs on IO. A failed native open surfaces an error. Media3 runs for other formats or explicit fallback.

Both active engines implement [SonoraPlaybackEngine](../core-audio/src/main/java/com/sonora/core/audio/SonoraPlaybackEngine.kt) in `:core-audio`. The coordinator calls `open`, `seekToMs` and `setNextTrack` for a `Result`, issues play, pause, resume, stop and route refresh commands, and collects state, progress, diagnostics and track transitions.

- [NativeFlacPlaybackEngine](../core-audio/src/main/java/com/sonora/core/audio/NativeFlacPlaybackEngine.kt) guards process ownership and serializes commands and 100 ms polling with an IO coroutine mutex. Open prepares the decoder. First play chooses output. Control exceptions release resources and publish `Error` with detail. The coordinator runs blocking `close` on IO.
- [Media3FallbackEngine](../core-audio/src/main/java/com/sonora/core/audio/Media3FallbackEngine.kt) owns ExoPlayer on the main looper. Open waits up to 15 seconds for readiness. Cancellation stops the player and propagates. Listeners and a 100 ms poll publish errors, transitions and estimated source frames from player time. Close cancels polling, stops and releases ExoPlayer on main.
- The separate [prototype service](../prototype/src/main/java/com/sonora/prototype/NativePlaybackService.kt) exercises the same native engine with forced backend flags. It calls blocking close on main when replacing or destroying the engine.

## Native FLAC path in `:core-audio`

[Gradle](../core-audio/build.gradle.kts) and [CMake](../core-audio/src/main/cpp/CMakeLists.txt) build ARM64 `sonora_native` with vendored libFLAC 1.5.0 and Oboe 1.11.2.

1. [FlacMetadataReader](../core-audio/src/main/java/com/sonora/core/audio/FlacMetadata.kt) reads STREAMINFO, MD5, comments and picture references for indexing, ReplayGain and next-track checks. Callers own the streams. Malformed fields throw. ReplayGain read failures default to unity. The app calls `artwork` directly. The duplicate `FlacArtworkLoader` wrapper has no in-tree caller.
2. [NativeEngine](../core-audio/src/main/java/com/sonora/core/audio/NativeEngine.kt) bridges to one static [C++ Engine](../core-audio/src/main/cpp/engine.cpp). JNI control calls take a mutex. `nativeSnapshot` polls once and constructs [NativeSnapshot](../core-audio/src/main/java/com/sonora/core/audio/NativeSnapshot.kt) from ordered arrays. State ordinals and [JNI names](../core-audio/consumer-rules.pro) must match. Most scalar getters are unused. `readDirectPcm` runs outside the mutex.
3. [DecoderCore](../core-audio/src/main/cpp/decoder_core.h) duplicates each descriptor before Kotlin closes its copy. libFLAC owns the resulting file. Open reads STREAMINFO independently and accepts mono or stereo at 4–32 valid bits. The decoder worker checks frame headers and interleaves planar samples as signed, left-aligned 32-bit integers. Decode errors and known-length truncation set a failure flag for the control poll.
4. During playback the worker alone writes [`PcmRing<1<<18>`](../core-audio/src/main/cpp/core_primitives.h). Its maximum is 262,144 **samples**, with a working limit near half a second. Acquire/release indices publish whole frames to one reader, either Oboe or the AudioTrack feeder. A full ring makes the producer wait. Short reads before EOF count as starvation.

## Route discovery and active outputs

[PlatformRoutes](../core-audio/src/main/java/com/sonora/core/audio/PlatformRoutes.kt) lists available sinks. [HardwareAudioProfiler.inspect](../core-audio/src/main/java/com/sonora/audio/HardwareAudioProfiler.kt) selects a candidate by device type when no routed ID is supplied. It combines device formats, global output hints, API 33+ media direct profiles and API 34+ mixer attributes for the candidate. Probe failures yield empty lists. The coordinator and native engine inspect separately on IO. [DeviceAudioProfileStore](../core-audio/src/main/java/com/sonora/core/audio/DeviceAudioProfileStore.kt) stores backend, gain lock and ReplayGain by class and display name in `audio_devices` preferences. [SignalPathSheet](../app/src/main/java/com/sonora/ui/nowplaying/SignalPathSheet.kt) edits these settings.

[StreamNegotiator.plans](../core-audio/src/main/java/com/sonora/core/audio/StreamNegotiator.kt) orders candidates. Auto tries matching locked mixer modes, then integer AudioTrack and AAudio, then float. Manual selection limits the backend. Source rate depends on profile hints. Lower advertised divisors in the same clock family and a different mixer rate follow.

| Output | Open and observations | Consumption and shutdown |
| --- | --- | --- |
| [Oboe / AAudio](../core-audio/src/main/cpp/engine.cpp) | Requests media/music, plan rate and format, source channels, about 120 ms capacity, no Oboe conversions, normally performance mode None. [Shared retry](../core-audio/src/main/cpp/pcm_policy.h) follows a failed Exclusive open. The engine rejects mismatched PCM and reads actual sharing, performance, device, session, state, XRuns and platform hardware fields. | The callback fills preallocated blocks and pads shortages with silence. The error callback flags disconnect. The control poll handles failure and EOF drain. Close gates reads, stops and closes the stream, then shuts down the decoder. |
| [DirectPcmAudioOutput](../core-audio/src/main/java/com/sonora/core/audio/DirectPcmAudioOutput.kt) | Builds streaming AudioTrack with performance mode None. Checks initialized state, rate, channels and encoding. Reports routed ID, session and underruns. For matching API 34+ modes it requests a preferred mixer attribute, then checks routed ID and preferred behavior. | `SonoraDirectWriter` pulls up to 4,096 frames into a Kotlin-owned direct buffer and performs blocking writes. It drains by playback head, reports errors or EOF through a token-checked callback, and times out drain after five active seconds. Stop pauses and flushes, joins the writer, releases the track, attempts mixer cleanup and unbinds the buffer before native stop. |

Both outputs run [Sinc64](../core-audio/src/main/cpp/resampler_64.h) when rates differ, optionally apply gain and [pack PCM](../core-audio/src/main/cpp/pcm_packer.h) as little-endian I16, packed I24, I32 or float. Unity gain at equal rates skips scaling and filtering. Only the resampled AudioTrack path requests dither for reductions from above 16 bits to I16. `packDop` has test callers only.

## Position, transitions and risks

AAudio frames read or the extended 32-bit AudioTrack playback head map to source frames. `actualPlaybackFrame` includes the seek base and is capped by submitted frames and total length. Submitted frames can still be buffered. Seek gates reads, flushes output, cancels and joins the decoder, resets the ring and filter, seeks libFLAC, increments generation and prefills before playback resumes.

One matching next FLAC can be queued before decoder EOF if ReplayGain is off or locked. The producer switches decoders without resetting the ring. The control path advances the track and generation when the playback head crosses the boundary. Committed next PCM prevents cancellation and in-place seek. The coordinator can reopen the current URI for a manual seek.

- Device priority can differ from the routed output. Empty rates count as unrestricted. The mixer fallback can upsample 44.1 to 48 kHz in SONORA. Requested fields sometimes reuse source or opened values and the engine retains only partial failure history. Mixer preference and client format cannot prove physical DAC behavior.
- A 150 ms debounce coalesces pending route changes. Native reopen uses cached progress and may resume after a failed restore seek. The seek generation resets on open and cannot identify stale route events.
- Nonseekable descriptors use up to 40 polls of 50 ms per read. Seekable provider reads, metadata parsing and worker joins lack a shutdown deadline. A blocked provider can delay handoff despite coroutine cancellation.

## Playback test coverage

- [Core JVM tests](../core-audio/src/test/java/com/sonora/core/audio) cover metadata validation, synthetic snapshots, route classification, gain and candidate order. [Coordinator tests](../app/src/test/java/com/sonora/playback/EngineCoordinatorTest.kt) use fake engines for handoff, cancellation, recovery and route debounce.
- [Native primitive tests](../core-audio/src/main/cpp/native_tests.cpp) cover alignment, packing, one downsampling case, sharing retry, concurrent ring wrap and frame counters. [Decoder tests](../core-audio/src/main/cpp/core_runtime_tests.cpp) use real FLAC fixtures with a simulated output for seek, pause, gapless, corrupt files, pipe stalls and descriptor and thread checks.
- [Instrumentation](../app/src/androidTest/java/com/sonora/PlaybackUiTest.kt) exercises UI interactions. Real JNI, route changes and teardown still need device checks. Previous [Redmi results](qa-and-performance-report.md) and [AAudio measurements](redmi-audio-validation.md) document particular builds and routes. They leave USB mixer negotiation and blocked seekable providers unverified.
