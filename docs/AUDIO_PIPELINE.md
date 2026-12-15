# Signal Path

Open Signal Path from the player or device capabilities in Settings. Both views consume one diagnostics snapshot. The four stages describe the track, decoder, processing and transport. The compressed file average comes from the library. PCM payload uses valid sample bits per channel and decimal kbit/s. Native positions use source frames. Media3 positions are estimates.

The JNI snapshot includes ring samples, capacity, filter configuration, preamp and dither. See the [PCM contract](PCM_DATA_CONTRACT.md) and [processing order](DSP_AND_EQ.md). Signal Path shows the numbered EQ profile for the resolved route or EQ off. The renderer supplies the active filter count.

Each finding records its status, observation, comparison, source, confidence, time and available generation. A mixer preference can be accepted while readback differs. Matching client and source rates cannot establish digital identity. Hardware conversion remains uncertain when only the two rates are known. No digital output capture is attached.

Export snapshot freezes the visible report before the Android document picker opens. A background worker renders and compresses a 1440 pixel wide PNG with a variable height. The export excludes raw diagnostic strings, provider locations, device names and session identifiers. JVM tests cover changing routes, redaction and unavailable states. Android pixel and storage checks are pending Phase 13.
