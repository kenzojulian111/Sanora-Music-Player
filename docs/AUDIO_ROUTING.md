# Phase 1 audio routing

Native FLAC playback follows the source rate. Android can still convert audio downstream. See the [baseline architecture](ARCHITECTURE.md) for the original playback pipeline.

## Reading the signal path

| Evidence | Source and limits |
| --- | --- |
| File | FLAC STREAMINFO supplies the sample rate, valid bits and channel count. A 24-bit sample in an I32 container still has 24 valid bits. |
| Candidate | [HardwareAudioProfiler](../core-audio/src/main/java/com/sonora/audio/HardwareAudioProfiler.kt) reads connected Android audio sinks. On API 33+ a single media policy device takes priority over the type heuristic. The profile records direction, ID, type, product, capability sources and observation time in milliseconds since boot. |
| Routed device | A matching opened stream device ID changes confidence from `CANDIDATE` to `ROUTED`. Without a reported ID the profile remains a candidate. A stale ID or no available sink yields `UNKNOWN`. Empty rate lists establish no rate ceiling. |
| Client | [ClientStreamInfo](../core-audio/src/main/java/com/sonora/core/audio/SonoraPlaybackEngine.kt) separates requested rate, encoding, channels, sharing and performance from observed values, session, device and stream state. |
| Hardware | Oboe reports hardware fields where available. A difference between client and reported hardware rates indicates downstream conversion. The exact stage and physical DAC clock can remain unknown. The primary output property is only a hint. |

## Choosing and opening a stream

[StreamNegotiator](../core-audio/src/main/java/com/sonora/core/audio/StreamNegotiator.kt) tries each rate with the source mono or stereo layout. On Android 13 and later, Auto with Pure FLAC first tries AudioTrack when the wired media route advertises a direct profile matching the source rate, channel mask and an integer format that preserves precision. Signal Path reports the profile match separately from actual mixer bypass. Other wired and internal attempts prefer Oboe/AAudio. USB, wireless and digital outputs prefer AudioTrack. A manual backend limits attempts to that API.

Pure FLAC in Signal Path uses the saved application volume lock for each device. New profiles default to on. The native FLAC engine uses unity gain and bypasses EQ, ReplayGain and dither in this mode. Android may still convert or mix the client stream.

1. Try the exact source rate even when Android omits it from the advertised list. Pure FLAC accepts integer PCM of at least the source precision, including lossless widening. If all such attempts fail, playback stops. API 26–30 only offer I16 in this mode.
2. With Pure FLAC off, float and reduced precision are allowed. After all source-rate attempts fail, try distinct lower rates in descending order. Device rates and compatible media direct profiles or USB mixer modes supply candidates. Direct profiles require a matching media policy endpoint. A 176.4 kHz source tries 96 before 88.2 kHz if both are advertised.
3. Try a reported lower primary rate last if still untried. Missing properties add no synthetic 48 kHz fallback. If all attempts fail, report failure. [Native output](../core-audio/src/main/cpp/engine.cpp) rejects upsampling, skips Sinc64 at equal rates and bypasses gain scaling at unity.

[NegotiationTrace](../core-audio/src/main/java/com/sonora/core/audio/OutputNegotiation.kt) records each playback generation. Preparation moves from `ROUTE_DETECTED` to `CAPABILITIES_READ`. Play repeats `CONFIG_REQUESTED → STREAM_OPENING` per attempt until `STREAM_VERIFIED → ACTIVE` or `FAILED`. Normal release sets `CLOSED`. Each rejected request retains its reason. A disconnect ends the attempt sequence. AAudio retries Shared after an Exclusive failure and records a downgrade when Android returns Shared directly.

## USB mixer behavior

`USB_DAC` means an Android USB audio sink. Input-only devices and arbitrary USB peripherals do not qualify. Wired jack labels describe the connection. Neither class establishes a physical DAC path. SONORA uses Android audio APIs without USB Host permission.

On API 34+, [AudioTrack output](../core-audio/src/main/java/com/sonora/core/audio/DirectPcmAudioOutput.kt) can request a returned bit-perfect mixer mode for a locked USB route. The rate, integer encoding and channel mask must match. The attempt records Android’s acceptance and preference readback, then checks the routed ID. Empty, unsupported or failed probes leave normal PCM available. A rejected request falls through to the next plan. Teardown attempts to clear any accepted preference.

Mixer confirmation applies only to that stage. It can coexist with app downsampling. Unity gain, Exclusive sharing and AudioTrack performance mode alone cannot establish bit-exact physical output.

## Route changes and shutdown

[PlaybackService](../app/src/main/java/com/sonora/playback/PlaybackService.kt) refreshes the output ID/type map on sink callbacks. [EngineCoordinator](../app/src/main/java/com/sonora/playback/EngineCoordinator.kt) ignores duplicate maps, refreshes on unrelated removals and debounces reopen work for 150 ms. A new route, track, seek or stop invalidates pending work. Media3 handles its own routing.

For native recovery the coordinator pauses, saves the current URI, source rate and playback head, closes the previous engine, then restores the track. Oboe frames read or the extended AudioTrack playback head map to source frames. Queued PCM beyond that head stays outside the checkpoint. Matching source rates allow frame restoration. Other paths use elapsed milliseconds. Only a current generation with playback still requested can resume. The noisy broadcast pauses by default.

The service holds a partial wake lock while playback is requested and playing or draining. Leaving those states or destroying the service releases it. [Provider reads](../core-audio/src/main/java/com/sonora/core/audio/ProviderRead.kt) bound descriptor and metadata waits to five seconds. [Native reads](../core-audio/src/main/cpp/provider_input.h) use a duplicated descriptor, a two-second read deadline and a 100 ms shutdown wait. A blocked reader can outlive cancellation with its own buffer. Generation checks discard stale bytes and `providerTimeouts` records timeouts.
