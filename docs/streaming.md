# SONORA — Hybrid Streaming & Pure Source-Rate Bypass Specification (v2, Engineering-Hardened)

> Design proposal. See [connected services](STREAMING_INTEGRATIONS.md) for implemented search behavior. The phase reports named below are proposed deliverables for this plan. Its numbering is independent of the [1.2 engineering phases](UPDATE_1.2_ROADMAP.md).

**Project:** SONORA  
**Application ID:** `com.sonora`  
**Target Device:** Redmi Note 13 Pro 5G (`2312DRA50G`) — Android 16 / API 36  
The [app minimum](../app/build.gradle.kts) is API 26. The proposed `AudioMixerAttributes` negotiation requires API 34 or later.

**Primary Modules:** `:core-audio`, `:app`  
**Stack:** Kotlin 2.x, Jetpack Compose (BOM 2025.x), Room 2.6+, OkHttp 5.x, Media3/ExoPlayer 1.5+, Native C++20 (`libFLAC 1.5.0`, `Oboe 1.11.2`, `libsamplerate` **excluded by policy**)  
**Scope:** Pure Source-Rate Bypass, Dual-Engine Routing, Qobuz FLAC Streaming, YouTube Music WebView Cookie Streaming, Stateless Spotify Playlist Import, Unified Source Catalog (`LOCAL`, `QOBUZ`, `YTM`).

> **Codex CLI Execution Contract (unchanged intent, stricter enforcement):**
> 1. Execute strictly **one phase per thread**. Do not start Phase N+1 in a thread that contains Phase N work.
> 2. Before writing any code, run `rg --files` and targeted `rg -n` against symbol names (`DecoderCore`, `PcmRing`, `EngineCoordinator`, `NativeFlacPlaybackEngine`, `Media3FallbackEngine`, `HardwareAudioProfiler`, `StreamNegotiator`, `AudioRouteSnapshot`). Bound all file reads with `sed -n 'START,ENDp'`; never dump files > 200 lines into context.
> 3. **Extend, do not duplicate.** If a class exists with overlapping responsibility, extend it. If you believe a duplicate is justified, write a one-paragraph justification into the phase report before creating it.
> 4. Never fabricate hardware claims. Any claim about the physical output path must carry an evidence label from §12. If you cannot measure, report `UNVERIFIED` or `APPLICATION_BYPASS_VERIFIED`.
> 5. Stop at every phase exit gate: build → unit tests → lint → update `docs/phase-N-report.md` → wait for review. Do not auto-advance phases.
> 6. If a build/test command fails for reasons unrelated to your changes (pre-existing breakage), report `BLOCKED` with the raw failure, do not "fix" unrelated code.

---

## 1. Non-Negotiable Audio & Systems Engineering Principles

### 1.1 Pure Source-Rate Bypass (Zero Upsampling)

**Rate policy — `Follow Source` (immutable invariant):**
- The output stream sample rate **must equal** the FLAC `STREAMINFO.sample_rate` for every track. No exceptions in the default path.
- The output stream bit depth **must be** the smallest PCM format that losslessly carries `STREAMINFO.bits_per_sample`:
  - `bits_per_sample == 16` → `PCM_16BIT` (container 16, valid 16)
  - `bits_per_sample == 24` → `PCM_24BIT_PACKED` on routes that expose 24-bit PCM; `PCM_32BIT` (zero-padded) only when the route/API cannot accept packed 24-bit. **Container alignment is not added precision** and must be reported honestly as `PCM_32BIT (container) / 24 valid`.
- `bits_per_sample == 32` (rare, e.g., 32-bit float FLAC) → `PCM_FLOAT` if route accepts, else down-convert is **disallowed** — report `UNSUPPORTED_SOURCE_FORMAT` rather than silently resampling.
- Channel count must equal `STREAMINFO.channels`. No up/down-mixing unless the route cannot accept the source count, and only then via passive downmix as described in §1.3.

**Hard-bypass invariant (the "unity path"):**
When **all** of the following hold:
1. EQ is bypassed (`eqEnabled == false`),
2. Software gain is unity (`softwareGainLinear == 1.0f` within `±1e-6`),
3. No crossfeed / stereo widening / bass boost / limiter is active,
4. The route accepts the exact source format (sample rate, channel count, bit depth),

then the audio path **must** be `libFLAC decoded integer samples → PcmRing → Oboe/DirectPcm write`, with **zero** arithmetic transformation on sample values. This must be verifiable: the pipeline exposes a `bypassActive: Boolean` diagnostic and the decoder writes samples with an identity memcpy path (no float conversion, no volume multiply). A unit test must assert bit-identical output between `libFLAC` output buffer and the ring buffer contents for a fixture FLAC.

**Anti-patterns that are explicitly forbidden:**
- Locking the output stream to `48 kHz` "for stability."
- Always running the EQ/resampler float chain and relying on a `1.0f` multiply for passthrough.
- Re-quantizing 24-bit → 32-bit float → 24-bit inside the DSP stage for "uniformity."
- Using `AudioTrack` with a system-resampled shared session when Oboe exclusive / DirectPcm is available.

### 1.2 Bypassing Android `AudioFlinger` `MIXER` (48 kHz)

**Route negotiation ladder (per `StreamOrigin`, per active output device):**

| Step | Mechanism | Condition | Evidence emitted |
|---|---|---|---|
| 1 | `Oboe` `SharingMode::Exclusive`, `SampleRateConversionQuality::None`, `PerformanceMode::None`, exact source rate | Route reports exclusive support for `(rate, channels, format)` | `EXCLUSIVE_ACCEPTED` |
| 2 | `Oboe` `SharingMode::Shared`, `SampleRateConversionQuality::None`, exact source rate | Exclusive rejected; shared accepts exact rate | `SHARED_NO_SRC_ACCEPTED` |
| 3 | `DirectPcm` (`AudioTrack` `PERFORMANCE_MODE_NONE` + `AudioFormat` at source rate, no `AUDIO_OUTPUT_FLAG_FAST` unless rate matches) | Oboe open fails | `DIRECT_PCM_ACCEPTED` |
| 4 | `AudioManager.getSupportedMixerAttributes(device)` + `setPreferredMixerAttributes(..., MIXER_BEHAVIOR_BIT_PERFECT)` at source rate | Android 14+, USB-C DAC route | `BIT_PERFECT_MIXER_REQUESTED` + read-back `BIT_PERFECT_MIXER_CONFIRMED` |
| 5 | System shared path at source rate (fallback) | All above rejected | `PLATFORM_MANAGED_AT_SOURCE_RATE` |
| 6 | Down-resample safety net (§1.3) | Route rejects source rate entirely | `DOWNRESAMPLED_SAFETY_NET` |

**Negotiation must be attempted at track boundaries and on route change** (headphone plug/unplug, USB DAC attach, Bluetooth SPP/A2DP connect). The result is captured as `StreamConfigSnapshot` (§2.1).

**USB-C DAC bit-perfect negotiation detail (API 34+):**
- Query `AudioManager.getSupportedMixerAttributes(device)` and filter for exact `(sampleRate, channelMask, encoding)` matching the source.
- Call `setPreferredMixerAttributes(device, targetFormat, AudioMixerAttributes.Builder(...).setBehavior(MIXER_BEHAVIOR_BIT_PERFECT).build())`.
- Immediately read back `AudioManager.getMixerAttributes(device)` and record whether the request was honored. A `bitPerfectMixerAccepted == false` must **not** be hidden — surface it in `Audio Pipeline` diagnostics and in the phase report.
- Note: on some Redmi/MIUI builds `MIXER_BEHAVIOR_BIT_PERFECT` is silently downgraded. This is expected and must be reported as `UNVERIFIED (vendor mixer downgrade)`.

### 1.3 Passive Down-Resample Safety Net (Strictly Gated)

Down-resampling is **only** permitted when **all** of:
1. `Oboe` exclusive + shared **and** `DirectPcm` all reject the source rate/channels, **and**
2. `getSupportedMixerAttributes` reports no compatible format (on USB DAC), **or** the route is `BUILT_IN` / `WIRELESS_OR_DIGITAL` and `AudioDeviceInfo.sampleRates` does not contain the source rate.

When engaged:
- Use `libsamplerate` `SRC_SINC_BEST_QUALITY` (not `Fast`), documented as a **safety net only**.
- Emit `DOWNRESAMPLED_SAFETY_NET` evidence and **suppress** the "Pure Bypass" UI badge for that track.
- Never silently engage this path — log the exact route and rejection reason to the diagnostic ring buffer.

### 1.4 Single-Owner Dual-Engine Architecture (`EngineCoordinator`)

**Engine ownership matrix (hard invariant):**

| Origin | Owner engine | Pure bypass | DSP path |
|---|---|---|---|
| `LOCAL_FLAC` | `NativeFlacPlaybackEngine` | Yes (unless EQ on) | Optional, off by default |
| `QOBUZ_FLAC` | `NativeFlacPlaybackEngine` | Yes (unless EQ on) | Optional, off by default |
| `YTM_OPUS` / `YTM_AAC` | `Media3FallbackEngine` | N/A (lossy) | `SonoraDspAudioProcessor` |
| `LOCAL_GENERIC` (mp3/aac/ogg/m4a) | `Media3FallbackEngine` | N/A | `SonoraDspAudioProcessor` |

**Generation-tokenized state machine:**
```
IDLE ──prepare()──▶ PREPARING ──ready()──▶ READY ──play()──▶ PLAYING
                                                          │
                                            pause() ◀─────┤
                                                          ▼
                                                       PAUSED
                                                          │
                                    resume() ─────────────┤
                                                          ▼
                                     stop()/seek()/routeChange() ──▶ STOPPING ──▶ IDLE
```
- Every `prepare()`, `seek()`, `stop()`, and `trackSwitch()` increments `playbackGeneration: Long` (monotonic, never reused).
- Both engines receive the target generation in their write path and **must drop** any callback whose `generation != currentGeneration`.
- A single `EngineLease` (mutex-free, atomic CAS on `AtomicReference<EngineLease?>`) ensures only one engine is in `PLAYING` at a time. `prepare()` on engine B while engine A is `PLAYING` **must** first transition A to `STOPPING` and await `onEngineStopped` (bounded 2 s timeout; on timeout, force-release native handles and log a `LEASE_VIOLATION` diagnostic).
- PCM writers (native callback, Media3 `AudioProcessor`) call `PcmRing` publish operations only; they never touch engine state directly.

**Gapless behavior:** Within the same engine and same source format, track transitions must be gapless (decoder pre-rolls next track into `PcmRing` while current track finishes its final block). Across engines or across format changes, a short controlled stop is permitted and must be reported (`TRACK_TRANSITION: STOP_AND_RESTART`).

### 1.5 Lock-Free Audio Callback Guarantee (Hardened)

Inside any audio callback (Oboe `onAudioReady`, Media3 `AudioProcessor.queueInput`, native `write` path):
- **Allowed:** atomic loads/stores, `PcmRing` lock-free push/pop (`std::atomic<size_t>` head/tail with acquire/release), bounded branch logic, `memcpy`, arithmetic.
- **Forbidden:** `malloc`/`new`/`std::string`/`std::vector` growth, `std::mutex`/`std::condition_variable`, `std::shared_ptr` copy, `LOGD`/`__android_log_print`, JNI calls that can block, file/network I/O, `System.nanoTime()` if it can syscall (use `clock_gettime(CLOCK_MONOTONIC_RAW)` cached).
- The ring is `PcmRing<1<<18>` samples (default 262,144 samples ≈ 5.94 s @ 44.1 kHz mono, ≈ 1.48 s @ 44.1 kHz stereo, ≈ 0.68 s @ 192 kHz stereo). Sizing rationale in §11.2.
- **Underrun policy:** callback returns `0` (or Media3 marks input exhausted) and increments `underrunCount`; a `PlaybackHealth` snapshot is published to a lock-free SPSC queue for the UI. Repeated underruns within a 5 s window trigger `HIGH_UNDERRUN_RISK` diagnostic and pre-buffer watermark bump.

### 1.6 Local-First Waterfall Priority

Strict resolution order, enforced by `WaterfallTrackResolver` and unit-tested:
1. **Local FLAC** (Room `local_tracks` match) — zero network, zero DRM, always tried first.
2. **Qobuz FLAC** — only if Qobuz token valid and user has a `QobuzQualityTier` locked.
3. **YouTube Music** — only if YTM cookie valid and `YtmQualityTier` resolvable.
4. **Fallback** — surface `NO_SOURCE` error to UI with per-step reasons (`local_miss`, `qobuz_unauth`, `qobuz_no_match`, `ytm_cookie_expired`, …).

Local FLAC playback must remain **100% operational** when: network is absent, Qobuz token is expired, YTM cookie is invalid, OkHttp has no DNS, airplane mode is on. A unit test must simulate each of these and assert local playback still starts.

---

## 2. Core Data Contracts & Domain Models

### 2.1 Stream & Route Diagnostics Contracts (extended)

```kotlin
enum class StreamOrigin { LOCAL_FLAC, QOBUZ_FLAC, YTM_OPUS, YTM_AAC, LOCAL_GENERIC }

enum class RouteClass { USB_DAC, WIRED_ANALOG, WIRELESS_OR_DIGITAL, BUILT_IN, UNKNOWN }

/** Which of the §1.2 negotiation ladder steps actually succeeded. */
enum class BypassEvidence {
    EXCLUSIVE_ACCEPTED,
    SHARED_NO_SRC_ACCEPTED,
    DIRECT_PCM_ACCEPTED,
    BIT_PERFECT_MIXER_REQUESTED,
    BIT_PERFECT_MIXER_CONFIRMED,
    BIT_PERFECT_MIXER_REJECTED,
    PLATFORM_MANAGED_AT_SOURCE_RATE,
    DOWNRESAMPLED_SAFETY_NET,
    UNVERIFIED
}

data class SourceAudioFormat(
    val codec: String,                 // "FLAC", "OPUS", "AAC"
    val sampleRateHz: Int,             // 44100, 48000, 96000, 192000
    val validBitsPerSample: Int,       // 16, 24, 32; 0 for lossy
    val containerBitsPerSample: Int,   // 16, 24, 32
    val channelCount: Int,             // 1, 2
    val bitrateBps: Long?,             // null for VBR FLAC until first block
    val origin: StreamOrigin,
    val totalSamples: Long? = null,    // from STREAMINFO when available
    val md5: String? = null            // STREAMINFO MD5 for integrity check
)

data class StreamConfigSnapshot(
    val sampleRateHz: Int,
    val encoding: String,              // "PCM_16BIT", "PCM_24BIT_PACKED", "PCM_32BIT", "PCM_FLOAT"
    val channelCount: Int,
    val sharingMode: String,           // "EXCLUSIVE", "SHARED", "PLATFORM_MANAGED"
    val outputApi: String,             // "OBOE_AAUDIO", "DIRECT_PCM", "MEDIA3", "BIT_PERFECT_MIXER"
    val bitPerfectMixerAccepted: Boolean?,
    val bypassEvidence: BypassEvidence,
    val underrunCountAtOpen: Long = 0
)

data class PlaybackPosition(
    val framePosition: Long,
    val sampleRateHz: Int,
    val trackId: String,
    val playbackGeneration: Long
)

/** Lock-free-published health snapshot; UI polls, never blocks audio. */
data class PlaybackHealth(
    val playbackGeneration: Long,
    val underrunCount: Long,
    val overrunCount: Long,
    val ringFillPercent: Int,          // 0..100
    val lastUnderrunEpochMs: Long?,
    val decoderState: String           // "OK", "SEEKING", "RECONNECTING", "EOF"
)
```

### 2.2 Unified Track & Account Models (extended)

```kotlin
data class UnifiedTrack(
    val id: String,                    // "local:<id>" | "qobuz:<trackId>" | "ytm:<videoId>"
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val isrc: String?,                 // critical for exact Spotify → Qobuz match
    val primaryOrigin: StreamOrigin,   // badge in UI
    val localUri: String? = null,
    val qobuzTrackId: Long? = null,
    val ytmVideoId: String? = null,
    val normalizedKey: String          // "title|primaryArtist" lowercased, diacritics stripped
)

enum class QobuzQualityTier(val formatId: Int, val label: String) {
    CD_16_44(6, "16-bit / 44.1 kHz (FLAC)"),
    HIRES_24_96(7, "24-bit / up to 96 kHz (FLAC)"),
    HIRES_24_192(27, "24-bit / up to 192 kHz (FLAC)")
}

enum class YtmQualityTier(val itag: Int, val label: String) {
    STANDARD_160(251, "~160 kbps Opus (Standard)"),
    PREMIUM_256(774, "~256 kbps Opus (Premium Audio)"),
    FALLBACK_AAC(140, "~128 kbps AAC (fallback)")
}

/** Result of WaterfallTrackResolver.resolve(); includes per-step trace for diagnostics. */
data class WaterfallResolution(
    val resolvedOrigin: StreamOrigin,
    val targetId: String,
    val steps: List<WaterfallStep>,
    val resolvedAtEpochMs: Long
)

data class WaterfallStep(
    val step: String,                  // "local", "qobuz_isrc", "qobuz_title", "ytm_atv"
    val outcome: String,               // "MATCH", "MISS", "UNAUTH", "ERROR"
    val detail: String? = null
)
```

---

## 3. Streaming Pipelines & Waterfall Resolution Architecture

### 3.1 Qobuz Direct C++ `libFLAC` Pipeline

**Authentication & token lifecycle:**
- Native email/password login form in **Account & Integrations**, calling `POST https://www.qobuz.com/api.json/0.2/user/login`.
- Persist `user_auth_token`, `user_id`, `display_name`, `subscription_tier`, `qobuzQualityFormatId` in `AccountPreferences` backed by `EncryptedSharedPreferences` (Android Keystore `AES256_GCM` master key). **Never** log the token; `AccountPreferences` must expose a `redactedSnapshot()` for diagnostics.
- Token refresh: `user_auth_token` is long-lived; on `401` from `getFileUrl`, mark `QobuzAuthState.EXPIRED`, surface re-login CTA in UI, and let waterfall fall through to YTM. Do not retry loops against a dead token.

**Stream URL resolution:**
```
GET https://www.qobuz.com/api.json/0.2/track/getFileUrl
  ?track_id=<id>&format_id=<tier.formatId>&request_ts=<unix>&request_sig=<md5>
```
- `request_sig` = `md5("trackgetFileUrlformat_id<fmt>intentstreamtrack_id<id><ts><secret>")` per Qobuz public contract.
- Response is parsed into `QobuzStreamUrl(url, formatId, sampleRateHz, bitsPerSample, durationMs)`. The URL is a short-lived CDN URL (typically `~60–120 min` TTL); cache it in memory keyed by `(trackId, formatId)` with a 50-minute soft TTL and re-resolve on `403/410`.
- **Do not** persist CDN URLs to disk; resolve fresh on cold start.

**Chunked network reader (`HttpFlacInputSource`):**

Producer-consumer design; the producer thread owns `OkHttp` `Call`, the consumer is `libFLAC`'s read callback.

- **Transport:** single `OkHttpClient` (shared, HTTP/2 enabled, connection pool 5, `readTimeout = 15 s`, `callTimeout = 0` for long streams). `Range: bytes=<offset>-` on every (re)connect.
- **Read-ahead buffer:** `ByteRing` of `4 MB` (bounded, off-heap `DirectByteBuffer` or `ByteArray` — direct buffer is preferred to avoid JNI copy on `memcpy` boundary). Low-watermark `1 MB` triggers refill; high-watermark `4 MB` blocks producer (back-pressure via `ReentrantLock` + `Condition` on the *producer* side only; consumer uses lock-free reads).
- **Pre-buffer policy:** on `prepare()` and after `seek()`, wait until `≥ 2 MB` OR `≥ 3 s` of decoded audio is available before transitioning `PREPARING → READY`. This absorbs the `24/192` CDN jitter window (~10.4 Mbps peak) on cellular.
- **Seek handling:**
  1. `seek(targetFrame)` → increment `playbackGeneration`.
  2. Cancel current `Call` via `call.cancel()`; wait for producer thread to acknowledge via `AtomicBoolean`.
  3. Flush `PcmRing` and `ByteRing`.
  4. Issue new `Range: bytes=<byteOffset>-` where `byteOffset` is estimated from `targetFrame` using the FLAC `STREAMINFO` average bitrate (`totalSamples`, `sampleRate`, `totalBytes`) — note: **FLAC is not seekable by byte offset alone for variable-bitrate streams**. Two strategies, in order:
     - **Preferred:** if the CDN response includes `Accept-Ranges: bytes` and the source has a seektable (`SEEKTABLE` metadata block), use it. Parse `SEEKTABLE` in C++ during `DecoderCore::initialize` and expose `seekByteForFrame()`.
     - **Fallback:** binary-search by fetching the first 8 KB of the file at the estimated offset, run `libFLAC` `FLAC__stream_decoder_seek_absolute` over a small local buffer until the decoder reports the target frame. This is slower (~200–600 ms on 24/192) but correct.
  5. After refill, `libFLAC` decoder is reset and primed; `EngineCoordinator` confirms `SEEK_COMPLETE`.
- **Cellular resilience / retry backoff:**
  - Retry on: `SocketTimeoutException`, `IOException` (reset), HTTP `5xx`, HTTP `429` (honor `Retry-After`).
  - Backoff: `250 ms → 500 ms → 1000 ms`, max **3** attempts, from the **last acknowledged byte offset** (the producer tracks `bytesCommitted`, not `bytesReceived` — bytes read from socket but not yet consumed by `libFLAC` are re-fetched to guarantee integrity).
  - On retry exhaustion: emit `STREAM_ERROR` to `EngineCoordinator`, which either (a) tries a lower `QobuzQualityTier` if the user allowed it (opt-in only, default off to preserve bypass), or (b) surfaces `PLAYBACK_ERROR` and stops.
  - Network handoff (WiFi → cellular): detect via `ConnectivityManager.NetworkCallback`; proactively re-open the `Range` request from `bytesCommitted` without waiting for socket timeout. This is the single biggest resilience win on the target device.
- **Integrity:** when `STREAMINFO.md5` is present and the full stream is downloaded (not possible for all streams, but for small tracks), verify MD5 at EOF; on mismatch, emit `STREAM_INTEGRITY_FAIL` and stop.

**`libFLAC` integration (`DecoderCore`):**
- `FLAC__stream_decoder_new()` → set metadata callback → set `FLAC__stream_decoder_init_stream(read_cb, seek_cb, tell_cb, length_cb, eof_cb, write_cb, error_cb, client_data)`.
- `read_cb` pulls from `ByteRing` (lock-free); `seek_cb` / `tell_cb` coordinate with the `HttpFlacInputSource` seek state machine (which is **not** lock-free — the seek path is allowed to block, because it runs on the seek worker, not the audio callback).
- `write_cb` pushes decoded `FLAC__int32` frames into `PcmRing`. **In the unity-bypass path, `write_cb` must not convert to float.** Container width is chosen at Oboe open time; the `libFLAC` channel assignment and sample width are configured to match.
- On `FLAC__STREAM_DECODER_ERROR_STATUS_LOST_SYNC` or `UNPARSEABLE_STREAM`: do **not** attempt to skip; fail the track with a diagnostic.

### 3.2 YouTube Music WebView Cookie & `InnerTube` Pipeline

**Embedded `WebView` sign-in flow:**
- Isolated `WebView` in a Compose dialog, `WebView` settings: `javaScriptEnabled = true`, `domStorageEnabled = true`, `thirdPartyCookiesEnabled = true`, `userAgentString` = a pinned Chrome-on-Android UA (do **not** spoof to desktop; `WEB_REMIX` expects mobile-compatible UA).
- Show `https://music.youtube.com`. Persistent top bar with **"Use this profile"** button.
- On click:
  1. `CookieManager.getInstance().getCookie("https://music.youtube.com")` → parse `SAPISID`, `__Secure-3PAPISID`.
  2. `CookieManager` is also queried for `https://accounts.google.com` to resolve `X-Goog-AuthUser` index. The index is inferred from `https://music.youtube.com` DOM: read `ytcfg.get('SESSION_INDEX')` via `evaluateJavascript` and capture via `addJavascriptInterface`. **Do not** hardcode `0`.
  3. Profile name/avatar: `evaluateJavascript` reading `ytcfg.get('LOGGED_IN')`, `ytcfg.get('ACCOUNT_NAME')`, and the avatar URL from the DOM. If any field is missing, persist `null` — never fabricate.
  4. Save `ytmCookieHeader`, `ytmSapisid`, `ytmAuthUserIndex`, `ytmProfileName`, `ytmProfileAvatarUrl` to `AccountPreferences` (encrypted).
  5. `WebView` state: `loadUrl("about:blank")`, `clearCache(true)`, `clearHistory()`, `CookieManager.getInstance().flush()`. Keep only the extracted material; do **not** persist cookies outside `AccountPreferences`.
- Security: `WebView` must run with `setSafeBrowsingEnabled(true)`, no file access, no universal access from file URLs, and no `addJavascriptInterface` exposed to page scripts beyond a single one-shot bridge object that is removed after extraction.

**`YtmInnerTubeClient.kt`:**
- Base: `POST https://music.youtube.com/youtubei/v1/{endpoint}?key=<WEB_REMIX_KEY>&prettyPrint=false`.
- Required headers:
  - `Authorization: SAPISIDHASH <unix_ts>_<sha1("<unix_ts> <sapisid> https://music.youtube.com")>`
  - `X-Origin: https://music.youtube.com`
  - `X-Goog-AuthUser: <index>`
  - `Origin: https://music.youtube.com`
  - `Content-Type: application/json`
  - `Cookie: <ytmCookieHeader>` (may be omitted if SAPISIDHASH is accepted; include for safety)
- `SAPISIDHASH` must be recomputed per request (timestamp is part of the hash; `unix_ts` is seconds, not millis). Clock skew > 5 min causes 401 — detect via `Date` response header and surface `CLOCK_SKEW` diagnostic.
- Client context: `clientName = "WEB_REMIX"`, `clientVersion` pinned from a constant updated with the app release, `hl`, `gl`, `user.lockedSafetyMode = false`, `user.onBehalfOfUser = <authUserIndex>`.
- **`search` endpoint:** query with `params` encoding the filter `EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D` (Songs / `ATV`) — this is the canonical "Songs only" filter. Response items are filtered to `musicShelfRenderer.contents[].musicResponsiveListItemRenderer` with `navigationEndpoint.watchEndpoint.videoId`. **Never** accept `OMV` (Official Music Video) results; verify via `overlay` or `navigationEndpoint` type. If no `ATV` result exists, return `MISS`, do **not** fall back to `OMV`.
- **`player` endpoint:** request `{videoId, playbackContext: {contentPlaybackContext: {html5Preference: "FORMAT_STREAMING"}}, ...}`. Extract `streamingData.adaptiveFormats`:
  - Prefer `itag 774` (`audio/webm; codecs="opus"`, ~256 kbps) when `ytmPremiumAudioEnabled && isPremiumAccount`.
  - Else `itag 251` (`audio/webm; codecs="opus"`, ~160 kbps).
  - Else `itag 140` (`audio/mp4; codecs="mp4a.40.2"`, ~128 kbps AAC).
  - The `player` response `playabilityStatus.status` must be `"OK"`; `"LOGIN_REQUIRED"` → `YTM_COOKIE_EXPIRED`; `"AGE_VERIFY_REQUIRED"` → `YTM_AGE_GATED`.
- **Ad avoidance note (honest framing):** Because `Media3FallbackEngine` consumes the raw audio-only adaptive URL, video ad pods embedded in the video stream are not requested. This is a property of consuming `adaptiveFormats` audio-only — it is **not** an ad-blocking claim and must not be marketed as such. Playback uninterrupted in background/screen-off is a direct consequence of using `Media3` with the extracted audio URL and a foreground `MediaSession` service.

**`SonoraDspAudioProcessor.kt` (Media3 → SONORA DSP bridge):**
- Implements `androidx.media3.common.audio.AudioProcessor` + `BaseAudioProcessor`.
- `queueInput(ByteBuffer input)` → wraps into 16-bit PCM (or float if upstream config is float) → optional EQ stage (when `eqEnabled`) → writes to `PcmRing` for diagnostics tap + forwards to downstream sink unchanged when EQ is bypassed.
- Must **not** allocate in `queueInput` after `configure()` — pre-allocate the working buffer in `configure(inputAudioFormat)`.
- Must forward `AudioProcessor.UnhandledAudioFormatException` honestly if upstream format is unsupported (e.g., > 24-bit); do not silently down-convert.
- Updates `AudioRouteSnapshot` on `onAudioSessionIdChanged` so `Audio Pipeline` UI reflects the actual Media3 session.

### 3.3 Stateless Spotify Public Playlist Importer & Local-First Waterfall

**No Spotify login required.** User pastes `https://open.spotify.com/playlist/{playlistId}?...` into **Import Spotify Playlist**.

**Metadata extraction (`SpotifyPublicPlaylistParser.kt`):**
- Fetch `https://open.spotify.com/embed/playlist/{playlistId}` (HTML, no auth). Parse:
  - `__NEXT_DATA__` JSON blob → `props.pageProps.state.data.entity` → `name`, `coverArt.sources`, `trackList` (each with `title`, `subtitle` (artists), `duration`, `uri`, `isExplicit`).
  - `isrc` is **not** present in the public embed payload. ISRC must be resolved later via MusicBrainz or Qobuz search — see waterfall. This is a known limitation: the spec must not claim ISRC is extracted from Spotify public data.
- **Fallback parser:** `https://open.spotify.com/playlist/{id}` HTML meta tags (`og:title`, `og:image`) for title/cover only; track list requires the embed endpoint. If embed endpoint is blocked (region), fail with `PLAYLIST_FETCH_BLOCKED` and a clear message.
- Persist to Room (`ImportedPlaylistEntity`, `ImportedPlaylistTrackEntity`) immediately after parse, before any resolution. The playlist is browsable offline even if all tracks are `resolvedOrigin = null`.

**`WaterfallTrackResolver.kt`:**
Called per track on play, and optionally in bulk (background) after import. Strict order:

1. **Local Room FLAC match:** query `local_tracks` by `normalizedKey == track.normalizedKey` and `abs(durationMs - local.durationMs) <= 3000`. If matched, `resolvedOrigin = LOCAL_FLAC`, `resolvedTargetId = local.id`. No network touched.
2. **Qobuz FLAC match (only if `QobuzAuthState.VALID`):**
   - a. **ISRC lookup first** (if `track.isrc != null`): `GET /track/search?query=<isrc>` → accept only exact `isrc` match.
   - b. **Title + primary artist search** within `±3000 ms` duration: `GET /track/search?query=<title> <artist>` → accept best candidate by `(title similarity >= 0.85) && (artist similarity >= 0.80) && (duration within 3000 ms)`. Similarity via normalized Levenshtein on lowercased, diacritic-stripped strings.
   - c. If ISRC was resolved from MusicBrainz during import (see below), use it directly.
3. **YouTube Music match (only if `YtmAuthState.VALID`):**
   - `InnerTube.search(query = "<title> <artist>", filter = ATV)`.
   - Accept best candidate with `(title sim >= 0.80) && (artist sim >= 0.75) && (duration within 3000 ms)`. If duration is `null` in the YTM response, accept only if title + artist similarity both `>= 0.90`.
4. **No match:** `resolvedOrigin = null`, record `NO_SOURCE` with step trace. UI shows the track greyed out with a "Resolve" retry action.

**ISRC enrichment (optional, off by default):**
During import, if the user enables **"Resolve ISRCs (MusicBrainz)"**, the importer performs a rate-limited (`1 req/s`) MusicBrainz query per track (`recording?query=recording:"<title>" AND artist:"<artist>"`) and stores the `isrc` on `ImportedPlaylistTrackEntity`. This improves Qobuz exact-match rate but is opt-in due to network cost and MusicBrainz rate limits.

**Room cache:** `(spotifyTrackKey -> resolvedOrigin + targetId + resolvedAtEpochMs)` stored on `ImportedPlaylistTrackEntity`. TTL: 7 days for `LOCAL_FLAC` (re-verify on local library change), 24 h for `QOBUZ_FLAC` (Qobuz catalog rarely changes but track IDs can), 24 h for `YTM_OPUS` (video availability churns). On TTL expiry, re-run waterfall from step 1 (local can become a match if the user imported a FLAC in the meantime).

---

## 4. Database Schema Additions (Room Migration)

**Migration policy (hard):**
- Explicit `Migration(oldVersion, newVersion)` for every version bump. `fallbackToDestructiveMigration()` is **forbidden**.
- Migration tests: use `MigrationTestHelper` with a **copy of the Phase 0 DB** (`~481` tracks / `~189` albums) checked into `app/src/androidTest/assets/phase0-db/`. Every migration must be tested against that fixture and asserted to preserve all rows.
- Follow the [backup procedure](baseline/storage.md) before device migration. Room exports schema definitions under `app/schemas/com.sonora.data.LibraryDatabase/`. Review the [v8 schema](../app/schemas/com.sonora.data.LibraryDatabase/8.json) alongside migration changes. Schema exports contain no library rows.

**Entities:**

1. **`ImportedPlaylistEntity`**
   - `playlistId: String` (PK) — Spotify playlist ID
   - `sourceUrl: String`
   - `title: String`
   - `coverUrl: String?`
   - `trackCount: Int`
   - `importedAtEpochMs: Long`
   - `lastResolutionPassAtEpochMs: Long?`

2. **`ImportedPlaylistTrackEntity`**
   - `id: Long` (PK autoGenerate)
   - `playlistId: String` (FK → `ImportedPlaylistEntity.playlistId`, `onDelete = CASCADE`, indexed)
   - `positionIndex: Int`
   - `title: String`
   - `artist: String`
   - `album: String?`
   - `durationMs: Long`
   - `isrc: String?`
   - `artworkUrl: String?`
   - `normalizedKey: String` (indexed — the waterfall lookup column)
   - `resolvedOrigin: String?` (enum name)
   - `resolvedTargetId: String?`
   - `resolvedAtEpochMs: Long?`
   - `resolutionTrace: String?` (JSON of `List<WaterfallStep>` for diagnostics; small)
   - Index: `(playlistId, positionIndex)` unique; index on `normalizedKey`.

3. **`AccountPreferences` (EncryptedSharedPreferences, not Room)**
   - Qobuz: `qobuzAuthToken`, `qobuzUserId`, `qobuzDisplayName`, `qobuzSubscriptionTier`, `qobuzQualityFormatId` (default `27`)
   - YTM: `ytmCookieHeader`, `ytmSapisid`, `ytmAuthUserIndex`, `ytmProfileName`, `ytmProfileAvatarUrl`, `ytmPremiumAudioEnabled` (default `false`)
   - Global: `lastSelectedOrigin` (for "continue from where you left"), `pureBypassBadgeVisible` (default `true`)

**Migration SQL sketch (v_old → v_old+1):**
```sql
CREATE TABLE IF NOT EXISTS imported_playlists (
  playlist_id TEXT NOT NULL PRIMARY KEY,
  source_url TEXT NOT NULL,
  title TEXT NOT NULL,
  cover_url TEXT,
  track_count INTEGER NOT NULL,
  imported_at_epoch_ms INTEGER NOT NULL,
  last_resolution_pass_at_epoch_ms INTEGER
);
CREATE TABLE IF NOT EXISTS imported_playlist_tracks (
  id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
  playlist_id TEXT NOT NULL,
  position_index INTEGER NOT NULL,
  title TEXT NOT NULL,
  artist TEXT NOT NULL,
  album TEXT,
  duration_ms INTEGER NOT NULL,
  isrc TEXT,
  artwork_url TEXT,
  normalized_key TEXT NOT NULL,
  resolved_origin TEXT,
  resolved_target_id TEXT,
  resolved_at_epoch_ms INTEGER,
  resolution_trace TEXT,
  FOREIGN KEY(playlist_id) REFERENCES imported_playlists(playlist_id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_playlist_position ON imported_playlist_tracks(playlist_id, position_index);
CREATE INDEX IF NOT EXISTS idx_normalized_key ON imported_playlist_tracks(normalized_key);
CREATE INDEX IF NOT EXISTS idx_playlist_id ON imported_playlist_tracks(playlist_id);
```

---

## 5. Threading & Concurrency Model (NEW)

**Thread inventory (explicit, bounded):**

| Thread | Owner | Priority | Responsibility |
|---|---|---|---|
| `audio-callback` (Oboe/AAudio) | Oboe | `URGENT_AUDIO` | Pop `PcmRing`, write to output. No allocations, no locks. |
| `flac-decode` | `NativeFlacPlaybackEngine` | `URGENT_AUDIO - 1` | `FLAC__stream_decoder_process_single` loop; pushes to `PcmRing`. Blocking allowed when ring full (waits on `PcmRing::waitForSpace` condition — producer side). |
| `http-producer` | `HttpFlacInputSource` | `DEFAULT + 1` | OkHttp `Call` body read → `ByteRing`. Blocks when `ByteRing` full. |
| `seek-worker` | `EngineCoordinator` | `DEFAULT` | Serialized seeks; owns `playbackGeneration` increments; coordinates cancel/reset/prime. |
| `waterfall-worker` | `WaterfallTrackResolver` | `DEFAULT - 1` | Serialized per-track resolution; bounded queue (capacity 8). |
| `diagnostics-writer` | `Audio Pipeline` | `BACKGROUND` | Drains lock-free `PlaybackHealth` queue, writes to in-memory ring + optional file. |

**`PcmRing` contract:**
- Template `PcmRing<N>` with `N` a compile-time power-of-two (`1<<18` default). Compile-time static_assert on power-of-two.
- `push(const T* src, size_t count) -> size_t written` (lock-free, producer side).
- `pop(T* dst, size_t count) -> size_t read` (lock-free, consumer side).
- `availableToRead()`, `availableToWrite()` (atomic).
- `waitForSpace(timeout)` / `waitForData(timeout)` — `std::condition_variable_any` on a `std::atomic` generation counter; **only** used by producer/decoder threads, never by the audio callback.
- `flush()` — only valid when consumer is quiescent (state machine guarantees this in `STOPPING`).
- Memory ordering: `std::memory_order_acquire` on consumer read of `tail`, `std::memory_order_release` on consumer write of `tail`; symmetric for producer/`head`.

**`EngineLease` (single-owner enforcement):**
```kotlin
class EngineLease {
    private val owner = AtomicReference<PlaybackEngine?>(null)
    fun tryAcquire(engine: PlaybackEngine): Boolean =
        owner.compareAndSet(null, engine)
    fun release(engine: PlaybackEngine): Boolean =
        owner.compareAndSet(engine, null)
}
```
`EngineCoordinator.start(engine)`:
1. Increment `playbackGeneration`.
2. If `lease.owner != null && lease.owner != engine`, call `current.stopForHandoff()` and await `onEngineStopped` (2 s timeout).
3. `lease.tryAcquire(engine)` — assert true, else throw `LeaseViolationException` (surfaced as `CRITICAL` diagnostic).
4. `engine.prepare(format, generation)` → `engine.play(generation)`.

---

## 6. Error Handling & Failure Modes (NEW)

**Error taxonomy (each maps to a UI surface + diagnostic event):**

| Code | Trigger | Recovery |
|---|---|---|
| `LOCAL_FILE_MISSING` | Room row points to deleted URI | Re-scan local library; mark track unavailable |
| `LOCAL_FLAC_CORRUPT` | `libFLAC` `UNPARSEABLE_STREAM` | Skip track, advance queue, log `STREAM_INTEGRITY_FAIL` |
| `QOBUZ_AUTH_EXPIRED` | 401 from `getFileUrl` | Mark auth expired, waterfall → YTM, show re-login CTA |
| `QOBUZ_URL_EXPIRED` | 403/410 from CDN | Re-resolve URL (once), retry from `bytesCommitted` |
| `QOBUZ_STREAM_TIMEOUT` | 3 retries exhausted | Stop track, `PLAYBACK_ERROR` with reason |
| `YTM_COOKIE_EXPIRED` | `playabilityStatus == LOGIN_REQUIRED` | Mark cookie invalid, waterfall → none, show re-login CTA |
| `YTM_AGE_GATED` | `AGE_VERIFY_REQUIRED` | Skip track, `PLAYBACK_ERROR` |
| `YTM_NO_ATV_MATCH` | Search returns only `OMV` | `NO_SOURCE` (do not fall back to `OMV`) |
| `AUDIO_ROUTE_LOST` | `AudioDeviceCallback.onAudioDevicesRemoved` for active device | Pause playback, negotiate on new default route, resume if user was playing |
| `DOWNRESAMPLE_ENGAGED` | Safety net triggered (§1.3) | Log evidence, suppress bypass badge, continue |
| `UNDERRUN_THRESHOLD` | > 5 underruns / 5 s | Bump pre-buffer watermark, log `HIGH_UNDERRUN_RISK` |
| `LEASE_VIOLATION` | Two engines attempted `PLAYING` | Force-release, log `CRITICAL`, restart track |
| `CLOCK_SKEW` | `abs(Date - localTime) > 5 min` | Warn in YTM login UI; SAPISIDHASH will fail |

**Process death / restoration:**
- `MediaSessionService` + `MediaSession` expose the active queue and position. On process death and restore, the service re-prepares the current track at the last known `framePosition` (clamped to `[0, duration]`).
- The last-known `playbackGeneration` is **not** persisted (generations are per-process, monotonic, and must not be reused across processes). Restoration starts a fresh generation.

---

## 7. Audio Focus, MediaSession, and Lifecycle (NEW)

- `AudioFocusRequest` with `AUDIOFOCUS_GAIN`, `CONTENT_TYPE_MUSIC`, `USAGE_MEDIA`, `setWillPauseWhenDucked(true)` for `TRANSIENT_CAN_DUCK` (music doesn't duck; it pauses).
- `AudioManager.AudioDeviceCallback` registered for route changes; on change, `EngineCoordinator.onRouteChanged(newDefault)` → `STOPPING` → re-negotiate §1.2 → resume if user was playing.
- `MediaSession` exposes `PlaybackState` with `STATE_PLAYING`, `STATE_PAUSED`, `STATE_BUFFERING`; `MediaMetadata` with `TITLE`, `ARTIST`, `ALBUM`, `ART_URI`, `DURATION`.
- Foreground service: `MediaSessionService` (not a bare foreground service) — required for Android 14+ background playback compliance.
- Doze / app standby: YTM and Qobuz streams hold a `WakeLock` (`PARTIAL_WAKE_LOCK`, 10-minute timeout, renewed while playing) to prevent CPU sleep during `http-producer` and `flac-decode`.

---

## 8. Security & Secrets (NEW)

- **Keystore:** `EncryptedSharedPreferences` with `MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()`. Backup rules: exclude `account_prefs` from Android Auto Backup (`data_extraction_rules.xml`).
- **Cookie handling (YTM):** after extraction, the raw cookie header is stored only in `AccountPreferences`; the `WebView` cookie jar is cleared. No `Log.d` of cookies. Any diagnostic snapshot must redact everything except the first 4 chars of `SAPISID`.
- **Qobuz token:** never logged; `AccountPreferences.redactedSnapshot()` returns `qobuzAuthToken = "****"` if non-empty.
- **Network security config:** pin `open.spotify.com`, `music.youtube.com`, `www.qobuz.com`, `*.qobuz.com` (CDN) with a backup pin. `cleartextTrafficPermitted = false`. CDN hosts may use `cleartextTrafficPermitted = false` only (all Qobuz CDN URLs are HTTPS).
- **No telemetry** outside the app's own diagnostics ring; no third-party analytics SDK is added.

---

## 9. Observability & Diagnostics (NEW)

- **In-memory ring** of last 500 diagnostic events (`DiagnosticEvent(epochMs, code, severity, detail)`), exposed via `Audio Pipeline` screen. Not persisted; cleared on process death.
- **`Audio Pipeline` screen** displays, live:
  - Source: origin, codec, sample rate, valid bits, container bits, channels, bitrate
  - Requested vs Actual `StreamConfigSnapshot`
  - `BypassEvidence` badge + `bitPerfectMixerAccepted`
  - `PlaybackHealth`: underrun count, ring fill %, decoder state
  - Active route: `AudioDeviceInfo` type, `sampleRates`, `channelMasks`, `encodings`
- **`adb shell dumpsys media.audio_flinger`** output is captured in the phase verification report; the report must state whether `AudioFlinger` reports the stream at the source rate (`Direct` or `Offload` thread) or at `48 kHz` mixer.
- **No PII** in diagnostics. Track IDs are logged; titles/artists are logged only at `DEBUG` level and stripped in release builds.

---

## 10. Testing Strategy (NEW)

**Unit tests (JVM, `:core-audio:testDebugUnitTest` + `:app:testDebugUnitTest`):**
1. `PcmRingTest`: SPSC correctness, wrap-around, `availableToRead/Write`, flush, memory ordering (run under `-Xcheck:jni` for JNI wrapper tests).
2. `StreamNegotiatorTest`: table-driven over the §1.2 ladder; each route class × each source format → expected `BypassEvidence`.
3. `EngineCoordinatorTest`: state machine transitions, generation monotonicity, lease enforcement, `LeaseViolationException` on concurrent start.
4. `WaterfallTrackResolverTest`: priority proof — local FLAC wins over Qobuz and YTM; Qobuz ISRC wins over title match; YTM `ATV` only; local works with all network/auth failures simulated.
5. `HttpFlacInputSourceTest`: chunked read, `Range` seek, retry backoff timing (virtual clock), cancellation, back-pressure.
6. `SAPISIDHASHTest`: known-vector test against a fixed `(ts, sapisid)` → expected SHA1.
7. `SpotifyPublicPlaylistParserTest`: fixture HTML → expected entity.
8. `QobuzQualityTierTest` + `QobuzApiClient` request signing (golden `request_sig`).
9. `AccountPreferencesTest`: encryption round-trip; redaction.

**Instrumented tests (`:app:androidTest`):**
1. `MigrationTestHelper`: migrate `phase0-db` fixture → latest; assert row counts and sample rows preserved.
2. `WebViewCookieExtractionTest`: load a local HTML fixture mimicking YTM, run extraction, assert `SAPISID` and `X-Goog-AuthUser` captured. (No real Google login in tests.)

**Device verification (manual, Redmi `2312DRA50G`):**
- Play a 16/44.1, 24/96, and 24/192 FLAC; capture `dumpsys media.audio_flinger` for each; assert direct/offload thread at source rate or document mixer fallback.
- Play a Qobuz 24/192 stream; simulate network loss via `adb shell svc data disable`; assert retry and resume.
- Play a YTM stream; lock screen; assert playback continues; `dumpsys media.audio_flinger` shows `Media3` session.
- Import a Spotify playlist; verify waterfall order in `resolutionTrace`.

**Lint:** `./gradlew :app:lintDebug` must be `0` errors. Warnings are triaged in the phase report (never silenced with `@SuppressLint` without justification).

---

## 11. Performance Budgets & Sizing Rationale (NEW)

### 11.1 Latency & Throughput Budgets
| Metric | Budget |
|---|---|
| `prepare()` → first audio frame (local FLAC) | ≤ 150 ms (cold), ≤ 60 ms (warm) |
| `prepare()` → first audio frame (Qobuz 24/192, ≥ 20 Mbps cellular) | ≤ 1.5 s (2 MB pre-buffer) |
| `seek()` → first audio frame (local FLAC) | ≤ 80 ms |
| `seek()` → first audio frame (Qobuz 24/192) | ≤ 1.2 s (Range + seektable prime) |
| Underrun rate during steady-state playback | ≤ 1 per 10 minutes |
| `Audio Pipeline` UI refresh | ≤ 4 Hz; never blocks audio |

### 11.2 Ring Sizing Rationale
- `PcmRing<1<<18>` = 262,144 samples. At 192 kHz stereo (`FLAC__int32`, 4 bytes/sample × 2 ch = 8 bytes/frame = 1.5 MiB for 262,144 frames): holds ~0.68 s of audio. This is the **minimum** for Oboe exclusive at 192 kHz on a mid-range SoC where AAudio callbacks can be spaced by 10–20 ms; 0.68 s absorbs scheduling jitter. At 44.1 kHz stereo: ~1.48 s.
- `ByteRing` = 4 MB. At 24/192 FLAC (~10.4 Mbps peak = 1.3 MB/s), 4 MB ≈ 3.1 s. Combined with 0.68 s `PcmRing`, total buffer ≈ 3.8 s — enough to survive a 2 s cellular handoff with the proactive reconnect (§3.1).
- **Do not** increase `PcmRing` beyond `1<<19` without re-measuring underruns; larger rings add seek latency.

### 11.3 CPU Budget
- `libFLAC` decode at 24/192 stereo: ≤ 8 % of one big core on the target device (measured via `simpleperf`; report actual in phase report, `UNVERIFIED` if not measured).
- Unity-bypass path: **zero** floating-point operations per sample. Verify via code review + unit test (no `float`/`double` in the bypass `write_cb`).

---

## 12. Verification & Status Vocabulary (unchanged, stricter)

Every phase report must classify each deliverable using exactly one of:
- `IMPLEMENTED` — code exists, compiles.
- `BUILD-VERIFIED` — `./gradlew` build succeeded in this phase.
- `UNIT-VERIFIED` — named unit test(s) pass.
- `DEVICE-VERIFIED` — manually verified on Redmi `2312DRA50G`, with `dumpsys` excerpt attached.
- `MEASUREMENT-VERIFIED` — numeric measurement recorded (e.g., underrun count, latency).
- `UNVERIFIED` — claim made but not measured (must state what is missing).
- `BLOCKED` — cannot proceed; state the exact blocker.

**Evidence label required for every audio-path claim:**
- `APPLICATION_BYPASS_VERIFIED` — application-side unity path proven by unit test + code inspection; physical DAC output not measured.
- `PLATFORM_MIXER_BYPASS_VERIFIED` — `dumpsys media.audio_flinger` shows direct/offload thread at source rate.
- `BIT_PERFECT_MIXER_VERIFIED` — `getMixerAttributes` read-back confirms `MIXER_BEHAVIOR_BIT_PERFECT`.
- `PHYSICAL_DAC_VERIFIED` — external measurement (not available in this project's scope; must not be claimed).

**Required verification commands per phase:**
```bash
./gradlew :core-audio:assembleDebug :core-audio:testDebugUnitTest \
          :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell dumpsys media.audio_flinger
adb shell dumpsys media.audio_policy
adb shell dumpsys media_session
```

---

## 13. Phased Implementation Plan (refined with explicit deliverables + gates)

### Phase 0 — Baseline Audit & Route-Aware Pure Bypass Foundation (Critical)
**Deliverables:**
1. `docs/phase-0-audit.md`: module graph, Gradle task inventory, existing class inventory (with `rg` evidence), Room DB version + row counts, backup of Phase 0 DB to `app/src/androidTest/assets/phase0-db/`.
2. Pure bypass enforcement in `NativeFlacPlaybackEngine` + `DecoderCore`: unity path proven by `UnityBypassBitIdentityTest`.
3. `StreamNegotiator` implements §1.2 ladder; `StreamNegotiatorTest` table-driven covers all route × format cells.
4. `Audio Pipeline` UI shows `SourceAudioFormat`, `StreamConfigSnapshot`, `BypassEvidence`, `PlaybackHealth`.
5. Passive down-resample safety net (§1.3) implemented and gated; `DownResampleGateTest` proves it does not engage for supported formats.

**Exit gate:** `BUILD-VERIFIED` + `UNIT-VERIFIED` (the 5 test classes above) + `DEVICE-VERIFIED` baseline playback on Redmi `2312DRA50G` with `dumpsys` excerpt attached to `docs/phase-0-report.md`.

### Phase 1 — Qobuz Native Login & Direct C++ `libFLAC` Streaming (High)
**Deliverables:**
1. Qobuz login form + `QobuzApiClient` (`user/login`, `track/getFileUrl` with correct `request_sig`, `track/search`, ISRC lookup) + `QobuzApiClientTest` (golden signatures).
2. `HttpFlacInputSource` implementing §3.1 with: 4 MB `ByteRing`, 2 MB pre-buffer, `SEEKTABLE`-aware seek with binary-search fallback, cellular retry backoff, `ConnectivityManager` proactive reconnect.
3. `HttpFlacInputSourceTest`: chunked read, Range seek, retry timing (virtual clock), cancellation, back-pressure, integrity MD5 (on a fixture).
4. Manual Quality Lock (16/44.1, 24/96, 24/192) in `Account & Integrations`; persisted in `AccountPreferences`.
5. `QOBUZ_FLAC` routed through `NativeFlacPlaybackEngine` with Pure Source-Rate Bypass; `Audio Pipeline` shows `Source: Qobuz · FLAC · 24/192` with `BypassEvidence`.

**Exit gate:** all Phase 1 tests pass; `DEVICE-VERIFIED` Qobuz 16/44.1 and 24/192 playback; `dumpsys` excerpt attached; network-loss recovery verified (`MEASUREMENT-VERIFIED` retry time).

### Phase 2 — YouTube Music WebView Cookie Login & `Media3` DSP Bridge (High)
**Deliverables:**
1. `WebView` sign-in modal with profile switching, "Use this profile" extraction (`SAPISID`, `X-Goog-AuthUser` via `ytcfg.get('SESSION_INDEX')`, profile name/avatar), cookie-jar cleanup. `WebViewCookieExtractionTest` against local HTML fixture.
2. `YtmInnerTubeClient`: `SAPISIDHASH` signing (with `SAPISIDHASHTest` golden vector), `search` with `ATV` filter, `browse`, `player` stream extraction (`itag 774/251/140` precedence). `YtmSearchAtvFilterTest` asserts `OMV` is rejected.
3. `SonoraDspAudioProcessor` bridging Media3 → `PcmRing` (diagnostics tap only; EQ optional). No allocations in `queueInput` post-`configure` (verified by code review + `StrictMode` in debug).
4. `Media3FallbackEngine` routing YTM via foreground `MediaSessionService`; `Audio Pipeline` shows `Source: YouTube Music · Opus · Media3`.
5. Profile switch flow: switching YTM profile in `Account & Integrations` clears old cookie material and requires re-extraction.

**Exit gate:** all Phase 2 tests pass; `DEVICE-VERIFIED` background/screen-off YTM playback; `dumpsys media_session` excerpt attached.

### Phase 3 — Stateless Spotify Playlist Importer, Waterfall Resolver & Unified UI (High)
**Deliverables:**
1. Room migration v_old → v_old+1; `MigrationTestHelper` against `phase0-db` fixture proves row preservation; schema JSON committed.
2. `SpotifyPublicPlaylistParser` (embed endpoint `__NEXT_DATA__` parser + meta-tag fallback); `SpotifyPublicPlaylistParserTest` with fixture HTML. **Honest limitation documented:** ISRC not available from public embed; optional MusicBrainz enrichment off by default.
3. `WaterfallTrackResolver` with strict order + `WaterfallTrackResolverTest` proving: local wins over Qobuz and YTM; Qobuz ISRC wins over title; YTM `ATV`-only; local works with network/auth failures simulated.
4. `Home`, `Library`, `Search` render unified items with `LOCAL`, `QOBUZ`, `YTM` source pill badges; greyed-out `NO_SOURCE` state with retry.
5. Import dialog with progress, per-track resolution status, and "Resolve ISRCs (MusicBrainz)" opt-in toggle.

**Exit gate:** migration tests pass; waterfall priority tests pass; `0` lint errors; `DEVICE-VERIFIED` end-to-end: import a public Spotify playlist, play first track (expect `LOCAL` if matched), then delete the local file and replay (expect `QOBUZ` or `YTM` per waterfall), attach `resolutionTrace` excerpts to `docs/phase-3-report.md`.

---

## 14. Known Limitations & Honest Non-Claims (NEW)

1. **Physical DAC bit-perfect is not measured** in this project. Claims stop at `PLATFORM_MIXER_BYPASS_VERIFIED` (application + `AudioFlinger` direct/offload thread at source rate). `PHYSICAL_DAC_VERIFIED` requires an external measurement rig and is out of scope.
2. **`MIXER_BEHAVIOR_BIT_PERFECT` may be silently downgraded by MIUI/HyperOS.** Read-back is recorded; `bitPerfectMixerAccepted == false` is reported honestly, not hidden.
3. **Spotify public data does not include ISRC.** The spec does not claim it does. ISRC comes from MusicBrainz enrichment (opt-in) or Qobuz search.
4. **YouTube Music ad-avoidance is a consequence of consuming `adaptiveFormats` audio-only**, not a guarantee of ad-free playback across all future YTM changes. `playabilityStatus` and format availability are subject to YouTube's server-side changes; a `YTM_NO_ATV_MATCH` or `LOGIN_REQUIRED` is possible at any time.
5. **Qobuz `request_sig`** is based on Qobuz's public API contract; if Qobuz changes the signing secret, login/stream calls will 401 — this is a maintenance item, not a bug in SONORA.
6. **`libFLAC` cannot seek by byte offset alone** on VBR streams without a `SEEKTABLE`. The spec's binary-search fallback is correct but slow (~200–600 ms on 24/192); this is a known trade-off, documented and measured in Phase 1.

---

## 15. Change Log vs v1

- Added §5 Threading & Concurrency Model (explicit thread inventory, `PcmRing` contract, `EngineLease`).
- Added §6 Error Handling & Failure Modes (taxonomy table, process death).
- Added §7 Audio Focus, MediaSession, Lifecycle.
- Added §8 Security & Secrets.
- Added §9 Observability & Diagnostics.
- Added §10 Testing Strategy.
- Added §11 Performance Budgets & Sizing Rationale.
- Added §14 Known Limitations & Honest Non-Claims.
- Expanded §1.2 negotiation ladder into a table with per-step evidence; clarified USB DAC bit-perfect read-back.
- Expanded §3.1 with `SEEKTABLE`-aware seek, binary-search fallback, proactive network-handoff reconnect, MD5 integrity.
- Expanded §3.2 with `ytcfg.get('SESSION_INDEX')` for `X-Goog-AuthUser`, exact `ATV` filter `params`, honest ad-avoidance framing.
- Expanded §3.3 with ISRC-resolution honesty (MusicBrainz opt-in), `resolutionTrace`, TTL policy.
- Expanded §4 with schema SQL, index plan, migration fixture requirement.
- Strengthened §12 evidence labels (`APPLICATION_BYPASS_VERIFIED`, `PLATFORM_MIXER_BYPASS_VERIFIED`, `BIT_PERFECT_MIXER_VERIFIED`, `PHYSICAL_DAC_VERIFIED`).
- Refined §13 phase exit gates to require named tests + `dumpsys` excerpts + `docs/phase-N-report.md`.

---

For current implementation evidence, start with the [documentation index](README.md).
