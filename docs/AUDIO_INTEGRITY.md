# Playback integrity

EngineCoordinator selects native playback for identified FLAC. A manual override or a source that could not be identified as FLAC selects Media3 and records why. A corrupt native stream reports an error. A rejected endpoint can advance through native output candidates. Neither event starts a second renderer.

The service serializes replacement, closes the old renderer before construction and holds process ownership across suspended opens. Stop retires the renderer. Replay opens at zero. A seek after EOF reopens before seeking. Route recovery uses the audible source frame if rates agree and elapsed time if they differ. Failed restoration leaves playback stopped. Transient focus loss suppresses playback while preserving intent. An explicit pause cancels that intent.

See the [PCM contract](PCM_DATA_CONTRACT.md) for decoder ownership. Direct PCM joins its writer before releasing the buffer. A failed candidate invalidates its completion callback. AAudio reports disconnection to the control thread. The callback works in blocks of at most 4096 frames and fills unavailable output with silence. It records invocation count, peak elapsed microseconds and calls longer than the requested audio duration using fixed atomic counters. These counters reset at configuration. They exclude scheduling delay before entry. Android reports xruns separately. Ring occupancy is an instantaneous sample count.

Signal Path separates source metadata, requested and opened client properties, gain, conversion and platform reports. Expand output attempts to inspect the native report. No physical measurement is inferred. A unity setting alone cannot establish application bypass. Reference comparisons cover the tested vectors and formats only.
