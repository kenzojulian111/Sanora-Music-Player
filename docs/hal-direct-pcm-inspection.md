# Redmi vendor Direct PCM inspection

> Historical test. Raw device logs are kept locally. See the [v1.0 results](qa-and-performance-report.md) for the current build.

## Device and collection

ADB, model `2312DRA50G`, status `device`. Original `com.sonora` force-stopped before inspection. No properties, effects, root settings or policy files changed.

Captured `dumpsys media.audio_policy` in direct-policy.txt, and `dumpsys media.audio_flinger` in direct-flinger.txt. These are inspection snapshots, not a DirectPcm playback test.

`/vendor/etc/audio_policy_configuration.xml` does not exist. Readable SKU policy was found at `/vendor/etc/audio/sku_parrot/audio_policy_configuration.xml`, saved as vendor-parrot-policy.xml. Other SKU directories exist; a file on disk alone does not prove it is the active policy. Runtime dumpsys is authoritative for the currently exposed profiles.

## Runtime profiles

Exact excerpts from audio_policy:

```text
"raw"; 0x0104 (AUDIO_OUTPUT_FLAG_FAST|AUDIO_OUTPUT_FLAG_RAW)
"mmap_no_irq_out"; 0x4001 (AUDIO_OUTPUT_FLAG_DIRECT|AUDIO_OUTPUT_FLAG_MMAP_NOIRQ)
  AUDIO_FORMAT_PCM_16_BIT; sampling rates: 48000
"hifi_playback"; 0x0000 (AUDIO_OUTPUT_FLAG_NONE)
  [dynamic format][dynamic channels][dynamic rates]
"direct_pcm"; 0x0001 (AUDIO_OUTPUT_FLAG_DIRECT)
  AUDIO_FORMAT_PCM_16_BIT
  AUDIO_FORMAT_PCM_8_24_BIT
  AUDIO_FORMAT_PCM_24_BIT_PACKED
  AUDIO_FORMAT_PCM_32_BIT
```

`direct_pcm` supports both **96000 and 192000 Hz**, including stereo, for all four listed PCM formats. 24-bit packed, 8_24 and 32-bit profiles also list 352800/384000 Hz. Full exact rate/channel lists: runtime dump lines 441 onward. This confirms advertised policy support, not successful playback or physical DAC precision.

Other DIRECT profiles: `compressed_offload` (DIRECT/COMPRESS_OFFLOAD/NON_BLOCKING/GAPLESS_OFFLOAD; dynamic encoded profiles) and `voip_rx` (DIRECT/VOIP_RX). They are distinct from the PCM profile and are not evidence of media PCM direct support. Full definitions remain in the snapshot.

## Physical routes

Exact runtime route excerpts:

```text
Mix; Sink: "Speaker"
  Sources: "primary output", "raw", "deep_buffer", "direct_pcm", "compressed_offload", "voip_rx", "mmap_no_irq_out", "haptics output"
Mix; Sink: "Wired Headset"
  Sources: "primary output", "raw", "deep_buffer", "direct_pcm", "compressed_offload", "voip_rx", "mmap_no_irq_out", "haptics output"
Mix; Sink: "Wired Headphones"
  Sources: "primary output", "raw", "deep_buffer", "direct_pcm", "compressed_offload", "voip_rx", "mmap_no_irq_out", "haptics output"
```

Thus direct_pcm is exposed for speaker and both wired routes. `hifi_playback` supports USB Device Out/USB Headset Out only in runtime policy; its name does not establish a special internal Hi-Fi path. MMAP profile is only 16/48 and cannot satisfy the current 24/96 request as advertised.

## Decision

Vendor policy advertises a plausible 24/96 Direct PCM path. The next necessary evidence is the public direct support queries and an active AudioTrack correlated with a DIRECT thread at 96 kHz. No such new AudioTrack backend test has yet been executed in this inspection. Prior AAudio Shared/MIXER observations must not be relabeled as Direct PCM results. No bit-perfect or AudioFlinger bypass claim is supported.
