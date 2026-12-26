# Third-party notices

## Android UI

SONORA adapted the following components on 13 December 2026 for its local playback session, library and Compose UI. Their upstream sources include the [GNU General Public License v3.0](docs/licenses/GPL-3.0.txt).

| Upstream and revision | Adapted components |
|---|---|
| [BitChord](https://github.com/kenzojulian111/BitChord/tree/d2dfa4410246d551cf3c9c9327df28cc52039b3b) | Glass navigation, selection pill, mini-player gestures, player sheet motion, compact track overlay, Home shelves and lyric rendering. |
| [Mochy Music](https://github.com/realidkroo/Mochy-Music/tree/52c102646089e7ccbbbf7193ec00f6d73bd9a4a8) | Artwork palette, player background, sheet and slider motion, lyric stagger, line layout and interlude dots. |

The interruptible player transition also takes inspiration from [BitChord 1.11.1](https://github.com/kushagrasinghx/BitChord/tree/7fea3d11b6e76d142ff78ce36fd24034c820cac0) and [ReChord 1.31.0](https://github.com/dabestakoh/ReChord/tree/91f00c5f950a4d9b1def03ad6121c3ea7ff348b3) for drag tracking, spring release and artwork alignment.

## Service identification marks

The Qobuz and YouTube Music marks in Connected Services are trademarks of their respective owners and are used only to identify those services. They are not part of, or relicensed under, SONORA's GPL-3.0 code. The Qobuz mark is sourced from Qobuz's public favicon SVG; the YouTube Music 2024 mark is converted from the SVG at [Wikimedia Commons](https://commons.wikimedia.org/wiki/File:YouTube_Music_icon_2024.svg).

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
