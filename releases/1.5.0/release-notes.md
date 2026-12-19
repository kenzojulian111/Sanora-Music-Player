# SONORA 1.5.0

Major update | versionCode 10

## New

- **Offline shuffle:** choose Random or By Genre for local queues. Genre names are normalized; tracks without a usable genre fall back to artist, then album grouping.
- **YouTube Music downloads:** save the original compressed OPUS/WebM or AAC/M4A stream for offline listening without decoding or re-encoding. Choose internal `Music/SONORA` storage or an SD card folder through Android's folder picker. Downloads run in the background and add track metadata and cover art to SONORA's library.
- **Video layout:** play available YouTube Music videos with an isolated Media3 video player. SONORA pauses its audio session on entry and hands the current position back when leaving Video. The Video layout is unavailable when the track has no video stream.
- **Audio pipeline clarity:** Auto, Oboe and Direct PCM settings now explain their intended use, and the Signal Path panel reports the backend resolved by Auto.

## Player and library polish

- Refined the shared blurred-artwork player backdrop, liquid-glass controls, floating dock and player transitions.
- Improved Poster layout spacing, lyric focus/blur, word-synced karaoke highlighting and Lyrics/Queue control auto-hide.
- Added media-session and foreground-notification handling for lockscreen and notification-shade controls.
- Hardened lyrics parsing to preserve Enhanced LRC and TTML word timestamps. Line-synced lyrics keep a clean line highlight instead of simulating word timing.

## Downloads

- `SONORA-1.5.0-ARM64.apk` - 64-bit ARM Android phones and DAPs.
- `SONORA-1.5.0-Universal.apk` - ARM64, ARM32, x86 and x86_64.
- `SHA256SUMS.txt` - checksums for both APKs.

Both APKs are signed with the SONORA release key. They can update an existing installation signed with the same key. Updating a debug-signed installation requires removing that debug build first; Android does not allow an in-place update across signing keys.

## Notes

- Video playback and YTM downloads depend on the stream availability and account access provided for each YouTube Music item.
- Offline YTM files keep the source codec and are played as local media; the app does not label them as lossless.
- Minimum supported Android version: Android 8.0 (API 26).
