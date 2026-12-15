# Phase 2 playback validation

14 December 2026. Windows x64. The [baseline Gradle tasks](../baseline/build.md) build the application, instrumentation APK, prototype and core, run JVM tests and check app lint. The instrumentation APK was compiled only.

All 103 JVM tests passed (75 app and 28 core), with no skips. App lint retained 19 warnings and zero errors. The generated vector suite passed 909 assertions.

The first JVM run exposed a pause at EOF that lost terminal state. Retaining that state lets a subsequent seek reopen the source. The regression assertion remains in EngineCoordinatorTest. Other cases cover interruption of a suspended open, retired renderer updates, rapid seeks, handoff, focus suppression and service replacement. Tests use simulated endpoints.

The portable native suite passed on Windows with Zig C++ 0.13.0. It covers signed extrema, little-endian packing, wraparound near the 32-bit index limit, partial pulls and concurrent producer/consumer ordering. Generated FLAC vectors also passed with the vendored codec and a temporary Windows I/O adapter. See the [PCM contract](../PCM_DATA_CONTRACT.md). This evidence ends at the application boundary.

## Phase 13 device gate

Redmi 2312DRA50G and external endpoints remain UNVERIFIED for this change. Run both Android native suites, then test focus interruptions, route loss, cold restart and background playback. For each route capture requested, opened and reported hardware rates, XRuns, callback count, peak duration, over-budget calls, ring occupancy, starvation and disconnects. Check that decode failure stops playback and natural EOF advances exactly once. No physical output or sustained timing result is inferred from the host.
