# Phase 3 downsampling measurements

**HOST-VERIFIED** on Windows x64 with an Intel Core i5-10500H, Zig C++ 0.13.0, C++17 and `-O3`. **UNVERIFIED** on the Redmi. Device CPU, battery, temperature, memory, scheduling and audio latency need separate measurements.

## Processing contract

[Sinc64](../../core-audio/src/main/cpp/resampler_64.h) runs only after exact-rate attempts fail and a lower stream rate is negotiated. The [route trace](../AUDIO_ROUTING.md) supplies the reason for the fallback. Equal rates disable the filter. Zero and upward rates fail configuration. The caller keeps the integer bypass when all processing is disabled.

The filter reads left-aligned signed I32 frames and produces interleaved doubles scaled by 2⁻³¹. Peaks above unity survive for the output stage. No intermediate rounding to integer PCM, clipping or dither occurs here. Configure allocates the tables outside rendering. Sequential calls retain phase and history, including across a continuous gapless stream. Reset discards them on seek or a new independent stream. At EOF zero padding ends at `ceil(inputFrames × outputRate / inputRate)`. A temporary shortage preserves the unfinished window.

The Kaiser window uses β = 8.6 and a cutoff of 0.93 × output Nyquist. The tap count is twice `ceil(80 × inputRate / outputRate)`, capped at 32,768. Each phase has unity DC gain. Exact rational phases use the reduced ratio denominator for the input step. Tables are limited to 512 phases and 262,144 coefficients plus one endpoint row. Larger phase counts use linear interpolation. The cap bounds storage at unusual ratios. Results below cover only the listed conversions.

## Host results

The [standalone test](../../core-audio/src/main/cpp/resampler_tests.cpp) uses a stereo sine and cosine at half scale. Each level uses 1,536 output frames with 128 frames trimmed from each end. Ripple is the range of gain on 129 evenly spaced frequencies from DC through 0.87 × output Nyquist. Stopband is the largest residual gain on 129 frequencies from output through input Nyquist. Alias is residual gain from a tone at 1.2 × output Nyquist. All levels are relative to the input. A finite grid can miss peaks between samples.

| kHz | Taps / phases | Ripple dB | Stopband dB | Alias dB | Lookahead ms | Storage bytes | Median ms/s |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 96 → 48 | 320 / 1 | 0.0004027 | −93.04 | −115.29 | 1.667 | 10,328 | 16.863 |
| 96 → 44.1 | 350 / 147 | 0.0003819 | −93.15 | −116.03 | 1.823 | 420,088 | 22.293 |
| 192 → 48 | 640 / 1 | 0.0004119 | −93.01 | −114.88 | 1.667 | 20,568 | 31.699 |
| 384 → 48 | 1,280 / 1 | 0.0004138 | −93.00 | −114.79 | 1.667 | 41,048 | 111.054 |

The aligned impulse peak had zero output frame offset in every case. Residual group delay from the phase slope between 900 and 1,100 Hz was below 0.0001 output frames in magnitude. Centering still requires future input. The lookahead column measures extra frames pulled before the first output divided by source rate. Storage includes the filter object and both vector capacities at fresh configuration. Timing is median wall time over seven one-second stereo 997 Hz renders, including the test output buffer and 256-frame calls. It excludes coefficient construction and device I/O. Host load affects timing.

## Independent reference

The same tone grids and elapsed-time method ran separately with Python 3.12, NumPy 2.5.5 and Python-SoXR 0.5.0.post1 reporting libsoxr 0.1.3-11-gedbdb40. The reference uses a single batch call on normalized float64 stereo. Timing includes the Python call. The two implementations use different filter designs and buffering. Values near the numerical floor also depend on input quantization and edge trimming.

| kHz | Ripple dB | Stopband dB | Alias dB | Median ms/s |
| --- | --- | --- | --- | --- |
| 96 → 48 | 1.23 × 10⁻⁸ | −182.49 | −192.20 | 3.121 |
| 96 → 44.1 | 0.0012471 | −175.78 | −180.99 | 4.321 |
| 192 → 48 | 1.44 × 10⁻⁸ | −175.26 | −180.99 | 4.306 |
| 384 → 48 | 5.57 × 10⁻⁹ | −168.80 | −175.37 | 7.376 |

Run the C++ test from `core-audio/src/main/cpp` with `zig c++ -std=c++17 -O3 -Wall -Wextra -Werror resampler_tests.cpp -o resampler_tests.exe` and execute the resulting file. It also exercises invalid rates, stalls, fractional lengths, block boundaries, resets, overshoot and silent-channel isolation. Reproduce the independent reference in a separate Python environment with the versions above.

```python
import numpy as np, soxr, time
print(np.__version__, soxr.__version__, soxr.__libsoxr_version__)
for src, dst in [(96000, 48000), (96000, 44100), (192000, 48000), (384000, 48000)]:
    def tone(hz, n):
        phase = 2*np.pi*hz*np.arange(n)/src
        return np.rint(np.column_stack([np.cos(phase), np.sin(phase)])*2**30)/2**31
    def gain(r):
        y = soxr.resample(tone(r*dst/2, 1536*src//dst), src, dst, quality='VHQ')[128:-128]
        return 10*np.log10(8*np.mean(y*y))
    passband = [gain(r) for r in np.linspace(0,.87,129)]
    stopband = [gain(r) for r in np.linspace(1,src/dst,129)]
    x = tone(997,src)
    times = []
    for _ in range(7):
        t = time.perf_counter()
        y = soxr.resample(x,src,dst,quality='VHQ')
        times.append(1000*(time.perf_counter()-t))
    print(src,dst,np.ptp(passband),max(stopband),gain(1.2),np.median(times))
```
