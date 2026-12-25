# SONORA DIRECT USB / UAC — ENGINEERING REVIEW ADDENDUM

For Master Prompt U1–U15

Purpose: Append this document to the existing master prompt. It supplements the original requirements; it does not replace the U1–U15 task structure.

> Penerapan pada branch UAC, 25 Desember 2026. Master prompt berada di percakapan proyek. Lampiran ini berlaku bersama keputusan arsitektur yang telah disetujui. Jalur produksi yang diuji memakai usbfs dan satu UsbDeviceConnection. libusb hanya diaudit, tanpa integrasi atau klaim kelayakan di target. Lihat [audit dan bukti U1–U7](UAC_U1_AUDIT.md) serta [log tiap gate](../UAC_TEST_LOG.md). Butir berikut menetapkan kriteria, bukan hasil pengukuran.

## A. NON-NEGOTIABLE ENGINEERING GATES

### A1. U1 IS A FEASIBILITY GATE, NOT JUST A REPOSITORY STUDY

Before any driver implementation or upstream code copy, U1 must establish whether the proposed user-space USB audio transport is technically viable on the actual Android target.

The U1 report must distinguish:
- Confirmed from source code.
- Confirmed from Android/API documentation.
- Confirmed by a runnable prototype or physical device.
- Assumed but not yet verified.
- Unsupported or blocked.

Do not mark isochronous streaming as supported merely because:
- USB descriptors can be read.
- A device file descriptor can be obtained.
- libusb can be compiled.
- A USB interface can be enumerated or claimed.

Required evidence:
1. The exact libusb version and commit.
2. Whether that version supports asynchronous isochronous transfers on the target Android kernel/USB host stack.
3. Whether the Android-provided file descriptor can be wrapped and used for the required transfer path.
4. Whether transfer submission, completion, cancellation, and device detach work.
5. Whether Android's system USB audio stack or another process already owns the relevant interface.
6. A minimal physical-device proof before U7 is approved.

If any essential capability cannot be verified, STOP and report the blocker. Do not create a fake DirectUsbSink or silently substitute bulk transfers for isochronous audio.

### A2. ANDROID USB OWNERSHIP MUST BE EXPLICIT

Do not assume that Linux desktop kernel-driver operations work identically on Android.

In particular:
- Do not assume libusb_detach_kernel_driver() is available or effective on every Android device.
- Do not assume the Android USB Host API and libusb can independently claim the same interface.
- Do not call Java claimInterface() and native libusb_claim_interface() on the same interface without proving the ownership model is valid.
- Do not detach or interfere with a system driver unless the target device, permissions, kernel behavior, and recovery path are verified.
- Document who owns the UsbDeviceConnection file descriptor and exactly when it is closed.
- Ensure there is one authoritative owner for interface claim/release.

If the Android system audio service has already claimed the interface, report the actual behavior and supported recovery path. Never promise automatic takeover without evidence.

### A3. REPOSITORY AND LICENSE VERIFICATION

The four repository URLs in the original prompt are unverified candidates. Treat their names, capabilities, licenses, and availability as unknown until checked.

For each repository:
- Verify that the URL resolves and the repository is accessible.
- Record exact commit SHA and retrieval date.
- Inspect the actual LICENSE/COPYING/NOTICE files.
- Inspect source files, build scripts, dependency licenses, and transitive dependencies.
- Record whether the code is suitable for Android host-mode isochronous playback, not merely USB enumeration or capture.
- Do not infer license compatibility from a README badge or repository description.

Do not treat the original license compatibility list as a substitute for a file-by-file legal review. In particular, do not automatically classify every Apache-2.0, LGPL, or MPL combination as safe to copy into the project. Preserve required notices and obtain a qualified review if distribution implications are unclear.

No upstream code may be copied into SONORA before the user approves the U1 recommendation.

## B. ARCHITECTURE AND ROUTING CLARIFICATIONS

### B1. CAPABILITY-BASED ROUTING

USB device detection, USB permission, interface ownership, clock configuration, transport initialization, and active streaming are separate states.

DirectUsbSink may become the selected output only after all required checks succeed:
1. Device matches an eligible USB audio device.
2. Permission is granted.
3. Required interface and alternate setting are available.
4. Interface ownership is acquired using the verified ownership model.
5. Required clock/sample-rate controls succeed where applicable.
6. Isochronous transport initializes successfully.
7. Initial transfer submission succeeds.

If any step fails:
- Release every acquired resource.
- Record the exact failure stage and error.
- Route to the existing Android backend according to the configured fallback policy.
- Never report Direct USB as active when it is only detected or initializing.

Do not modify the internal Oboe/AAudio or AudioTrack implementations. Add routing around them only.

### B2. DEFINE BACKEND TRANSITIONS

Specify behavior for:
- USB DAC attached while Android playback is already active.
- USB DAC detached during playback.
- Permission denied or revoked.
- Interface claim failure.
- Unsupported sample rate or PCM format.
- Direct USB initialization timeout.
- Kill-switch turned OFF during playback.
- Kill-switch turned ON while a DAC is already attached.

Do not allow two backends to emit audio simultaneously. Use a controlled mute/stop/release/switch/initialize/start sequence. If a seamless transition cannot be guaranteed, prefer a short, safe pause over overlapping output or an uncontrolled transient.

### B3. DEVICE IDENTITY AND QUIRKS

VID:PID alone is not a sufficient long-term device identity.

Where available, include:
- VID and PID.
- bcdDevice.
- UAC revision.
- Interface number.
- Endpoint address.
- Alternate setting.
- Relevant descriptor fingerprint.
- Firmware revision, if exposed reliably.

Do not persist USB serial numbers or other identifiers unnecessarily. Avoid collecting device identity beyond what is needed for routing and compatibility.

Quirks must be narrowly scoped, documented with evidence, and disabled by default. A quirk must never override a descriptor or control result without a recorded reason and a test.

## C. AUDIO SAFETY AND BIT-PERFECT POLICY

### C1. RESOLVE THE SAFETY-GAIN / BIT-PERFECT CONFLICT

The original prompt requires a safe startup attenuation of approximately -35 dB to -40 dB and also requires Bit-Perfect Mode to bypass non-unity software scaling. These requirements conflict unless an explicit operating policy is defined.

Implement and document separate states:

1. SAFE STARTUP:
   - Output muted during initialization.
   - Conservative gain policy applied before playback.
   - No automatic restoration of an unsafe previous volume.
   - User must deliberately raise volume.
   - IEM/headphone warning shown before first physical test.

2. DSP MODE:
   - Software volume, EQ, ReplayGain, and other configured processing may operate.
   - Headroom and clipping protection are tested.

3. BIT-PERFECT MODE:
   - PCM samples must remain unchanged after the defined bit-perfect boundary.
   - No non-unity software gain, EQ, ReplayGain, dither, sample-rate conversion, or sample-format conversion that changes sample values.
   - If the selected output format cannot carry the source samples exactly, Bit-Perfect Mode must be unavailable or explicitly report that the path is not bit-perfect.
   - Hardware volume control may be used only if its behavior is known and does not alter the digital sample payload. Do not assume every DAC's Feature Unit control is outside the sample path.

A startup ramp changes sample values during the ramp. Therefore define the exact bit-perfect verification boundary and policy:
- Either keep the stream muted until a documented transition, then begin the bit-perfect payload unchanged; or
- State that the transition interval is not bit-perfect and exclude it from steady-state bit-exact claims.

Do not simultaneously claim uninterrupted bit-perfect output and apply a software fade to the same PCM samples.

### C2. HARDWARE VOLUME CONTROL

Feature Unit support is optional and device-dependent.

Before enabling it:
- Parse the correct control interface and entity.
- Read supported control bits.
- Read current value and range where supported.
- Respect per-channel versus master controls.
- Clamp all values to the reported range and resolution.
- Verify SET_CUR with GET_CUR when supported.
- Handle STALL, timeout, unsupported request, and inconsistent responses.
- Never assume a reported range is safe for a connected IEM.

Do not automatically write maximum volume. Keep hardware volume disabled unless the user explicitly selects it and the device capability is verified.

### C3. PCM REPRESENTATION AND BIT-EXACT TESTS

Before writing the ring-buffer-to-USB adapter, inspect the actual SONORA PCM representation.

Do not assume the existing ring buffer stores integer PCM. It may store float PCM or another internal format.

The U1/U7 design report must identify:
- Decoder output representation.
- DSP input/output representation.
- Ring-buffer sample representation.
- Channel layout.
- Sample rate ownership.
- Whether resampling occurs.
- USB serialization format.

If the existing pipeline converts integer PCM to float, exact reconstruction may be possible only under defined conditions and must be tested. Do not claim byte identity across representations without specifying the comparison boundary.

Test separately:
- Decoder output against a trusted FLAC reference vector.
- Ring-buffer samples against the expected post-policy samples.
- Serialized USB PCM against the expected payload.
- Format negotiation against actual control/descriptor results.

Include S16, packed S24_3, 24-in-32, and S32 only where the device actually supports them. Verify signedness, sign extension, padding/alignment, endianness, channel order, and byte count.

## D. CLOCK, PACKET SCHEDULING, AND PLAYBACK POSITION

### D1. FEEDBACK AND PACKET SCHEDULER

Do not assume all asynchronous endpoints expose feedback in the same way.

Determine sync type from descriptors and the actual endpoint topology. Validate feedback endpoint address, direction, usage, packet size, interval, and format before parsing.

The feedback parser must:
- Validate raw length before reading.
- Decode the format applicable to the negotiated USB speed and endpoint specification.
- Reject impossible values and outliers.
- Use a bounded filter rather than reacting to every raw sample.
- Fall back to nominal scheduling on timeout or invalid feedback.
- Record feedback loss and recovery events.
- Avoid abrupt packet-size changes.

Do not hardcode 10.14 or 16.16 solely from Full-Speed/High-Speed labels. Confirm the applicable format from the endpoint specification and actual descriptor context.

### D2. PACKET SIZE AND BANDWIDTH VALIDATION

Validate packet scheduling against:
- USB speed.
- bInterval.
- Endpoint synchronization and usage type.
- wMaxPacketSize, including high-bandwidth transaction bits where applicable.
- Channels.
- Subslot size.
- Sample rate.
- Feedback-derived rate where applicable.

Prove that the requested number of audio bytes fits the endpoint's permitted payload. Reject unsupported configurations before starting playback.

### D3. PLAYBACK POSITION MODEL

Maintain separate counters:
- decodedFrames
- submittedFrames
- completedFrames
- estimatedQueuedFrames
- estimatedPresentationFrames

Use a monotonic clock and 64-bit frame counters.

Do not equate USB transfer completion with the instant sound leaves the DAC. Internal DAC buffering and hardware latency may remain unknown.

Expose playback position as an estimate with a documented latency model. Use session/generation IDs so stale completions from a previous track or seek cannot move the current seekbar.

On seek, rate change, track switch, or detach:
- Stop or mute as required.
- Invalidate old transfer generations.
- Cancel and drain outstanding transfers safely.
- Reset relevant counters and queue estimates.
- Reinitialize clock/alternate setting as required.
- Resume only after the new stream is ready.

Do not promise cross-sample-rate gapless playback unless the DAC and transport can change clock/rate without an audible interruption. Treat same-rate gapless and cross-rate transition as separate capabilities.

## E. ANDROID LIFECYCLE, THREADING, AND RECOVERY

### E1. SINGLE LIFECYCLE OWNER

Use one coordinator/state machine for USB attach, permission, initialization, playback, suspend, detach, recovery, and release.

Every connection session must have a unique generation/session ID. Asynchronous callbacks must verify that their session is still current before touching state or buffers.

### E2. THREAD AND CALLBACK RULES

- No blocking USB operations on the main thread.
- No heap allocation, unbounded logging, or blocking mutex operations in the real-time transfer callback/hot path.
- Use bounded queues and explicit buffer ownership.
- Define thread shutdown and join behavior.
- Define cancellation semantics for every outstanding transfer.
- Prevent use-after-free when callbacks arrive during detach.
- Treat thread-priority elevation as best-effort; document fallback behavior.

### E3. POWER AND AUDIO FOCUS

Use foreground service and WakeLock only when justified by active playback and Android platform requirements.

Do not promise that a WakeLock guarantees uninterrupted USB host operation under every MIUI/HyperOS battery policy.

Test screen-off, Battery Saver, process recreation, audio focus loss, alarm/phone interruption, and background restrictions on the actual target device.

Define whether focus regain resumes automatically or requires user action. Avoid unexpected loud playback after an interruption.

### E4. DETACH AND FALLBACK

On detach:
1. Immediately prevent new writes to the detached device.
2. Mute or stop the active path safely.
3. Cancel outstanding transfers.
4. Wait for or safely invalidate completions.
5. Release interface and native resources exactly once.
6. Close the connection/FD through its authoritative owner.
7. Update lifecycle and telemetry.
8. Apply the configured fallback policy.

Test repeated detach/replug and delayed callbacks. No stale callback may reopen, write to, or mutate a new device session.

## F. TELEMETRY AND VALIDATION CLAIMS

### F1. TELEMETRY CONFIDENCE

Every displayed field must be classified as:
- VERIFIED: directly confirmed by a successful control transaction or measured transport state.
- REPORTED: supplied by a descriptor, Android API, driver, or device.
- ESTIMATED: calculated from counters, timestamps, or a latency model.
- UNAVAILABLE: not obtainable.

Never display a guessed sample rate, bit depth, sync mode, feedback rate, or mixer state as verified.

### F2. MIXER-BYPASS CLAIM

`dumpsys media.audio_flinger` is useful diagnostic evidence but is not, by itself, sufficient proof of the complete USB data path or electrical output behavior.

Use multiple evidence sources:
- DirectUsbSink session state.
- Successful native isochronous transfer submissions/completions.
- Negotiated endpoint/clock/format data.
- Android AudioFlinger state as supporting evidence.
- A bit-exact payload test.
- External measurement if making a claim about the DAC's physical digital/analog output.

Use precise labels such as "User-space USB transport active" and "Android AudioFlinger output path not observed for this stream" only when the evidence supports them. Do not use "Mixer Bypassed" as a blanket claim without defining what was verified.

### F3. ERROR TELEMETRY

Capture:
- Failure stage.
- Error code and native/library source.
- Device descriptor summary.
- Interface and alternate setting.
- Negotiated format.
- Transfer queue depth.
- Last successful submission/completion.
- Lifecycle state and session ID.
- Recovery/fallback result.

Avoid logging sensitive identifiers or unbounded per-packet logs. Provide a user-triggered diagnostic export.

### F4. TEST CLASSIFICATION

Every U# report must separate:
1. Unit tests.
2. Native/integration tests.
3. Build and static checks.
4. Physical-device tests.
5. Not tested / blocked.

A successful Gradle build is not proof of physical USB playback. A passing parser test is not proof of real descriptor compatibility. A passing bit-exact unit test is not proof of DAC-side electrical output integrity.

## G. REQUIRED REGRESSION AND ACCEPTANCE RULES

### G1. PRESERVE EXISTING OUTPUT ENGINES

After every task that touches routing or shared audio code:
- Run existing AAudio/Oboe tests.
- Run existing AudioTrack/Direct PCM tests.
- Verify speaker, wired analog, Bluetooth, and no-DAC behavior where applicable.
- Confirm no simultaneous output from two backends.
- Confirm kill-switch OFF restores the existing route.

Do not modify the internals of AAudio/Oboe or AudioTrack/Direct PCM under this workstream.

### G2. U1–U15 STOP GATES

Continue the original one-task-per-cycle rule.

At every U# completion:
- Show exact files changed.
- Show test commands and results.
- Show build result.
- Show git diff --name-only.
- Update UAC_TEST_LOG.md.
- List unresolved risks and physical tests still pending.
- Stop and wait for explicit user approval.

Do not mark a physical test PASS based on a simulated test, unit test, log inference, or successful build.

### G3. RELEASE READINESS

Before U15 is complete:
- Perform repeated open/close and detach/replug resource tests.
- Check file descriptor, native allocation, thread, and WakeLock cleanup.
- Build from a clean checkout using pinned toolchain/dependency versions.
- Record dependency checksums and exact commits.
- Verify third-party notices and source modifications.
- Keep ../_uac_refs/ outside the SONORA repository.
- Do not require git status to be empty if intentional, documented release files are present; instead require a reviewed, clean, committed release state with no accidental or untracked artifacts.

## H. REQUIRED U1 REPORT FORMAT

Antigravity must stop after U1 and present:

1. Repository availability:
   URL, clone status, exact commit SHA, retrieval date.

2. License audit:
   LICENSE/COPYING/NOTICE contents and dependency-license findings.
   No guessed or inferred license conclusions.

3. Technical capability matrix:
   Descriptor parsing, Android FD wrapping, interface ownership, asynchronous isochronous OUT, feedback IN, cancellation, detach recovery, volume controls, UAC version coverage.

4. Android target feasibility:
   What is proven, what is only inferred, what requires a physical prototype, and what is blocked.

5. SONORA codebase audit:
   Actual PCM representation, ring-buffer type, current sink boundary, native build setup, USB permission code, and existing backend routing.

6. Recommended implementation strategy:
   One primary upstream basis at most, clean-room components where appropriate, exact files proposed for adaptation, and reasons for the choice.

7. Risk register:
   Risk, severity, evidence, mitigation, and whether it blocks U2/U3/U7.

8. Minimal proof-of-concept plan:
   Smallest safe experiment that can establish Android isochronous playback feasibility without changing normal playback.

9. Exact proposed file changes:
   No source code changes beyond the approved U1 documentation/draft files.

10. Explicit STOP:
    Do not begin U2 or copy upstream code until the user reviews and approves the U1 report.

END OF ENGINEERING REVIEW ADDENDUM
