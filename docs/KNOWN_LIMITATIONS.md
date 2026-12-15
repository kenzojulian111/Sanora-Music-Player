# SONORA 1.2 verification limits

- [Phase 1 routing](AUDIO_ROUTING.md) can stop waiting on an unresponsive provider. An outstanding kernel read may still hold its worker and descriptor until the provider returns. Four managed worker slots and eight native reader slots bound resource use. Exhaustion rejects additional provider work. The timeout does not bound OEM output driver calls.
- An endpoint that rejects every source-rate format and reports no usable lower rate yields a visible failure. SONORA does not synthesize an upsampling fallback.

- The [device evidence](baseline/device.md) covers the built-in speaker and one library snapshot. External device routing and physical output measurements remain UNVERIFIED.
- A physical jack, Android's direct playback capability, an exclusive stream or a preferred mixer setting alone cannot prove bit-exact hardware output. Android can expose only part of the route. Bluetooth codec behavior and physical DAC clocks require independent evidence.
- The native engine accepts one owner at a time. Seeking depends on the provider and committed gapless data. The timeline uses client playback counters and cannot measure acoustic latency.
- The original checkout has local work outside the public Git branch. Use the [baseline audit](BASELINE_AUDIT.md) for the matching public product inputs and the [build record](baseline/build.md) for existing warnings. No physical benchmark or new release APK is implied by these reports.
