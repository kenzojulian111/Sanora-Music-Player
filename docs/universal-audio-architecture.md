# SONORA universal audio architecture

SONORA treats Android audio as a negotiated capability, not as one fixed 96 kHz path. The decoder keeps the source format in the native engine and the output layer chooses the highest route that the active Android HAL actually advertises.

## Runtime layers

1. `DecoderCore` reads FLAC through libFLAC into signed, left-aligned PCM. It owns file lifetime, decoder lifecycle, the SPSC ring, seek state, and gapless track transitions.
2. `HardwareAudioProfiler` resolves the active output device, its advertised rates and encodings, Android 13+ direct playback profiles, and Android 14+ bit-perfect mixer attributes. Empty rate lists are retained as an explicit HAL-negotiated capability.
3. `StreamNegotiator` tries an exact route only when the route advertises that rate or a matching direct profile. It then tries same-clock-family rate adaptation, followed by the native mixer rate.
4. `NativeFlacPlaybackEngine` owns one native session and serializes open, close, seek, route changes, and backend changes. `DirectPcmAudioOutput` joins its feeder before native buffers are reset.
5. `SignalPathSheet` reports three separate facts: source file format, client stream format, and platform route. A 96 kHz client is never presented as proof that the physical endpoint is 96 kHz.

## Output policy

- `Bit-Perfect Direct HAL` is shown only after Android exposes a matching bit-perfect mixer attribute and the created track is routed to that device.
- `Direct Integer HAL` is used when a direct integer profile accepts the source rate and container.
- `Hi-Res Native Stream` describes an exact-rate client when the platform accepts it but does not prove hardware bypass.
- `64-Bit Resampled Hi-Res` uses the native double-precision sinc path when the route has a lower, compatible rate.
- `Platform Mixer` is the compatibility path at the route's native mixer rate.

The user-facing `Auto` mode follows this policy. Manual backend choices change the backend preference, not the route capability facts. Unsupported rates are skipped instead of being forced into a shared stream that the platform must resample.

## Redmi validation

The connected Redmi Note 13 Pro 5G currently advertises its wired headset route as 48 kHz PCM16. The app therefore uses a 48 kHz client and the in-engine sinc path for a 24-bit/96 kHz source. The observed client and output route both run at 48 kHz, with zero reported XRuns and zero decoder or ring starvation errors during the post-fix playback probe.

This does not override an OEM policy that hides a codec's higher native capability. A device that exposes a 96 kHz direct profile, or an attached USB DAC that does so, will take the exact-rate branch without a device-specific hardcoded model list.

## Public-release boundary

The public app can provide universal capability negotiation, SAF playback, USB route detection, hot-plug recovery, diagnostics, and safe fallbacks without root access. Vendor HAL changes, USB Feature Unit volume control, and DSD/DoP decoding remain separate device- or codec-specific work and must not be represented as available until they are implemented and tested.
