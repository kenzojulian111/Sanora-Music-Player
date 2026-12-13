# SONORA core audio architecture

## Ownership

`PlaybackService` owns the Media3 session, audio focus, noisy-route pause policy, and device callbacks. `SonoraSessionPlayer` exposes the session commands and queue. `EngineCoordinator` serializes engine ownership and track/backend handoffs under a mutex. It keeps the native FLAC engine and Media3 fallback mutually exclusive.

`NativeFlacPlaybackEngine` reads FLAC metadata through `libFLAC` and publishes a coherent source, client, and platform diagnostic snapshot. The C++ `DecoderCore` owns the FLAC decoder thread and a lock-free single-producer/single-consumer PCM ring. AAudio/Oboe consumes I32 PCM from that ring. Direct PCM binds the same ring to a managed `AudioTrack` feeder, which is stopped and joined before the native buffer or decoder is released.

## PCM and route reporting

The native endpoint requests the sample rate and channel count read from FLAC STREAMINFO. Oboe is configured with sample-rate conversion disabled, format and channel conversion disabled, and unity PCM gain. `actualPlaybackFrame` is based on the output playback head, while submitted ring frames are reported separately. Duration conversion uses 64-bit frame arithmetic. Native gapless pre-open is accepted only when the next source has matching sample rate and channel count.

The diagnostics keep source precision, client stream configuration, and platform-reported hardware properties separate. A HAL rate hint or reported hardware rate does not prove the physical DAC rate or bit-perfect output. Direct PCM requires Android 12 or later and a supported integer PCM direct format at the exact source rate. No client-side resampler or alternate-rate retry is currently used, so devices that reject that direct format can reject Direct PCM playback.

`Auto` first opens AAudio at the source rate and uses Direct PCM if the AAudio open fails. Direct PCM's `AudioTrack` is created when playback starts, so an error during that later creation is surfaced as a playback error and does not currently trigger a second automatic backend retry.

## Device changes

Audio device add/remove callbacks ask `EngineCoordinator` to reopen an active native stream. It records the current reported playback position, opens against the new route, seeks to that position, and resumes if playback was active. Media3 tracks only refresh their route diagnostics. Route names and hardware rates remain platform reports and can be absent on some devices.

## Prompt 2 verification

On December 13, 2026, the core audio assemble and unit-test tasks completed as part of the full Gradle run. The first APK replacement was rejected by MIUI verification; a normal retry succeeded. The new app launched on Redmi 2312DRA50G without a crash in the captured log window. This run did not repeat native 96 kHz playback or signal-path checks.

## Limits

The engine does not claim acoustic or physical DAC verification. It does not resample to an alternate supported rate. The AAudio to Direct PCM automatic fallback covers AAudio open failures, while failures that happen later during `AudioTrack` startup remain visible playback errors.

On December 13, 2026, Redmi 2312DRA50G opened the 24-bit stereo 96 kHz fixture through native FLAC and entered playback. AAudio opened in Shared mode at 96 kHz I32, and Android reported the phone speaker hardware stream at 48 kHz I24. The opening snapshot reported zero XRuns, starvations and decode errors. USB, DAP and sustained playback are outside this observation.
