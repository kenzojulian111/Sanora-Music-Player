# SONORA, UAPP, Neutron, Poweramp and Media3

On the Redmi Note 13 Pro 5G we tested, SONORA decoded a 24-bit/96 kHz FLAC file with libFLAC and resampled it to 48 kHz for the phone speaker. You can check where the sample rate changes in **Now Playing → Signal Path**. If you need an app to control a USB DAC directly, UAPP and Poweramp offer their own USB drivers.

## Audio paths compared

The SONORA entry reflects the v1.0 source code. The other entries describe features documented by their developers. Availability varies by version and device.

| Player or component | How audio reaches the device | Strengths and limitations |
|---|---|---|
| [SONORA v1.0](../core-audio/src/main/java/com/sonora/core/audio/NativeFlacPlaybackEngine.kt) | libFLAC → PCM buffer → AudioTrack or AAudio via Oboe. Auto mode chooses a format based on the capabilities Android reports. | Supports local FLAC libraries, CUE albums, cached lyrics and signal path diagnostics. No independent USB driver or DSD/DoP output. |
| [USB Audio Player PRO (UAPP)](https://www.extreamsd.com/index.php/products/usb-audio-player-pro) | eXtream’s USB driver can send audio directly to a DAC. A HiRes driver supports the internal audio hardware on select devices. | A good fit for external DACs and DSD. Results on the 3.5 mm jack depend on whether the internal driver supports the phone. |
| [Neutron Music Player](https://neutroncode.com/apps/player) | The Neutron HiFi engine processes audio at 32-bit or 64-bit precision and supports direct USB output. | Offers parametric EQ, crossfeed, DSD and access to music on a NAS. Enabling effects changes the samples and adds processing work. |
| [Poweramp](https://powerampapp.com/) | Output options include AAudio, Hi-Res and the USB Exclusive Driver. | Supports per-device EQ presets and DAC volume control on compatible setups. The Perfect Bit Perfect mode bypasses EQ, digital volume and effects. |
| [Media3 ExoPlayer](https://developer.android.com/media/media3/exoplayer/supported-formats) | SONORA uses this Android playback component for other formats and lets you select it for FLAC comparisons. | Format support depends on the available decoders. [SONORA’s integration](../core-audio/src/main/java/com/sonora/core/audio/Media3FallbackEngine.kt) estimates frame position from playback time and has no access to native ring buffer counters. |

**Direct PCM** means SONORA writes PCM to AudioTrack. Android still chooses the output path. The [Android 14 documentation](https://source.android.com/docs/core/audio/preferred-mixer-attr) describes the `BIT_PERFECT` mixer setting as optional and specific to USB. SONORA [checks the mixer preference and active device](../core-audio/src/main/java/com/sonora/core/audio/DirectPcmAudioOutput.kt). The Hi-Res badge on album artwork describes the source files. Verifying that samples reach the DAC unchanged requires a separate digital test.

## Performance on Redmi

We compared two playback paths inside SONORA on a Redmi Note 13 Pro 5G (2312DRA50G) running Android 16. Both played the same 24-bit/96 kHz FLAC file in the background through the same wired headset. We measured each mode three times for about 8.2 seconds per run.

| Playback path in SONORA | Median app CPU usage (% of one core) | Median memory (PSS) |
|---|---:|---:|
| libFLAC → Sinc64 → AudioTrack at 48 kHz | 35.90% | 152.3 MiB |
| Media3 ExoPlayer | 28.76% | 163.3 MiB |

Media3 had lower median CPU usage in the app process. The native path used less memory at the median. The ranges overlapped for both metrics, and CPU measurements excluded Android codec services running in separate processes. See [all six runs](qa-and-performance-report.md) for context.

The following tests used different builds on the same phone. They show **where sample rate conversion occurred**.

| Test with 24-bit/96 kHz FLAC | App output | Observation |
|---|---|---|
| AAudio prototype, shared mode | 96 kHz, I32 | Android reported 48 kHz at the output. XRun, starvation and decode error counters stayed at zero for 30 seconds. |
| AudioTrack prototype, packed 24-bit PCM | 96 kHz | AudioFlinger routed the session to a 48 kHz mixer even though Android advertised a 96 kHz profile. |
| SONORA 1.0 debug build, phone speaker | 48 kHz, Direct PCM | SONORA resampled the audio with Sinc64. The underrun, starvation and decode error counters read zero when checked. |

The [Sinc64 filter](../core-audio/src/main/cpp/resampler_64.h) uses double precision when input and output rates differ. SONORA bypasses it when the rates match. The filter’s 64-bit arithmetic tells us nothing about the DAC’s bit depth.

The [QA report](qa-and-performance-report.md) also covers launch time, UI frame timing and memory use. We have yet to run the same tests on UAPP, Neutron or Poweramp. These measurements cannot establish which player is fastest, most energy efficient or most accurate.

## How to run a longer comparison

1. Use the same phone, firmware and music library. Test 16-bit/44.1 kHz and 24-bit/96 kHz files separately on the speaker, headphone jack and USB DAC. Record each app version, starting temperature and output device.
2. Disable EQ, ReplayGain, crossfade and other effects. Match output levels. To compare SONORA’s two engines, switch **Settings → Engine routing mode** between **Auto** and **Force Media3**. Replay the same file after each change and check the active path in Signal Path.
3. Run one warm-up, then alternate configurations until each has five measured runs. Report the median and range for the delay from pressing Play to the first audible sound, CPU time over five minutes of playback, memory use (PSS) and the number of dropouts. Mark missing counters as *unavailable*.
4. For Android audio paths, match the active session ID against `dumpsys media.audio_flinger` and `dumpsys media.audio_policy`. For standalone USB drivers, check the DAC’s sample rate indicator or capture the digital output. Keep these results separate from UI animation measurements.
