# SONORA 1.2 — Engineering Master Roadmap

**Project:** SONORA<br>
**Application ID:** `com.sonora`<br>
**Target device:** Redmi Note 13 Pro 5G (`2312DRA50G`)<br>
**Target OS:** Android 16 / API 36<br>
**Primary modules:** `:core-audio`, `:app`<br>
**Implementation style:** Kotlin, Jetpack Compose, native C++ where justified<br>
**Roadmap status** — Original 1.2 specification. See [phase progress](UPDATE_1.2_ROADMAP.md) and the [1.2.1 source snapshot](README.md) for implementation and test status.

> **Execution rule:** Work phase-by-phase. Do not implement future phases early. Start with Phase 0, then Phase 1 only after Phase 0 has established a usable baseline. If Phase 0 exposes a blocker, stop and report it instead of building on an unreliable foundation.

---

## 0. Product Definition

SONORA 1.2 is a local-first music player designed around correct FLAC decoding, transparent Android audio routing, optional high-quality DSP, a polished listening interface, and safe integrations with external media services.

The product must prioritize:

1. Correct playback and predictable lifecycle behavior.
2. Preservation of decoded source samples when processing is disabled.
3. Honest reporting of what Android exposes and what SONORA can actually verify.
4. A stable library, queue, media session, and background playback lifecycle.
5. Optional DSP and EQ that never silently activate or corrupt the pure-playback path.
6. Responsive portrait and landscape UI that remains smooth on the target phone.
7. Provider-compliant external-service companion features without circumventing DRM, advertising, authentication, or access controls.

### 0.1 Existing baseline to audit

The supplied project description identifies this expected baseline:

- `DecoderCore`
- `PcmRing<1<<18>`
- `libFLAC 1.5.0`
- `Oboe 1.11.2`
- `DirectPcm`
- `EngineCoordinator`
- `NativeFlacPlaybackEngine`
- `Media3FallbackEngine`
- `SonoraSessionPlayer`
- `PlaybackService`
- `FlacLibraryScanner`
- `HardwareAudioProfiler`
- `StreamNegotiator`
- Room-backed library, lyrics, and preferences
- A reported cache of `481` tracks and `189` albums

These are **audit targets, not verified facts** until Phase 0 checks the actual repository, database, build output, and device. Do not recreate, rename, replace, or remove a component just because its name appears in this document.

### 0.2 Non-negotiable engineering principles

- Correctness before feature count.
- Source-rate preference before unnecessary conversion.
- No app-level resampling when the active output can accept the source rate.
- No upsampling in SONORA's own resampler.
- A disabled DSP chain must be bypassed, not merely configured to unity gain while still processing samples.
- Requested output properties and opened-stream properties must be recorded separately.
- Exclusive mode, direct routing, mixer bypass, and bit-exact DAC output are different claims.
- No UI badge may claim a state that the application has not observed or measured.
- No audio callback may perform file I/O, blocking synchronization, unbounded allocation, logging storms, or UI work.
- Exactly one playback engine owns the active output stream at a time.
- Preserve the known-good baseline and user library through every migration.
- Local FLAC playback must remain usable if optional services fail.
- Do not bypass DRM, paid access, ads, authentication, platform policies, or provider restrictions.
- Every phase must produce tests, documentation, a reproducible result, and a reviewable boundary.

---

## 1. Engineering Corrections to the Initial Feature Brief

This section intentionally resolves requirements that could otherwise lead Codex toward unsupported or misleading implementations.

### 1.1 Source-rate-first is a policy, not a hardware guarantee

SONORA must request the native FLAC sample rate whenever the selected output path can accept it. It must then inspect the opened stream and record the actual configuration exposed by the API.

The following are separate facts:

- FLAC source sample rate.
- Decoder output sample rate.
- Rate requested from the audio API.
- Rate reported by the opened audio stream.
- Mixer attributes requested from Android.
- Mixer attributes accepted/preferred by Android.
- Physical DAC clock and analog output behavior, which may not be observable to a normal app.

A stream reporting `192 kHz` is evidence about the stream configuration. It is not, by itself, proof that the physical DAC clock or final analog path is operating at 192 kHz.

### 1.2 Do not assume Android exposes a universal direct-HAL switch

- Oboe/AAudio is the primary low-level application output path where suitable.
- An AAudio `EXCLUSIVE` request may not be granted if the endpoint is already in use, and exclusive streams are more prone to disconnection. Always query the opened stream's sharing mode.
- AAudio `SHARED` mode mixes streams. Do not describe it as exclusive or as proof of bypassing the system mixer.
- `AudioTrack.Builder.setPerformanceMode()` is advisory. `PERFORMANCE_MODE_NONE` does not mean `DIRECT`, and a performance-mode request does not prove a vendor direct path.
- Do not assume an app can set `AUDIO_OUTPUT_FLAG_DIRECT` or force a vendor `direct_pcm` profile through a public API. Treat any internal direct route as a device-specific capability that must be discovered and measured.
- A 3.5 mm jack, internal DAC, USB DAC, Bluetooth route, and a DAP are separate route classes. Do not infer one route's capabilities from another.

### 1.3 Android 14+ USB mixer attributes are conditional

On API 34+, inspect `AudioManager.getSupportedMixerAttributes(device)` for the active device. Android documents that only USB devices are guaranteed to expose configurable mixer attributes; other device types may return an empty list. If a supported `MIXER_BEHAVIOR_BIT_PERFECT` option is present, request it with `setPreferredMixerAttributes()` and record the returned result and read-back state.

The platform's `MIXER_BEHAVIOR_BIT_PERFECT` definition describes no mixing at that mixer stage and forwarding data to the HAL. It does not independently prove bit-exact conversion or physical output at the DAC.

### 1.4 Pure bypass must preserve integer PCM end-to-end inside SONORA

When all processing is disabled and the volume-lock state is unity:

- The decode-to-output data path must skip every DSP stage.
- The app resampler must not run when the output stream accepts the source sample rate.
- The implementation must avoid needless integer-to-float-to-integer conversions.
- The decoder's valid sample bits must remain distinct from the PCM container width.
- A 24-bit source copied into a 32-bit container remains a 24-bit source. Zero padding is not added source precision.
- If output encoding conversion is unavoidable, classify it as a format conversion and prove its sample-value behavior with reference tests.

The bypass test can prove application-level sample identity. It cannot independently prove the Android HAL, USB endpoint, DAC, or analog output path.

### 1.5 Resampler is a conditional down-conversion component

The Kaiser-windowed sinc resampler is not a default quality enhancer and must not run merely because it exists.

- If the endpoint accepts the source rate, bypass the resampler.
- If the output path only supports a lower rate, the app may downsample to a supported rate after negotiating the endpoint.
- Never app-upsample as a fallback.
- If Android or a device path performs conversion outside SONORA, report the observed mismatch and mark the precise conversion stage as unknown unless the platform exposes it.
- Do not infer a physical endpoint ceiling solely from a failed open attempt. Record the requested configuration, error, and the set of advertised/observed capabilities.
- Rate-family preference (44.1 kHz family versus 48 kHz family) is a selection heuristic, not proof of a hardware clock family.

If the source rate cannot be delivered without app-side upsampling, keep playback available through the platform's normal route when possible, but explicitly report that the final conversion behavior is not verified. Do not silently claim pure source-rate output.

### 1.6 “Direct Volume Control” must be defined precisely

SONORA must distinguish:

- App software gain.
- DSP preamp/ReplayGain gain.
- Android stream or device volume.
- Hardware volume exposed by a USB Audio Class control interface, if supported by the route and permission model.

A software unity-gain lock means SONORA does not attenuate the PCM samples in its own pipeline. It does not guarantee that Android volume, a vendor HAL, USB DAC hardware, or the analog stage applies no attenuation.

A Xiaomi/HyperOS diagnostic may detect observable route or stream-configuration changes. It must not claim to identify a hidden vendor DSP or “Sound Guard” action unless a supported signal exposes that behavior.

### 1.7 Audio Pipeline should not invent a sound-quality score

A generic `0–100 Fidelity Score` is subjective unless a validated model and measured inputs exist. For Update 1.2:

- Prefer transparent status labels and confirmed findings.
- Show unknowns as `UNVERIFIED`, not as a penalty or a pass.
- Show transformations with their exact stage and evidence.
- If a score is later retained, name it `Pipeline Transparency Index`, publish its formula, and state clearly that it is not a measure of audible quality or DAC performance.

### 1.8 External MediaSession companion is not stream capture

A user-enabled `NotificationListenerService` can allow SONORA to observe active media sessions through `MediaSessionManager` and inspect the metadata and playback state exposed by the other app's `MediaController`.

This does not grant access to the protected audio stream or its PCM samples. It also does not guarantee that every provider publishes complete metadata, lyrics, artwork, position, or transport controls. Replay analytics must use only the session state and events that are actually available.

---

## 2. Target Architecture and Interface Contracts

Do not impose this architecture by creating duplicate abstractions. First map the existing code in Phase 0, then adapt the current components to these responsibilities with the smallest safe change.

### 2.1 Responsibility boundaries

| Layer | Primary responsibility | Must not own |
|---|---|---|
| `:app` | Compose UI, app navigation, permissions, preferences, Android service lifecycle, notification integration | Native audio callback logic or PCM transformation algorithms |
| `:core-audio` | Playback contracts, decoder/output coordination, DSP state contracts, route negotiation models, diagnostics snapshots | UI rendering, Compose state, screen-specific behavior |
| Native decoder/output code | FLAC decode worker, PCM ring buffer, audio callback, low-level stream lifecycle | Room database, UI, network requests, main-thread work |
| Persistence layer | Room entities/DAOs, migrations, library metadata, lyrics cache, user EQ profiles | Live native stream ownership |
| Provider adapters | Official service SDK/API integration and MediaSession companion | Custom decoding of protected provider streams unless explicitly authorized |

If the current repository uses a different but coherent module split, preserve it and document the actual mapping. Do not add a new module just to match this table.

### 2.2 Core data contracts to establish

The names below are proposed semantic contracts. Reuse existing equivalents where possible.

**`SourceAudioFormat`**

- `codec`
- `sampleRateHz`
- `validBitsPerSample`
- `containerBitsPerSample`
- `channelCount`
- `channelLayout`
- optional `bitrateBps`
- source identity / URI classification

**`EndpointDescriptor`**

- framework device ID and type, when available
- route class (`USB_DAC`, `WIRED_ANALOG`, `WIRELESS`, `BUILT_IN`, `OTHER`)
- friendly name, if exposed
- connection state
- supported formats/rates, only where actually queried
- supported mixer attributes, only on supported API levels
- capability provenance (`FRAMEWORK_REPORTED`, `STREAM_PROBE`, `USER_LABEL`, `UNKNOWN`)

**`RequestedStreamConfig`**

- requested sample rate
- requested sample encoding
- requested channel count/layout
- requested sharing mode
- selected output API
- route/device target, if supported
- reason for the chosen format

**`ActualStreamConfig`**

- actual sample rate from opened stream
- actual sample format from opened stream
- actual channel count
- actual sharing mode
- actual device ID where exposed
- stream state and buffer configuration
- source of each property (`STREAM_QUERY`, `FRAMEWORK_READBACK`, `NOT_EXPOSED`)

**`ProcessingSnapshot`**

- DSP enabled/disabled
- active filter count and profile ID
- ReplayGain enabled/disabled and applied gain
- app resampler enabled/disabled, input rate, output rate
- software gain
- dithering/limiter state
- bypass reason

**`AudioRouteSnapshot`**

- source format
- endpoint descriptor
- requested stream config
- actual stream config
- processing snapshot
- sharing mode
- fallback sequence and reason
- timestamp / playback generation
- evidence labels

**`PlaybackPosition`**

- canonical frame position (`Long`)
- sample rate associated with the frame count
- track ID and playback generation

Do not pass a bare `Long` frame position between tracks without also binding it to the track and sample-rate context. A frame count is meaningful only relative to a specific stream timeline.

### 2.3 Single-owner playback state machine

Define and test a single playback owner with explicit states, such as:

`IDLE -> PREPARING -> READY -> PLAYING -> PAUSED -> STOPPING -> IDLE`

Error and route-recovery transitions must be explicit. The state machine must prevent:

- Both native and Media3 engines writing to output simultaneously.
- A stale worker writing PCM after a seek or track change.
- Old route callbacks reopening an output for a newer playback generation.
- UI controls reporting `PLAYING` while the output stream is stopped or disconnected.

Use a generation/token mechanism for seek, stop, source replacement, and route changes where appropriate. The audio callback must read a stable, lock-free or bounded state snapshot.

### 2.4 Audio callback contract

The callback path must:

- Consume already-decoded PCM from a bounded buffer.
- Avoid disk/network/SAF I/O.
- Avoid mutex waits and blocking condition variables.
- Avoid memory allocation and object construction per callback.
- Avoid Kotlin/JNI crossings per sample or small block unless benchmarked and proven safe.
- Avoid logging except for bounded counters/events exported outside the callback.
- Handle underrun deterministically, with counters and a defined silence/recovery policy.
- Be safe during stream teardown and route disconnection.

All callback timing, underrun, xrun, and starvation metrics must use a consistent definition and unit.

---

# 3. Phased Implementation Roadmap

## Phase 0 — Repository Audit, Architecture Discovery & Baseline Freeze

**Priority:** Critical<br>
**Goal:** Establish what exists, what builds, what is tested, what is merely assumed, and what can safely be changed.

### 0.1 Repository inventory

Inspect, using targeted searches and bounded file reads:

- Git branch, current commit, working tree changes, tags, and ignored/generated files.
- Root Gradle files, module Gradle files, version catalog, wrapper, AGP, Kotlin, Compose compiler/plugin, NDK, CMake, SDK levels, and Java toolchain.
- Actual module list and task names. Do not assume `:core-audio` exists until Gradle confirms it.
- Android manifests, permissions, services, receivers, foreground-service declarations, and USB filters.
- CMake files, JNI registration, native source files, third-party libraries, licenses, and ABI filters.
- Room entities, DAOs, migrations, database version, database creation path, and backups.
- Playback classes and call graphs.
- Tests, fixtures, sample FLAC files, test utilities, and test reports.
- Existing docs and changelog.

Suggested commands, adapted to the actual checkout:

```bash
git status --short
git branch --show-current
git log -1 --oneline
find . -maxdepth 3 -type f | sort
./gradlew projects
./gradlew tasks --all
rg -n "class (DecoderCore|EngineCoordinator|NativeFlacPlaybackEngine|Media3FallbackEngine|SonoraSessionPlayer|PlaybackService|FlacLibraryScanner|HardwareAudioProfiler|StreamNegotiator)" .
rg -n "PcmRing|Oboe|libFLAC|DirectPcm|AudioTrack|AAudio|AudioMixerAttributes|MediaSession" .
```

Do not dump entire generated, vendor, or native dependency trees into context. Use `rg`, bounded `sed`/`head`/`tail`, and targeted file inspection.

### 0.2 Establish the true build baseline

- Run the current wrapper, not a globally installed Gradle binary.
- Record the JDK and Android SDK actually used.
- Run the existing build before editing.
- Enumerate actual test tasks and run relevant unit tests.
- Run lint if the module and task support it.
- Run native tests or CMake/CTest tasks if present.
- Preserve the full build/test logs or their paths in `docs/baseline/`.
- Record existing warnings separately from warnings introduced by the change.
- Do not upgrade AGP, Kotlin, NDK, Gradle, or dependencies as part of a cleanup unless a concrete blocker requires it.

Suggested command, only after verifying those tasks exist:

```bash
./gradlew :core-audio:assembleDebug \
  :core-audio:testDebugUnitTest \
  :app:assembleDebug \
  :app:testDebugUnitTest \
  :app:lintDebug
```

If a task or module does not exist, discover the corresponding actual task. Do not invent successful task results or hide a skipped task.

### 0.3 Verify the user-data baseline

- Confirm whether the Room cache currently contains approximately `481` tracks and `189` albums.
- Record database file location, database version, migration chain, and backup/restore procedure.
- Confirm SAF persisted URI permissions and scanner behavior.
- Confirm artwork and lyrics cache sizes and ownership.
- Do not clear app data or recreate the database during baseline verification.
- Capture a safe database backup before any schema work.

### 0.4 Audit existing playback architecture

For each existing component, document:

- File path and module.
- Public API and callers.
- Thread/dispatcher ownership.
- Resource ownership and close semantics.
- Error reporting behavior.
- Unit/instrumentation/device-test coverage.
- Whether it is active, legacy, duplicate, prototype, or dead code.

Specifically map:

- FLAC metadata extraction and decoder output type.
- `PcmRing<1<<18>` producer/consumer semantics.
- JNI boundary and native object lifecycle.
- Oboe stream builder configuration and actual opened-stream queries.
- `DirectPcm` implementation and whether it wraps AudioTrack or another path.
- Engine selection and native/Media3 fallback ownership.
- Audio focus, noisy route handling, foreground service, wake lock, and media session.
- Route detection and supported-format discovery.

### 0.5 Baseline device verification

On the Redmi `2312DRA50G`, capture only what is available and safe to inspect:

- Device/build fingerprint and Android API level.
- Install and launch current baseline APK.
- Play at least one ordinary FLAC file.
- Record startup, play/pause, seek, track transition, screen-off behavior, and route used.
- Capture logcat for baseline playback.
- Capture `dumpsys media.audio_flinger` and `dumpsys media.audio_policy` when supported by the OS/build.
- Record limitations if HyperOS restricts or changes diagnostic visibility.

`dumpsys` output is diagnostic evidence, not proof of DAC bit-perfect behavior.

### Expected deliverables

- `docs/UPDATE_1.2_ROADMAP.md`
- `docs/ARCHITECTURE.md`
- `docs/BASELINE_AUDIT.md`
- `docs/KNOWN_LIMITATIONS.md`
- `docs/baseline/` with build/test/device notes and log references
- Known-good APK artifact and source commit identifier, stored outside the source tree or in the project's agreed artifact location

### Acceptance criteria / exit gate

- Repository and actual module structure are documented.
- Baseline build status is known.
- Existing failures are listed with evidence; they are not silently “fixed” as unrelated scope.
- Database/cache baseline and backup are confirmed.
- Existing playback engine ownership is understood.
- No production code has been changed merely to make the audit look clean.
- A baseline Git commit or immutable reference has been created after user changes are reconciled.

**Stop condition:** If baseline does not build, database integrity is uncertain, or playback ownership cannot be established, stop after Phase 0 and report the blocker. Do not start Phase 1 on top of an unknown baseline.

---

## Phase 1 — Route-Aware Output Negotiation & Pure-Bypass Foundation

**Priority:** Critical<br>
**Goal:** Make SONORA understand the current output route, negotiate a defensible stream configuration, preserve source-rate playback when available, and report every fallback accurately.

### 1.1 Route classification model

Extend the existing `HardwareAudioProfiler` and `StreamNegotiator` only after their current responsibilities are understood.

Minimum route categories:

- `USB_DAC`
- `WIRED_ANALOG` / `HI_RES_WIRED_OR_DAP`
- `WIRELESS_OR_DIGITAL`
- `BUILT_IN` / `STANDARD_INTERNAL`
- `UNKNOWN`

Do not conflate `USB device`, `USB DAC`, and `USB Audio Class endpoint`. A USB peripheral can expose multiple interfaces or may not be a supported audio output.

Capture where available:

- `AudioDeviceInfo.id`, type, product name, sink/source direction.
- Connection state and route-change timestamp.
- USB vendor/product identifiers only when legitimately exposed through the relevant API and permission model.
- Audio API used by the active engine.
- Supported mixer attributes from Android where available.
- Capabilities reported by the stream after opening.
- Capability provenance and confidence.

### 1.2 Internal / wired route strategy

- Prefer the existing Oboe/AAudio engine if its lifecycle and callback implementation are stable.
- Request the FLAC source sample rate and channel count.
- Request a compatible integer PCM representation when supported by the selected API and output.
- Request `EXCLUSIVE` as an optimization/route preference only where appropriate; query the actual sharing mode after opening.
- Fall back to `SHARED` when exclusive open fails or the platform changes the mode.
- Treat a `WIRED_HEADSET` or analog route as a route identity, not proof of a direct vendor DAC path.
- Do not use `AudioTrack.PERFORMANCE_MODE_NONE` as a synonym for direct output.
- Do not assume `AUDIO_OUTPUT_FLAG_DIRECT` is publicly controllable from the app.
- Use `AudioTrack` only if the current architecture needs it and the actual route/format behavior has been verified.

### 1.3 USB DAC path

- Detect audio route changes through Android audio-device callbacks.
- Use `UsbManager` only for USB-specific inspection or user-authorized operations that the Android audio framework does not already provide.
- Request USB permission only when a real USB Host operation requires it; do not ask for unnecessary device permission just to render the UI.
- On API 34+, query `getSupportedMixerAttributes(activeDevice)`.
- Select only an attribute object actually returned for that device and compatible with the intended media `AudioAttributes`.
- If a bit-perfect mixer behavior is available, request it via `setPreferredMixerAttributes()` and record the boolean result.
- Read back preferred mixer attributes where supported and record the actual opened stream configuration.
- If the list is empty, the behavior is unsupported, or the API call fails, continue through the normal Android path and report the fallback.
- Clear a preferred mixer request when the route changes or the request is no longer applicable.

**Do not implement a custom raw UAC driver in Phase 1.** A custom isochronous USB stack is a separate feasibility project requiring a concrete hardware matrix, protocol implementation, permission analysis, and proof that it can coexist with Android audio routing. `UsbDeviceConnection.claimInterface()` alone is not proof that SONORA owns the system audio endpoint.

### 1.4 Stream negotiation algorithm

Implement a deterministic negotiation sequence with explicit attempt logs.

1. Derive source rate, valid bits, container bits, and channel layout from the decoded source metadata.
2. Enumerate only capabilities that the active API actually exposes.
3. Request the exact source sample rate first.
4. Choose an integer representation that preserves source values when possible, for example packed 24-bit or a 32-bit container for a 24-bit source, subject to API support.
5. Open the stream and query its actual rate, format, channel count, sharing mode, device ID, and state.
6. If the requested format fails, try the next compatible supported format without changing sample rate unnecessarily.
7. If exact source rate cannot be opened, choose a lower supported rate only when the app's downsampler is explicitly needed and the route can be described accurately.
8. If no app-side down-conversion path is appropriate, use the platform's normal fallback if available and mark the downstream conversion stage as unknown unless exposed.
9. Never silently upsample in SONORA.
10. Publish the final decision, failed attempts, and fallback reason to the diagnostics model.

Do not hard-code a simplistic `384 -> 192 -> 96 -> 48` sequence. Select from actual supported candidates, preserve the source rate when possible, and treat clock-family preference only as a tie-breaker when evidence supports it.

### 1.5 Output-rate policy

- Default behavior is `Follow Source`.
- Do not expose forced 48/96/192/384 kHz modes as the default path. If a diagnostic or advanced override is later added, it must be explicit, route-aware, and clearly state that forcing a rate may introduce conversion.
- The normal policy is to request the source rate and accept a lower-rate app resampling fallback only when the selected endpoint requires it and the conversion is supported.
- Never infer support for 192/384 kHz from marketing labels or a different endpoint.

### 1.6 Stream and route state machine

Represent route negotiation as a cancellable operation tied to a playback generation:

`ROUTE_DETECTED -> CAPABILITIES_READ -> CONFIG_REQUESTED -> STREAM_OPENING -> STREAM_VERIFIED -> ACTIVE`

Failure transitions must include:

- `FORMAT_UNSUPPORTED`
- `RATE_UNSUPPORTED`
- `EXCLUSIVE_UNAVAILABLE`
- `DEVICE_DISCONNECTED`
- `PERMISSION_DENIED`
- `PLATFORM_REJECTED_REQUEST`
- `UNKNOWN_OPEN_FAILURE`

On route changes:

- Debounce duplicate events (150 ms may be used as an initial default, not a guaranteed hardware timing constant).
- Invalidate the old route negotiation generation.
- Stop/release the old stream in a safe order.
- Reopen against the new endpoint.
- Restore the current track and canonical playback frame without replaying stale PCM.
- Avoid a race where a delayed detach event closes a newly opened endpoint.

Handle `ACTION_AUDIO_BECOMING_NOISY` by pausing or following the existing explicit product policy. Never assume that plugging a device always means playback should resume automatically.

### 1.7 Frame-position continuity

- Keep `actualPlaybackFrame` associated with the active track, source sample rate, and playback generation.
- Convert between time and frame positions only with the matching sample-rate context.
- On output-route changes, preserve source timeline position, not the output buffer's transient frame counter.
- Define how queued-but-not-yet-heard samples are accounted for.
- Test seek and route changes while decode and output workers are active.

### 1.8 Power and lifecycle

- Acquire a partial wake lock only while active playback requires CPU execution and the foreground playback service is responsible for it.
- Release it on pause, stop, end-of-track, loss of playback ownership, service teardown, and unrecoverable error.
- Prevent duplicate acquisition and leaked reference counts.
- Do not hold a wake lock merely because the Now Playing screen is visible.
- Confirm foreground-service type and notification behavior against the project's target SDK.

### 1.9 SAF / decoder cancellation safety

- Audit the behavior of a decoder worker reading from SAF-backed descriptors.
- Do not perform blocking seek/close operations on the UI thread or audio callback.
- Use worker cancellation, generation tokens, a bounded shutdown protocol, and clear ownership of descriptor lifetime.
- If an underlying provider blocks in a read, do not promise that thread interruption alone will unblock it.
- Record a timeout or abandoned-worker condition and ensure the old worker cannot publish PCM after a new generation starts.

### Expected deliverables

- Route/capability model integrated with existing profiler/negotiator.
- Explicit requested-versus-actual stream snapshots.
- Deterministic fallback and route transition implementation.
- USB mixer-attributes probe on API 34+ with unsupported-device handling.
- Route and negotiation unit tests.
- `docs/AUDIO_ROUTING.md`
- `docs/audio-validation/PHASE_1_ROUTE_MATRIX.md`

### Test strategy

**Unit tests**

- Route type classification.
- Capability source/provenance handling.
- Negotiation ordering and fallback reason.
- Missing/empty mixer attributes.
- Unsupported requested format/rate.
- `EXCLUSIVE` failure -> `SHARED` fallback.
- Duplicate attach/detach events and stale callback generation.
- Playback-frame continuity across route changes.
- Wake-lock state transitions.

**Device tests**

- Built-in speaker.
- Wired analog headset if available on the device.
- USB DAC, only if the user has compatible hardware.
- Bluetooth output.
- USB detach while playing.
- Route switch with screen on and screen off.
- Verify the app reports exactly the properties exposed by Android and the opened stream.

### Acceptance criteria / exit gate

- Route changes do not crash the app or create duplicate engines.
- Exactly one output stream owns active playback.
- Requested and actual configuration are distinct in code and diagnostics.
- Exact source-rate open is attempted before conversion.
- No app-side upsampling occurs.
- DSP/resampler are bypassed in the pure path when no conversion is required.
- Unsupported USB mixer behavior falls back cleanly.
- Position remains correct after route recovery.
- No wake lock leak is found in repeated play/pause/stop cycles.
- Route negotiation tests pass.
- Physical-device evidence is labelled `DEVICE-VERIFIED`; any untested route remains `UNVERIFIED`.

**Stop condition:** Do not start Phase 2 until Phase 1's route ownership and stream-state model are stable enough for the decoder and output integrity tests to rely on it.

---

## Phase 2 — Native Playback Reliability & Source-to-Output Integrity

**Priority:** Critical<br>
**Goal:** Make decode, PCM buffering, stream callbacks, track changes, seek, and background playback deterministic before adding more processing.

### 2.1 FLAC decoder audit

- Verify FLAC `STREAMINFO` parsing for sample rate, channels, bits per sample, total samples, and block sizing.
- Verify metadata and audio-frame parsing are separated safely.
- Verify signed integer sample conversion, sign extension, endianness, and channel ordering.
- Verify mono/stereo behavior and reject unsupported channel layouts explicitly.
- Verify decoder errors separately from normal EOF.
- Verify corrupt/truncated input behavior without out-of-bounds reads.
- Verify seek tables and fallback seek behavior.
- Ensure the decoded valid-bit precision is retained through the PCM queue.

### 2.2 PCM ring buffer

Audit `PcmRing<1<<18>` or its actual equivalent:

- Producer/consumer ownership.
- Capacity and units (frames, samples, or bytes).
- Read/write index atomicity and memory ordering.
- Wrap-around behavior.
- Full/empty distinction.
- Channel interleaving contract.
- Underflow and overflow handling.
- Teardown while producer or consumer is active.
- Counter definitions for xrun, underrun, starvation, and decoder stall.

Do not change the ring size simply because the constant looks unusual. Measure buffer occupancy, callback deadlines, and target-device behavior before tuning it.

### 2.3 Callback and worker reliability

- Keep decode/file I/O on a worker, not the output callback.
- Ensure the callback reads only ready PCM.
- Use fixed or bounded scratch buffers allocated before playback.
- Keep JNI interactions out of the per-frame path where possible.
- Define callback behavior when PCM is unavailable.
- Ensure stream disconnect/error callbacks do not destroy objects still in use by the audio callback.
- Record callback duration and xruns in a bounded telemetry channel.

### 2.4 Track lifecycle and concurrency

Test and fix:

- Play from stopped.
- Pause/resume.
- Seek forward/backward.
- Rapid repeated seeks.
- Stop during decode.
- Replace current track while old decode worker is active.
- Queue advance at EOF.
- Decoder error mid-track.
- Route disconnect and reconnect.
- Audio focus loss and regain.
- Process recreation and foreground-service restart where applicable.

Use generation identifiers to prevent stale workers from publishing PCM after a seek, stop, or track replacement.

### 2.5 Native engine and Media3 fallback ownership

- Define the single point that selects the engine.
- Define exactly when native playback fails over to Media3.
- Ensure the old engine is stopped and released before the new engine begins.
- Ensure a transient route error does not automatically create dual playback.
- Record the fallback reason in diagnostics.
- Preserve position where it can be derived correctly; otherwise document the restart policy.

### 2.6 Bit-transparency verification at application boundary

Create deterministic test fixtures with known decoded PCM vectors.

- Decode with SONORA's native decoder.
- Decode the same files with an independent trusted FLAC implementation or precomputed reference output.
- Compare valid sample values frame-by-frame.
- Test signed extrema, zero, alternating samples, non-full-scale values, channel separation, and frame boundaries.
- Verify no sample conversion occurs while pure bypass is active.
- Verify the diagnostic model says `Application Bypass Verified` only when the app pipeline tests and runtime state support that claim.

Do not label this as `Bit-exact to DAC`. It proves only the application boundary.

### 2.7 Source and stream evidence

Collect, separately:

- Source FLAC metadata.
- Decoder output representation.
- Ring-buffer PCM representation.
- App DSP state.
- App resampler state.
- Requested stream properties.
- Actual stream properties.
- Android mixer information, where exposed.
- Physical endpoint measurements, only when actually available.

### Expected deliverables

- Decoder and ring-buffer test suite.
- Playback lifecycle/concurrency fixes.
- Native/Media3 engine ownership contract.
- `docs/PCM_DATA_CONTRACT.md`
- `docs/AUDIO_INTEGRITY.md`
- Device reports under `docs/audio-validation/`

### Acceptance criteria / exit gate

- No false decoder error at normal EOF.
- No stale PCM after seek or track replacement.
- No simultaneous active output engines.
- Callback does not block on disk, network, UI, or unbounded synchronization.
- PCM output matches reference data at the tested application boundary.
- Background playback and audio focus behavior are repeatable.
- All untested physical output claims remain explicitly `UNVERIFIED`.

---

## Phase 3 — 64-Bit DSP Core, Gain Staging & Conditional Resampler

**Priority:** High<br>
**Goal:** Add optional high-precision processing without weakening the pure integer-PCM bypass path.

### 3.1 DSP processing graph

Implement `dsp_engine_64.h` or an equivalent isolated native component only if native placement is justified by the current architecture.

Proposed processing order:

1. Source PCM normalization into the DSP working representation.
2. ReplayGain, if enabled.
3. Parametric EQ filters.
4. Optional crossfeed/balance if approved for Update 1.2 scope.
5. Headroom management / optional limiter.
6. Optional bit-depth reduction and dithering at final quantization.
7. Output format conversion.

The exact order must be documented and tested. Do not silently reorder stages when adding features.

### 3.2 Precision model

- Use IEEE 754 `double` for filter coefficient generation and DSP state where precision analysis justifies it.
- Use a documented floating-point working range and normalization convention.
- Measure whether `double` in the per-sample processing path is viable on the target CPU.
- Consider `float` for runtime processing if benchmark and accuracy tests show it is sufficient; do not use `double` as a marketing label.
- Keep a direct integer path for the pure bypass state.
- Avoid repeated format conversion between stages.

### 3.3 Hard bypass condition

The complete DSP graph must be skipped when all are true:

- EQ disabled.
- ReplayGain disabled.
- Crossfeed/balance disabled or neutral.
- Limiter disabled.
- App software gain exactly unity.
- Dither disabled.
- No app-side sample-rate conversion required.

Do not run biquads with identity coefficients in the pure bypass mode. The code path must avoid DSP processing entirely.

### 3.4 Direct volume / unity lock

Expose clearly named settings:

- `Bit-Perfect Application Volume Lock` or equivalent: locks SONORA software gain to unity and prevents app-side digital attenuation.
- `Use Device Volume`: allows platform/device volume behavior where applicable.
- Optional hardware-volume controls only for a supported endpoint exposing a documented control mechanism.

Do not claim the setting disables all Android or hardware volume behavior.

### 3.5 Headroom and clipping protection

- Compute cumulative filter response and predicted maximum boost.
- Derive preamp headroom from the maximum combined boost, not merely the largest individual filter gain.
- Keep limiter optional and clearly label it as active DSP.
- Do not run a limiter in pure bypass.
- Add test vectors for clipping, overs, and near-full-scale material.

### 3.6 TPDF dithering

- Dither only when the output stage reduces effective bit depth and quantization behavior warrants it.
- Do not dither in pure bypass.
- Use deterministic seed control for tests and appropriate production randomness.
- Validate noise distribution and ensure dither is not added repeatedly across pipeline stages.

### 3.7 Conditional Kaiser-windowed sinc resampler

- Implement only for required down-conversion to a supported lower stream rate.
- Bypass when input and negotiated output rates are equal.
- Do not upsample.
- Make cutoff, filter length, Kaiser beta, phase count, and quality/CPU profile explicit.
- Handle filter history and seek/track boundaries correctly.
- Measure passband ripple, stopband attenuation, alias rejection, group delay, latency, CPU cost, and memory use.
- Report input rate, output rate, filter configuration, and the reason conversion was required.
- Benchmark against a named reference implementation and documented configuration before making comparative quality claims.

### 3.8 Xiaomi / HyperOS observation layer

- Observe requested/actual stream rate, format, route, and mixer status exposed through Android.
- On a change from a high-rate stream to a 48 kHz stream, show the observed change and its source.
- Do not infer the exact hidden Xiaomi processing stage or label it “Sound Guard” unless verified.
- Keep device-specific heuristics isolated and versioned.

### Acceptance criteria / exit gate

- Pure bypass is proven sample-identical at the app boundary.
- Every active DSP stage has reference-vector tests.
- Gain staging prevents unintended clipping in tested cases.
- Dither is applied only under the documented bit-depth-reduction condition.
- Resampler frequency response and alias rejection are measured.
- Resampler is bypassed for equal rates and never app-upsamples.
- CPU, memory, thermal, and battery costs are measured on the Redmi.
- DSP remains off by default unless the user enables it.

---

## Phase 4 — Squiglink-Style Parametric EQ & AutoEQ Studio

**Priority:** High<br>
**Goal:** Provide a measurement-aware EQ workflow with predictable filter math, safe imports, and reproducible AutoEQ results.

### 4.1 Frequency-response data model

Support:

- Measurement frequency.
- Left/right channel SPL or relative response values.
- Measurement source, rig/coupler, microphone, and notes when available.
- Target curve and target provenance.
- Calibration/normalization metadata.
- File schema/version and original imported file reference.

Do not silently assume all files share the same SPL reference, target normalization, or frequency units.

### 4.2 Import and normalization

- Support `.txt` and `.csv` only for recognized schemas.
- Detect delimiter, decimal conventions, column names, frequency units, and channel fields.
- Validate monotonic frequency ordering, duplicate points, NaN/Inf, and impossible ranges.
- Normalize or interpolate onto a 512-point logarithmic 20 Hz–20 kHz grid for graph/solver calculations.
- Preserve the original measurements; never overwrite imported source data with normalized values.
- Do not extrapolate beyond the measurement range as if it were measured truth. Mark interpolated and missing regions.
- Report parse errors with row and field details.

### 4.3 Graph renderer (`SquigEqualizerSheet.kt`)

- Draw in Compose Canvas using cached geometry (`drawWithCache` or an equivalent approach).
- X-axis: logarithmic, 20 Hz–20 kHz.
- Y-axis: relative dB range with a sensible default such as -15 to +15 dB.
- Display left/right measurement curves separately when supplied.
- Display selected target curve as a distinct overlay.
- Display predicted post-EQ response separately from measured response.
- Mark missing/interpolated data ranges.
- Keep graph math off the audio callback and avoid recomputing all curve data on every frame.
- Provide accessible labels and a readable non-graph summary.

### 4.4 Three-tab workflow

Implement the requested workflow as three distinct tabs: `Brands`, `Models`, and `Equalizer`.

- `Brands`: searchable manufacturer/brand index, with source and license metadata for bundled measurements.
- `Models`: headphones/IEM models filtered by brand, with measurement availability, channel coverage, and measurement source.
- `Equalizer`: selected measurement/target graph, filter editor, preamp/headroom controls, AutoEQ review, and import/export actions.
- A custom imported measurement must be reachable from the same workflow without pretending it belongs to a built-in brand/model record.
- Preserve the selected model/profile when the user moves between tabs.

### 4.5 Targets and licensing

Potential target curves include:

- Harman IE 2019v2.
- IEF Neutral.
- Diffuse Field.
- New Meta / JM-1.

Each built-in target must have a documented source, version, license/usage review, attribution, and file checksum. Do not bundle a curve merely because it is publicly downloadable.

### 4.6 Parametric EQ editor

Support up to 15 filters initially:

- Peaking.
- Low Shelf.
- High Shelf.
- Frequency: 20–20,000 Hz.
- Gain: -15.0 to +15.0 dB.
- Q: 0.10 to 16.00.
- Per-filter enable/disable.
- Per-device profile selection.
- Preamp/headroom setting.

Validate frequency relative to Nyquist at the active sample rate. A filter's UI frequency may be stored in the profile, but an invalid or above-Nyquist filter must be safely disabled or adapted with an explicit explanation.

### 4.7 AutoEQ solver

- Start with a deterministic offline solver, not a live optimizer inside Compose recomposition.
- Limit generated filters to 10 in the initial implementation.
- Use documented target/measurement normalization before solving.
- Bound Q, gain, filter count, and frequency range.
- Use a conservative high-frequency boost guard; `+2.5 dB` above 10 kHz may be the initial default, but it must be configurable and documented as a safety heuristic, not a universal acoustic law.
- Compute preamp headroom from the combined predicted response plus a configurable margin.
- Present proposed filters for review before applying.
- Show solver input, target, constraints, and resulting predicted curve.
- Make identical inputs and solver versions produce deterministic outputs.
- Explain that predicted response does not guarantee perceived preference or an acoustically correct result on a different fit/seal/ear.

A true-peak limiter may be offered as an optional protection stage, but it must be counted as active DSP and must never be presented as part of pure bypass.

### 4.8 Import/export

- Support only documented Equalizer APO syntax that the parser can fully understand.
- Unknown directives must be preserved or explicitly rejected; never silently discard them.
- Round-trip tests must compare filter semantics, not only text formatting.
- Export the active profile and include metadata where the format permits.

### 4.9 Per-device profiles

- Profile categories: wired, USB DAC, Bluetooth, built-in, and custom device identity.
- Apply a profile only after the route has been resolved.
- Define fallback profile behavior when a device disappears.
- Do not switch a user's profile solely on an unreliable friendly-name match.
- Store profile changes transactionally and expose current profile identity in diagnostics.

### 4.10 A/B comparison

- Implement hold-to-bypass comparison using the same track position and stable filter state.
- Loudness matching must use a documented method, such as measured windowed RMS or a controlled gain estimate.
- Do not imply perfect perceptual matching.
- Avoid audible clicks when toggling.
- Ensure A/B state changes never interrupt decoder or route state.

### Acceptance criteria / exit gate

- Biquad coefficients pass reference tests.
- Imported measurement data validates and reports malformed rows.
- Graph response matches the calculated filter response within a defined tolerance.
- AutoEQ is deterministic for identical versioned inputs.
- Headroom calculations are tested with overlapping filters.
- EQ profiles persist and remain route-specific.
- A/B toggling does not corrupt playback or introduce uncontrolled level jumps.
- EQ is disabled by default.

---

## Phase 5 — ReChord-Style Audio Pipeline Diagnostics

**Priority:** High<br>
**Goal:** Replace the basic signal-path view with a live, evidence-based explanation of the path from the source file to the output API.

### 5.1 Status vocabulary

Use explicit statuses such as:

- `APPLICATION_BYPASS_VERIFIED`
- `SOURCE_RATE_STREAM_OPENED`
- `EXCLUSIVE_STREAM_OPENED`
- `SHARED_STREAM_OPENED`
- `BIT_PERFECT_MIXER_REQUEST_ACCEPTED`
- `BIT_PERFECT_TO_DAC_MEASURED`
- `PROCESSING_ACTIVE`
- `PLATFORM_CONVERSION_SUSPECTED`
- `UNVERIFIED_OUTPUT`

Use human-readable labels in UI, but preserve machine-readable status identifiers internally.

Do not use one broad `Bit-perfect` badge for multiple distinct stages.

### 5.2 Timeline sections

**TRACK INFO**

- Source type: local storage, SAF, provider session, etc.
- Codec/container.
- Valid bits per sample.
- Container bits per sample.
- Sample rate.
- Bitrate, if known.
- Channels/layout.
- PCM payload data rate: `sampleRateHz * validBitsPerSample * channelCount / 1000` kbit/s, with the convention labelled. If the product wants container transport rate instead, display that as a separate value.

**DECODER**

- Decoder and version.
- Decoder output format.
- Valid bits versus container width.
- Frame count/position.
- Ring-buffer occupancy.
- Underrun/xrun/starvation counters, with definitions.

**DSP / RESAMPLER**

- `BYPASSED` or active stage list.
- EQ profile and active filter count.
- ReplayGain and gain value.
- Preamp, software gain, limiter, dither state.
- Resampler input/output rates and configuration.
- Reason for any conversion.

**OUTPUT / TRANSPORT**

- Output API: Oboe/AAudio, AudioTrack, Media3, Bluetooth, or other exposed path.
- Active framework endpoint/device ID.
- Requested sample rate/encoding/channel count.
- Actual stream sample rate/encoding/channel count.
- Sharing mode.
- Mixer attribute request and read-back state, when available.
- Physical endpoint information only if exposed.
- Bit-exact status and the exact reason for `NO` or `UNVERIFIED`.

### 5.3 Findings and evidence model

Each finding must contain:

- Finding ID.
- Severity/informational level.
- Observed value.
- Expected or comparison value.
- Evidence source.
- Verification level.
- Timestamp/playback generation.
- Suggested user action, if any.

Examples:

- `App EQ active`: confirmed by DSP state.
- `App resampler active`: confirmed by resampler runtime state.
- `Requested 96 kHz, opened stream reports 48 kHz`: confirmed stream mismatch.
- `Android mixer conversion`: only confirmed if platform diagnostics explicitly expose it; otherwise show `downstream conversion unknown`.
- `Bluetooth route`: confirmed endpoint classification; do not invent codec details if not exposed.
- `DAC bit-exact`: `UNVERIFIED` unless an independent digital measurement proves it.

### 5.4 Numeric score policy

Do not implement a generic audio-fidelity score as a measurement of sound quality. The initial release should show statuses and evidence without arbitrary deductions.

If product review later requires a 0–100 value, it must be named `Pipeline Transparency Index`, use a documented deterministic formula based only on observed app/platform states, and explicitly disclaim that it does not measure audible quality or physical DAC fidelity.

### 5.5 PNG snapshot

- Export a self-contained PNG with current source, decoder, DSP, and output facts.
- Include timestamp and app version.
- Include an `UNVERIFIED` label for all unmeasured downstream stages.
- Avoid serializing private filesystem paths, account identifiers, tokens, or unnecessary USB identifiers.
- Ensure screenshot generation runs outside the audio callback and does not pause playback.
- Provide deterministic rendering for automated screenshot tests.

### Acceptance criteria / exit gate

- Every displayed value is sourced from a live engine/framework snapshot or is clearly labelled unavailable.
- Requested and actual values are separate.
- Diagnostics update on seek, track change, DSP change, route change, and fallback.
- No unsupported physical DAC claim appears.
- A snapshot accurately reflects the moment it was captured.
- No fabricated score or penalty is shown.

---

## Phase 6 — Design System & Liquid Glass Foundation

**Priority:** High<br>
**Goal:** Establish a consistent visual system before large-scale screen construction.

### 6.1 Visual system

Define reusable tokens for:

- Color and semantic states.
- Typography hierarchy.
- Spacing and component density.
- Corner radii.
- Borders and surface elevations.
- Blur/translucency levels.
- Motion duration and spring parameters.
- Light/dark behavior if both themes are supported.
- Accessibility contrast and dynamic text sizing.

The visual direction should remain dark, restrained, tactile, and premium. Avoid decorative effects that obscure playback controls or technical information.

### 6.2 Glass renderer

Study and selectively adapt relevant patterns from the chosen reference implementations (including BitChord/Mochy only where their actual source, license, and dependencies have been inspected).

Evaluate:

- Background artwork capture.
- Blur and downsample strategy.
- Tint/color extraction.
- Specular highlight and border.
- Shadow/layer composition.
- Reduced-effects fallback.
- Existing Haze implementation, if already integrated.

Do not copy source code without checking its license and transitive dependencies. Reimplement the visual concept when licensing or architecture is unclear.

### 6.3 Performance strategy

- Cache artwork-derived colors and blur inputs.
- Avoid recapturing the full screen every frame.
- Keep blur resolution proportional to visual requirements.
- Avoid excessive overdraw and nested alpha layers.
- Add a reduced-effects mode.
- Profile frame time, GPU use, memory, and jank on the Redmi.
- Keep audio processing isolated from UI rendering.

### Acceptance criteria / exit gate

- Tokens and core surfaces are reusable.
- Every expensive effect has a fallback.
- No severe frame drops are introduced on the target device.
- Text and controls remain readable on varied artwork.
- The UI can be implemented without coupling Compose screens to native audio internals.

---

## Phase 7 — Navigation, Mini-player & Interaction Model

**Priority:** High<br>
**Goal:** Create stable app navigation and player interactions backed by one playback-state source of truth.

### 7.1 Main navigation

- Define the app's primary local-library destinations based on the current product information architecture.
- Keep navigation state independent of native stream objects.
- Preserve playback while moving between screens.
- Define back-stack behavior and deep-link behavior if applicable.

### 7.2 Mini-player

Display:

- Artwork.
- Track title and artist.
- Play/pause.
- Optional next/previous where layout allows.
- Clear expand affordance.

The mini-player must read from the shared playback state and send commands through the playback controller.

### 7.3 Gestures and motion

- Horizontal swipe may trigger previous/next only in clearly defined player surfaces.
- Pull-up expands Now Playing.
- Pull-down collapses it.
- Queue and lyrics panels must not steal gestures unexpectedly.
- Use velocity-aware spring transitions.
- Avoid gesture handlers that conflict with nested scroll, seekbar, or artwork interactions.
- Provide accessible click/tap alternatives for gestures.

### 7.4 State ownership

- UI sends intents/commands to the session/player controller.
- Playback state is observed from a single source of truth.
- Animations are derived from playback state and position.
- The UI must never manipulate Oboe/AAudio stream objects directly.

### Acceptance criteria / exit gate

- No accidental track skip from vertical sheet gestures.
- No stuck/duplicated player sheets.
- Playback remains active during navigation.
- Mini-player state survives configuration changes.
- Accessibility semantics and touch targets are covered.

---

## Phase 8 — Now Playing, Orientation & Layout Themes

**Priority:** High<br>
**Goal:** Deliver Default, Vinyl, and Poster Now Playing modes in portrait and landscape without coupling animation timing to audio timing.

### 8.1 Orientation behavior

- Respect the user's system Auto-Rotate setting by default.
- Use responsive Compose layout based on actual configuration/window size.
- Add a manual orientation control only where Android permits and where the activity lifecycle behavior is verified.
- Do not run a competing sensor listener that fights the system orientation policy.
- Do not promise fixed 120 fps. Use the display's supported refresh cadence and profile on the physical device.

### 8.2 Landscape composition

Left pane:

- Large artwork or vinyl deck.
- Artwork crop and aspect ratio appropriate to the selected theme.

Right pane:

- Track metadata.
- `Playing from {Source}`.
- Lyric line preview, where available.
- Previous, play/pause, next, favorite, more, and rotate controls.
- Technical stream line, populated from actual diagnostics.
- Seek and volume controls.
- Output, lyrics, and queue shortcuts.
- Hi-Res label only when its precise conditions are met.

### 8.3 Default theme

- Full-bleed artwork.
- Feathered vertical artwork dissolve/gradient.
- Restrained glass controls.
- Readable metadata and stable seek controls.

### 8.4 Vinyl theme

- Record with album art as center label.
- Groove detail and restrained highlights.
- Metallic tonearm with play/pause state animation.
- Rotation follows the actual playback state.
- Animation must not restart on Compose recomposition.
- Optional drag-to-seek and needle-drop interaction must have clear touch affordance, haptic limits, and conflict rules.
- Screen-off/background state must stop decorative frame work.
- Do not force a fixed refresh rate; let the platform schedule frames and measure the actual device behavior.

### 8.5 Poster theme

- Full-bleed editorial artwork.
- Strong typography hierarchy.
- Minimal floating controls.
- Composition adapts to portrait and landscape.

### 8.6 Theme selection sheet

- Preview cards for Default, Vinyl, and Poster.
- Selection state separated from applied/persisted state.
- Cancel discards preview changes.
- Apply persists the selected theme.
- Preview artwork must be local or deterministic test content.

### Acceptance criteria / exit gate

- All themes work in portrait and landscape.
- Current playback state drives animations correctly.
- Theme preference survives restart.
- Animation state does not restart due to recomposition.
- No animation work runs in the audio callback.
- Manual orientation behavior does not permanently lock the app to an awkward orientation.

---

## Phase 9 — Local Library, Metadata, Search & Queue Integrity

**Priority:** High<br>
**Goal:** Preserve the existing library while improving discovery, metadata, artwork, favorites, playlists, and queue editing.

### 9.1 Scanner and source permissions

- Preserve existing Room data and migrations.
- Support SAF and platform media access according to current Android permissions.
- Track persisted URI permission validity.
- Handle inaccessible, moved, renamed, or removed files.
- Prevent duplicate entries using a stable identity strategy.
- Do not assume path strings are stable identifiers for SAF documents.

### 9.2 Metadata and artwork

- Parse common FLAC/Vorbis metadata safely.
- Handle malformed tags, missing artwork, huge artwork, and inconsistent album artist fields.
- Store artwork cache keys and dimensions.
- Downsample display/notification artwork outside the UI and audio callback.
- Avoid repeated full-size artwork decode during scrolling.

### 9.3 Library screens

Support the existing product scope for:

- Songs.
- Albums.
- Artists.
- Folders or source locations where appropriate.
- Favorites.
- Playlists.
- Search, filters, and sorting.

Do not add additional categories if they duplicate existing navigation or database semantics.

### 9.4 Queue correctness

- Queue model must have stable entry identity even when the same track appears more than once.
- Drag reorder must operate against the latest queue revision.
- Shuffle must preserve the current playing item and position.
- Repeat-mode changes must not restart the track.
- Next/previous behavior must be deterministic for each repeat/shuffle mode.
- Persist queue only if the existing product behavior requires it; do not create unnecessary write churn.

### Acceptance criteria / exit gate

- Existing tracks remain discoverable after update and migration.
- Scanner handles unavailable sources without crashing.
- Duplicate detection is deterministic.
- Queue reorder cannot change the active track unexpectedly.
- Shuffle/repeat toggles preserve playback position.
- Room migrations are tested against a copy of the Phase 0 database.

---

## Phase 10 — Lyrics, Japanese Text Modes & Offline Cache

**Priority:** Medium-High<br>
**Goal:** Add reliable lyrics display, provider fallback, and Japanese reading assistance without altering original lyric text.

### 10.1 Lyrics source priority

1. Embedded FLAC lyrics.
2. Local `.lrc` or manually imported lyrics.
3. LRCLIB or another provider with reviewed API/terms.
4. Additional providers only after reliability, licensing, privacy, and endpoint review.

Never scrape protected pages or bypass access controls.

### 10.2 Cache model

Cache:

- Track identity and matching metadata.
- Lyrics body and timestamps.
- Provider ID and retrieval metadata.
- Language.
- Retrieval time and cache version.
- User edits/overrides separately from provider data.

Define cache invalidation and stale-data behavior. Preserve offline access after a successful cache operation.

### 10.3 Lyrics display

- Stable line progression from track position.
- Word-level timing only when the source provides reliable word timing.
- Stable wrapping and font scaling.
- Instrumental/no-lyrics state.
- Provider sheet and source attribution.
- Optional stagger animation that does not shift line timing.

### 10.4 Japanese modes

Provide:

- `Original`.
- `Furigana`.
- `Romaji`.

Evaluate Kuromoji/IPADIC package compatibility, license, size, initialization time, and Android runtime support before bundling.

- Load the tokenizer/dictionary lazily on an I/O dispatcher when Japanese assistance is first requested.
- Keep cold app startup independent of dictionary initialization.
- Preserve original text and source timestamps.
- Tokenize by sentence/line without breaking lyric alignment.
- Render furigana/ruby readings without destroying punctuation or spacing.
- Handle proper nouns, names, ateji, ambiguous readings, and mixed Japanese/Latin text.
- Allow a user-defined reading override stored separately in Room.
- Treat custom readings as user data and provide edit/delete controls.
- Convert katakana, hiragana, and kanji readings with explicit handling of uncertain readings.
- Never silently present an uncertain reading as guaranteed.

### 10.5 `文A` interaction

- Cycle between Original -> Furigana -> Romaji.
- Persist preferred mode only if product behavior expects it.
- Long-press a token to open a reading override editor.
- Do not force a long-press action on arbitrary text where token mapping is uncertain.

### Acceptance criteria / exit gate

- Cached lyrics work offline.
- Original lyric data remains unchanged.
- Japanese conversion runs lazily and does not affect cold start materially.
- Proper-noun/ambiguous reading cases have explicit test fixtures.
- User overrides persist and do not overwrite provider content.
- Unsupported providers fail gracefully.

---

## Phase 11 — MediaSession, Notification Artwork & Background Reliability

**Priority:** Medium-High<br>
**Goal:** Ensure Android media controls, foreground playback, metadata, artwork, audio focus, and service lifecycle remain consistent.

### 11.1 Media metadata and artwork

- Provide title, artist, album, duration, and artwork where available.
- Generate a bounded artwork representation (512x512 may be used as a default target, subject to aspect ratio and memory budget).
- Encode artwork off the main playback/control path.
- Use the correct AndroidX Media3 `MediaMetadata` API for the installed dependency version; verify the method signature rather than copying a deprecated overload.
- Avoid re-encoding the same artwork on every progress update.

### 11.2 Notification and custom actions

- Ensure play/pause/next/previous target the single playback state owner.
- Add favorite/repeat actions only if the active media session API and OS surface support them.
- Do not assume every lockscreen or notification surface displays custom commands identically.
- Keep artwork and metadata synchronized after track changes.

### 11.3 Background playback

- Validate foreground-service declarations for the target SDK.
- Handle audio focus loss, transient duck/pause policy, noisy route events, process recreation, and service shutdown.
- Keep wake lock state tied to actual playback requirements.
- Test repeated screen-off sessions and battery/thermal impact.

### Acceptance criteria / exit gate

- Notification controls operate the same playback state as the app UI.
- Artwork appears where supported by the OS/device.
- Playback survives screen-off and navigation.
- Audio focus transitions are deterministic.
- No wake lock or service leak is found.

---

## Phase 12 — Provider-Compliant Streaming Hub & System MediaSession Companion

**Priority:** Optional / High complexity<br>
**Goal:** Provide a safe connected-services experience while keeping local FLAC playback independent and first-class.

### 12.1 Feasibility gate per provider

Evaluate each provider separately:

- Qobuz.
- Apple Music.
- YouTube Music.
- Spotify.

For each provider, document:

- Official SDK/API availability and Android support.
- Developer/account approval requirements.
- Authentication and token lifecycle.
- Subscription requirements.
- Search, library, playlist, and playback capabilities.
- Playback handoff or external-session behavior.
- DRM and audio-output restrictions.
- Branding and attribution obligations.
- Data/analytics limitations.

Do not infer that an official catalogue API grants permission to fetch or decode raw playback audio. Do not build a fake provider integration that only opens an app but is represented as native integrated playback.

### 12.2 System MediaSession Companion mode

- Offer an optional user-controlled `MediaSession Companion` feature.
- Explain why Notification Listener access is requested and what metadata/state SONORA reads.
- Require the user to enable the listener through Android settings.
- Observe active sessions using `MediaSessionManager` and supported `MediaController` APIs.
- Read only metadata, artwork, playback state, timeline, and transport controls that the external session exposes.
- Do not capture PCM or route protected audio through SONORA's native decoder.
- Allow external-session UI to appear in SONORA's Vinyl/Poster layouts as a companion view, with the external app clearly identified as the source.
- Use lyrics from legitimate local/provider sources and match them cautiously against metadata.
- Replay statistics may track only available session state and observable transitions; identify them as estimates when position updates are sparse.
- Provide disconnect/disable controls and do not store unnecessary notification content.

### 12.3 Provider-safe UI and privacy

- Connected Services settings must clearly distinguish `Official integration`, `External app companion`, and `Handoff`.
- Do not scrape protected content.
- Do not bypass DRM, ads, subscriptions, login, or provider API limits.
- Do not intercept third-party network traffic or insert ad-blocking behavior into external apps.
- Keep SONORA telemetry minimal and opt-in where practical.
- Store provider tokens using Android Keystore-backed secure storage appropriate to the existing architecture.
- Ensure a provider outage or revoked token does not affect local library playback.

### Acceptance criteria / exit gate

- Every provider path has documented legal/technical capability and a tested auth model.
- Companion access is explicitly user-enabled and revocable.
- No protected audio is decoded or intercepted by SONORA.
- External session metadata is labelled by source and confidence.
- Local playback remains independent of provider services.
- Unsupported integrations are marked `BLOCKED` or deferred, not stubbed as complete.

---

## Phase 13 — QA, Performance, Security & Release Candidate

**Priority:** Critical before release<br>
**Goal:** Verify the complete 1.2 scope across automated tests, target hardware, database migration, performance, security, and release packaging.

### 13.1 Automated audio tests

- FLAC decode correctness against reference PCM.
- Sample sign/width conversion.
- Channel ordering.
- Ring-buffer concurrency, wrap-around, overflow, and underflow.
- EOF versus decode error.
- Track-generation cancellation.
- Pure bypass identity.
- DSP coefficient/reference vectors.
- Gain/headroom and clipping.
- Dither behavior.
- Resampler frequency response, aliasing, and group delay.
- Route negotiation and stale-event rejection.
- Mixer-attribute unsupported/accepted paths.
- Audio Pipeline evidence/status mapping.

### 13.2 App tests

- Room migrations from the Phase 0 database copy.
- Library scan and SAF permission loss.
- Metadata/artwork errors.
- Queue reorder and duplicate track identity.
- Shuffle/repeat position preservation.
- Lyrics cache and provider errors.
- Japanese mode conversion and user overrides.
- Theme persistence and orientation transitions.
- Notification actions and MediaSession state.
- MediaSession Companion opt-in/disable and unavailable-session handling.

### 13.3 Target device verification

Target: Redmi Note 13 Pro 5G (`2312DRA50G`) on the available Android/HyperOS build.

Capture:

- `adb install -r` and update-over-existing-data behavior.
- App launch, permission behavior, and crash-free startup.
- FLAC playback at 16-bit/44.1 kHz, 24-bit/48 kHz, 24-bit/96 kHz, and any available 192 kHz fixtures.
- Native decoder versus Media3 fallback behavior.
- Route detection for built-in, wired (if present), Bluetooth, and USB DAC (if available).
- Stream requested-versus-actual rate, format, and sharing mode.
- Pause, resume, seek, rapid seek, track skip, and queue advance.
- Screen-off endurance for at least 60 seconds and longer soak testing before release.
- Audio focus interruption and route unplug/replug.
- CPU, memory, thermal, battery, underrun, xrun, and starvation metrics.
- `adb logcat` and supported `dumpsys` audio outputs.
- `adb shell dumpsys gfxinfo com.sonora` for UI frame behavior where the command is supported and useful.

Do not claim device verification for hardware that was not physically connected. Do not claim a command succeeded if the device build does not expose it.

### 13.4 Performance budgets

Set measurable budgets after Phase 0 baseline measurements. At minimum track:

- Cold start and first-track latency.
- Decoder CPU during playback.
- Audio callback duration and xrun count.
- Memory use during library browsing and artwork-heavy screens.
- UI frame timing and jank in Now Playing.
- Battery drain during screen-off playback.
- Thermal behavior during long sessions.
- Startup cost of optional Kuromoji initialization.

Avoid arbitrary targets that cannot be measured on the available device. Where targets are proposed, record baseline and measurement method.

### 13.5 Security and privacy

- Inspect exported components, intent filters, file providers, and permissions.
- Secure provider tokens.
- Avoid logging SAF paths, account tokens, or sensitive identifiers.
- Validate imported files and metadata against malformed input.
- Review third-party dependency licenses and known vulnerabilities.
- Verify exported PNG snapshots do not leak private identifiers.
- Confirm that disabling a connected service revokes local references/tokens as designed.

### 13.6 Build and release

- Run the verified module-specific build/test/lint task set.
- Build debug and release variants.
- Resolve newly introduced actionable lint warnings; document justified suppressions and pre-existing warnings.
- Verify APK/AAB signature and package ID.
- Test clean install and upgrade install over the previous app version.
- Test Room migration from a copy of the real user database.
- Confirm release notes list supported features, limitations, and unverified hardware capabilities.

### Required documentation

- `docs/ARCHITECTURE.md`
- `docs/AUDIO_ROUTING.md`
- `docs/PCM_DATA_CONTRACT.md`
- `docs/AUDIO_INTEGRITY.md`
- `docs/DSP_AND_EQ.md`
- `docs/AUDIO_PIPELINE.md`
- `docs/DEVICE_VALIDATION.md`
- `docs/LYRICS_AND_ROMAJI.md`
- `docs/STREAMING_INTEGRATIONS.md`
- `docs/QA_REPORT.md`
- `docs/CHANGELOG_1.2.md`

### Acceptance criteria / release gate

- Clean build succeeds.
- Critical audio and data tests pass.
- No unresolved critical playback crash or known data-loss issue.
- Database migration is verified against a preserved baseline copy.
- Target-device report is complete.
- Unsupported features are labelled `UNVERIFIED`, `BLOCKED`, or deferred.
- Bit-perfect-to-DAC claims are present only with reproducible measurement evidence.
- Release artifacts and checksums are recorded.

---

# 4. Dependency and Execution Order

The nominal phase order is:

| Order | Phase | Depends on | Exit gate |
|---:|---|---|---|
| 1 | Phase 0 — Audit & baseline | None | Stable, documented baseline |
| 2 | Phase 1 — Routing & bypass foundation | Phase 0 | Deterministic route and stream negotiation |
| 3 | Phase 2 — Native playback integrity | Phases 0–1 | Stable decode, buffer, and engine lifecycle |
| 4 | Phase 3 — DSP and resampler | Phases 1–2 | Bypass and active DSP reference tests |
| 5 | Phase 4 — EQ and AutoEQ | Phase 3 | Filter, graph, solver, and profile tests |
| 6 | Phase 5 — Audio Pipeline | Phases 1–4 | Diagnostics match live evidence |
| 7 | Phase 6 — Design system | Phase 0 | Reusable visual components and fallbacks |
| 8 | Phase 7 — Navigation/player motion | Phase 6 | Stable navigation and interaction state |
| 9 | Phase 8 — Now Playing themes | Phases 6–7 | Portrait/landscape/theme verification |
| 10 | Phase 9 — Library and queue | Phase 0 | Existing library and queue integrity |
| 11 | Phase 10 — Lyrics and Japanese modes | Phase 9 | Cache and conversion tests |
| 12 | Phase 11 — MediaSession/background | Phases 2 and 7 | Background and notification reliability |
| 13 | Phase 12 — Streaming/companion | Phases 2 and 11, provider review | Approved integrations only |
| 14 | Phase 13 — QA and release | All selected phases | Release candidate verified |

Phases 6–9 may be worked on in parallel with audio work only after shared interfaces are agreed and the change set is isolated. Parallel work must not modify the same playback ownership, persistence, or route-negotiation contracts without review.

### Initial kickoff scope

1. Execute Phase 0 completely.
2. If Phase 0 acceptance criteria pass, proceed to Phase 1 as a separate implementation unit.
3. If Phase 0 exposes a critical blocker, stop and report it. Do not proceed by assuming the baseline is healthy.
4. Stop after Phase 1 and present the implementation, tests, device evidence, limitations, and next-step proposal for review.
5. Do not start Phase 2 until Phase 1 has been reviewed and accepted.

---

# 5. Codex Execution Contract

Use this contract for every phase.

## 5.1 Before editing

1. Inspect the current repository and working tree.
2. Read the relevant architecture and validation documents.
3. Confirm the current phase and its acceptance criteria.
4. Identify dependencies on earlier phases.
5. Search for existing implementations before creating new classes or files.
6. List the expected files to change and explain why.
7. Identify potential API-level, device, licensing, and migration risks.
8. Define the tests that will prove the intended behavior.

## 5.2 During implementation

1. Implement only the current phase and its necessary dependencies.
2. Keep changes small enough to review and revert.
3. Reuse existing abstractions when they are correct.
4. Do not duplicate state ownership.
5. Do not add a dependency without explaining why it is needed.
6. Do not upgrade toolchains as unrelated cleanup.
7. Do not report UI placeholders, stubs, mock values, or unconnected controls as implemented features.
8. Never hard-code a device capability based solely on the target phone model.
9. Never convert unknown state into a success status.
10. Add/update tests alongside implementation.

## 5.3 Verification

Run the relevant Gradle/native commands discovered in Phase 0. A suggested full app/audio check is:

```bash
./gradlew :core-audio:assembleDebug \
  :core-audio:testDebugUnitTest \
  :app:assembleDebug \
  :app:testDebugUnitTest \
  :app:lintDebug
```

Only run task paths that exist in the repository. If task names differ, use the actual names discovered with Gradle and report the substitution.

For each verification layer, report separately:

- Build attempted/result.
- Unit tests attempted/result.
- Instrumentation/native tests attempted/result.
- Lint result and whether warnings are new or pre-existing.
- Physical-device test attempted/result.
- Measurement test attempted/result.
- Tests not run and why.

Do not state `BUILD-VERIFIED` if the build command was not run. Do not state `DEVICE-VERIFIED` based on emulator output or source inspection. Do not state `MEASUREMENT-VERIFIED` based on a log label alone.

## 5.4 Documentation and phase report

Update relevant documentation and changelog. At the end of the phase report:

1. Summary of implemented behavior.
2. Files changed and purpose.
3. Dependencies added/removed/updated.
4. Architecture decisions made.
5. Build/test/lint results.
6. Physical-device results.
7. Measurement results.
8. Known limitations and unverified claims.
9. Database or user-data impact.
10. Remaining work for the next phase.
11. Exact commit hash or working-tree status.

Stop at the specified phase boundary. Do not silently continue to the next phase.

## 5.5 Required status vocabulary

- `IMPLEMENTED` — code exists and is integrated.
- `BUILD-VERIFIED` — relevant build succeeded.
- `UNIT-VERIFIED` — relevant automated unit tests passed.
- `INSTRUMENTATION-VERIFIED` — instrumentation tests passed on an Android runtime.
- `DEVICE-VERIFIED` — tested on the stated physical target device.
- `MEASUREMENT-VERIFIED` — confirmed by a reproducible measurement procedure and recorded evidence.
- `UNVERIFIED` — not yet proven or not exposed by the platform.
- `BLOCKED` — cannot proceed because of a documented dependency, API, hardware, licensing, or permission limitation.
- `DEFERRED` — intentionally moved out of the current release scope.

A feature can have several statuses. Never call a feature “complete” just because code was written.

---

# 6. Definition of SONORA Update 1.2

SONORA 1.2 is ready for release when:

- Local FLAC playback is stable and reference-tested.
- The playback engine has one clear owner and deterministic lifecycle behavior.
- Output routing and fallback are transparent.
- The app requests source-rate output whenever supported and avoids unnecessary conversion.
- Pure application bypass is verified against reference PCM.
- Active DSP, EQ, and down-resampling are optional, documented, and tested.
- Audio Pipeline diagnostics report facts, provenance, and unknowns accurately.
- Player UI is polished, accessible, responsive, and performant on the target phone.
- Library, metadata, queue, lyrics, and background controls work reliably.
- Japanese lyric modes preserve original text and expose uncertain readings.
- External service features use only provider-approved or user-enabled Android mechanisms.
- User data survives update and database migrations.
- Physical-device validation and release documentation are complete.

**Core engineering principle:** SONORA must tell the user what it knows about the signal path, how it knows it, what it requested, what the platform actually reported, and what remains unverified. Fidelity claims must follow evidence, not ambition or UI labels.

---

# 7. Official Technical References

Use these as the starting point for API behavior. Re-check documentation against the project's compile SDK and dependency versions before implementation.

- [Android AudioManager API](https://developer.android.com/reference/android/media/AudioManager.html) — device enumeration, supported mixer attributes, and preferred mixer attributes.
- [Android AudioMixerAttributes API](https://developer.android.com/reference/android/media/AudioMixerAttributes) — mixer behavior and format information, including `MIXER_BEHAVIOR_BIT_PERFECT`.
- [Android AAudio guide](https://developer.android.com/ndk/guides/audio/aaudio/aaudio) — stream format, requested versus queried stream properties, sharing modes, and performance modes.
- [Android AudioTrack API](https://developer.android.com/reference/android/media/AudioTrack) — AudioTrack behavior and performance modes.
- [Android MediaSessionManager API](https://developer.android.com/reference/android/media/session/MediaSessionManager) — active media-session access and Notification Listener requirements.
- [AndroidX Media3 MediaMetadata.Builder API](https://developer.android.com/reference/androidx/media3/common/MediaMetadata.Builder) — artwork data and media metadata APIs.

---

**Document version:** 1.2 Engineering Roadmap<br>
**Supersedes:** Previous `SONORA-Update-1.2-Endgame-Roadmap.md` as the detailed engineering execution specification.<br>
**Implementation status:** Not implied by this document; all implementation and verification states must be reported by Codex from the live repository.
