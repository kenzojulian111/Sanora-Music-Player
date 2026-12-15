# DSP and AutoEQ Studio

AAudio and Direct PCM use the same native renderer. The app negotiates the original rate first. At equal rates with unity gain, no active filters and no dither, the signed left-aligned I32 block goes directly to the output packer. Integer output preserves source precision if the container is wide enough. A narrower container loses bits. Float conversion can round a 32-bit source. No setting certifies physical output.

## Processing order

1. When the client requires a lower rate, Sinc64 filters source frames and returns normalized doubles. At equal rates the processing path scales I32 by 2⁻³¹. The engine rejects upsampling. Seek clears history and continuous gapless audio retains it.
2. Apply the route's ReplayGain multiplier. The app limits this using the tag peak or unity when no useful peak is available. Application volume lock forces unity and disables dither. Device volume remains under platform control.
3. The native EQ accepts up to 15 peaking and shelf filters with independent channel state. The configuration evaluates the magnitude product across 16 octaves and every band center. The preamp uses the lower of the requested gain and the reciprocal of the largest predicted boost. The sampled estimate cannot guarantee transient headroom. EQ defaults off. Application volume lock bypasses EQ. There is no limiter or crossfeed.
4. Optional TPDF adds two independent draws from a seeded sequence as a difference in destination LSBs, only for narrower integer output. The per-device preference defaults off. The renderer rounds processed samples once and saturates to the target range. Without processing, narrowing keeps the most significant bits. Float output skips dither.

[Native vectors](../core-audio/src/main/cpp/native_tests.cpp) cover byte preservation, gain, saturation, 100,000 quantized silence samples, two overlapping +6 dB peaks, channel separation and reset. The [resampler measurements](audio-validation/PHASE_3_RESAMPLER.md) cover four host conversions. Signal Path shows converted rates and the output trace reports the filter configuration. A reported Android hardware rate may differ from the opened rate. Such a difference does not identify any hidden processing stage.

## Studio workflow

Open Settings or Signal Path and choose AutoEQ Studio. Start a native FLAC stream to enable route-specific saving. Choose one of three profile slots, turn on EQ, add a band, edit the numeric fields and tap Apply band. Save profile commits the slot, switch and APO data in one preferences update. Switching slots loads the saved values. Export saved writes the active slot with the effective safety trim for the current rate. The profile slot appears in Signal Path. The report excludes endpoint addresses and filenames.

The route must have a reported sink ID. Built-in and analog outputs use the Android port type. Choose slots manually for different headphones on the same jack. Other routes use type and a hash of the Android address, falling back to a port ID when the address is unavailable. Port IDs and USB addresses can change or be reused. Confirm the slot after reconnecting. A missing route returns to bypass. The renderer starts dry until route confirmation. Media3 has no native EQ.

### Measurements and targets

SONORA measurement v1 accepts UTF-8 CSV or TXT up to 512 Ki characters. Use comma, semicolon or tab separators. Decimal commas require a non-comma separator. Use an explicit Hz or kHz frequency header and dB values. Include 1 kHz within the data range. Example data for testing the parser follows.

```csv
# brand=Example
# model=Synthetic stereo
# source=Generated test data
Hz,Left dB,Right dB
20,84,85
1000,80,80
8000,76,75
20000,78,78
```

A mono file uses `Hz,dB`. Optional # key=value comments retain source, license, rig, microphone, calibration, normalization and notes in memory. The picker reads the original without altering it. Brands and Models index imports for the current sheet session. Only saved EQ profiles persist. No third-party measurements or targets ship with the app. Flat is an analytic zero dB line. Imported targets use the same schema.

Both curves subtract their respective mean channel level at 1 kHz. The plot uses 512 logarithmic points from 20 Hz through 20 kHz and interpolates dB in log frequency only between measured endpoints. The predicted curve adds the cascaded filter response to the channel average before trim. Graph and renderer share normalized coefficients from the [Audio EQ Cookbook](https://www.w3.org/TR/audio-eq-cookbook/). The reference tests allow 0.000001 dB at the center and DC/Nyquist limits. At or above Nyquist, saved bands stay in the editor but drop out of processing.

AutoEQ v1 greedily minimizes squared dB residual over overlapping samples. Each iteration considers every fourth frequency with Q of 0.7, 1.5, 3 or 6, up to ten peaking bands at ±15 dB. The default +2.5 dB aggregate boost cap above 10 kHz is a heuristic. Cap and extra headroom margin each allow 0–6 dB. Review the proposal, choose Use in editor, enable and save. Fit, seal and hearing affect perceived results.

The APO subset accepts full-line # comments, one optional nonpositive Preamp and numbered ON or OFF filters. Use PK, LSC or HSC with Q, for example `Filter 1: ON PK Fc 1000 Hz Gain -2 dB Q 1`. Other directives fail with the row number. Frequency is 20–20000 Hz, Q 0.1–16 and gain ±15 dB.

### Live comparison

A single control producer publishes a complete inactive bank. The PCM consumer blends banks over 25 ms. Hold to bypass also ramps over 25 ms with both channels on the same envelope. Filters continue processing during comparison. Dry gain estimates the RMS magnitude over equally weighted log-frequency samples after trim, capped at unity. This is an estimate of level, with no perceptual matching guarantee. Neither comparison nor saving restarts the decoder. Sustained CPU, memory, thermals and battery remain for Phase 13.
