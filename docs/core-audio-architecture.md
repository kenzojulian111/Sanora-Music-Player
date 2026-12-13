# SONORA 1.0 audio architecture

The playback service owns audio focus, the Media3 session, noisy-route handling and device callbacks. SonoraSessionPlayer maps media commands to EngineCoordinator. A mutex serializes changes between the native FLAC engine and the Media3 fallback. See [session integration](app-session-integration.md).

## From the file to the speaker

1. The coordinator checks track metadata, the SAF display name and MIME type, then the FLAC signature when needed. A diagnostic setting can force Media3 playback.
2. [DecoderCore](../core-audio/src/main/cpp/decoder_core.h) uses libFLAC 1.5.0 and a single-producer, single-consumer PCM ring. The decoder thread owns file reads. The audio consumer drains the ring. Submitted frames and the playback head are tracked separately.
3. [HardwareAudioProfiler](../core-audio/src/main/java/com/sonora/audio/HardwareAudioProfiler.kt) resolves the device, supported rates, direct profiles and available Android 14+ bit-perfect mixer attributes. Empty rate lists allow negotiation.
4. [StreamNegotiator](../core-audio/src/main/java/com/sonora/core/audio/StreamNegotiator.kt) builds an ordered list. Auto tries compatible bit-perfect AudioTrack modes with the volume lock, integer PCM on AudioTrack then Oboe, and float candidates. Startup failures move to the next candidate. A manual backend limits the candidate set.
5. An exact rate bypasses the converter. If needed, the player tries a lower integer divisor in the same clock family, then the mixer rate. [Sinc64](../core-audio/src/main/cpp/resampler_64.h) handles rate changes. A 24-bit source can therefore play through a 48 kHz client even when the input rate is 96 kHz.

## Continuity and diagnostics

Native pre-open requires matching sample rate, channel count and bit depth. Changing the gain policy or an incompatible format can require reopening. Route changes preserve the reported playback head across reopen. Audio focus and noisy-route events can pause playback. The Direct PCM feeder parks during seek and joins before the native ring is released.

Signal Path separates source, client and platform details. An advertised direct profile, a requested exclusive stream or a matching sample rate alone cannot establish bit-perfect playback. [Output policy](universal-audio-architecture.md) describes the badges. [Redmi measurements](qa-and-performance-report.md) cover speaker and wired headset playback, native stress tests and a Media3 comparison.
