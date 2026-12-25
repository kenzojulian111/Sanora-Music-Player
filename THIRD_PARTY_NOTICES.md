# Third-party notices

## Android UI

SONORA adapted the following components on 13 December 2026 for its local playback session, library and Compose UI. Their upstream sources include the [GNU General Public License v3.0](docs/licenses/GPL-3.0.txt).

| Upstream and revision | Adapted components |
|---|---|
| [BitChord](https://github.com/kenzojulian111/BitChord/tree/d2dfa4410246d551cf3c9c9327df28cc52039b3b) | Glass navigation, selection pill, mini-player gestures, player sheet motion, compact track overlay, Home shelves and lyric rendering. |
| [Mochy Music](https://github.com/realidkroo/Mochy-Music/tree/52c102646089e7ccbbbf7193ec00f6d73bd9a4a8) | Artwork palette, player background, sheet and slider motion, lyric stagger, line layout and interlude dots. |

The interruptible player transition also takes inspiration from [BitChord 1.11.1](https://github.com/kushagrasinghx/BitChord/tree/7fea3d11b6e76d142ff78ce36fd24034c820cac0) and [ReChord 1.31.0](https://github.com/dabestakoh/ReChord/tree/91f00c5f950a4d9b1def03ad6121c3ea7ff348b3) for drag tracking, spring release and artwork alignment.

[Kyant0/backdrop](https://github.com/Kyant0/backdrop) v2.0.0, Copyright 2025 Kyant0, [Apache License 2.0](core-audio/src/main/cpp/vendor/oboe-1.11.2/LICENSE). The Android sources in `ui/components/backdrop` combine platform declarations, use a local package and add resolution scaling.

## Selection motion

`GlassPillMotion.kt` includes motion from `LiquidGlassAnimatedNavBar` and `LiquidGlassLensMotion` in [liquid_glass_easy](https://pub.dev/packages/liquid_glass_easy/versions/4.3.4) 4.3.4, MIT License.

Copyright (c) 2025 Ahmed Gamil

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.

## Audio and fonts

- [libFLAC](core-audio/src/main/cpp/vendor/flac-1.5.0/COPYING.Xiph)
- [Oboe](core-audio/src/main/cpp/vendor/oboe-1.11.2/LICENSE)
- [Plus Jakarta Sans](app/src/main/assets/licenses/plus-jakarta-sans-ofl.txt)
- [Roboto](app/src/main/assets/licenses/roboto-ofl.txt)

## Direct USB source import (U3)

On 25 December 2026 SONORA imported four files from [MagosVox/libuac](https://github.com/MagosVox/libuac/tree/71d82fd14a1a93d28b0807c5744dfe901df9cf21) at `71d82fd14a1a93d28b0807c5744dfe901df9cf21`. Copyright (C) 2026 MagosVox. The [complete sources](core-audio/third_party/MagosVox-libuac/native/src) for `packet_sizer.h`, `packet_sizer.cpp`, `feedback.h` and `feedback.cpp` include added attribution and license comments. The standalone native tests use both modules. Starting in U4, `libsonora_native.so` also links the packet sizer for the isolated USB test tone. U7 uses this packet sizer in DirectUsbSink and in the native FLAC integration tests. From U10, `libsonora_native.so` also links `feedback.cpp` for explicit UAC1 feedback. SONORA implements usbfs submission, cancellation, validation and session control separately.

The imported files retain their [MPL-2.0 license](core-audio/third_party/MagosVox-libuac/LICENSE) and [upstream NOTICE](core-audio/third_party/MagosVox-libuac/NOTICE). As part of the combined work, they are also available under [GPL-3.0](LICENSE) under MPL section 3.3. See [UPSTREAM.md](core-audio/third_party/MagosVox-libuac/UPSTREAM.md) for the file list, changes and test instructions. All other USB projects below remain references only.

## Direct USB research references (U1)

Reviewed on 25 December 2026. These entries record source studies only. No files from these revisions were incorporated, adapted or linked in U1. The licenses below cover the reviewed project code. Bundled third-party materials may have separate terms.

| Source | Revision | License | Subject |
|---|---|---|---|
| [MagosVox/libuac](https://github.com/MagosVox/libuac/tree/71d82fd14a1a93d28b0807c5744dfe901df9cf21) | 71d82fd14a1a93d28b0807c5744dfe901df9cf21 | MPL-2.0 | Packet sizing, clock controls and asynchronous feedback |
| [ostrichbat2k/libusbdac](https://github.com/ostrichbat2k/libusbdac/tree/2c1adebf8e7baa3760ebbfa6d3d449bfad1b1187) | 2c1adebf8e7baa3760ebbfa6d3d449bfad1b1187 | GPL-3.0-or-later | UAC descriptor parsing and Media3 fallback |
| [johnneerdael/usbdac](https://github.com/johnneerdael/usbdac/tree/f80af2701ef7bf253eddd18a77142ff9aad7d90c) | f80af2701ef7bf253eddd18a77142ff9aad7d90c | GPL-3.0-only | Android interface ownership, clock validation and volume safety |
| [nExtCamera/libuac](https://github.com/nExtCamera/libuac/tree/17a6ba0a09309a6890ec338826de43a256f89813) | 17a6ba0a09309a6890ec338826de43a256f89813 | Apache-2.0 | File descriptor wrapping and capture lifecycle |
| [libusb/libusb](https://github.com/libusb/libusb/tree/87a55632db62c9bdc58cd31d3ccfa673f1bb017f) | 87a55632db62c9bdc58cd31d3ccfa673f1bb017f | LGPL-2.1-or-later | Evaluated and excluded in favor of Android UsbDeviceConnection and native usbfs |

MagosVox includes an MPL notice and separate Gradle wrapper attribution. The usbdac NOTICE records the Flick-derived code and its original MIT notice. The [U1 audit](docs/UAC_U1_AUDIT.md) records license conditions, exclusions and the approved scope for U3.
