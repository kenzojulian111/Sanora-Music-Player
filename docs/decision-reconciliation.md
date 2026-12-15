# SONORA — Decision Reconciliation & Document Edits

15 December 2026 · Draft for SONORA 1.2 · B5 verified. Phase 13 remains on hold.

## 1. Decision matrix

| ID | Recommendation | Alternatives and trade-offs |
|---|---|---|
| B1 | A · Retain Sinc64 behind the source-rate rejection gate | A new Kaiser filter duplicates existing windowing. libsamplerate conflicts with project policy. Compare filter quality against reference vectors before replacing it. |
| B2 | B · Keep minSdk 26 and guard mixer negotiation at API 34 | Raising the minimum simplifies one path but excludes Android 8–13 from local playback. |
| B3 | A · Optional Phase 12 streaming | Removing streaming conflicts with the roadmap. A Qobuz-only scope would exclude evaluation of other supported integrations. |
| B4 | A · Nest streaming under Phase 12 | Replacing master phases loses unrelated work. Parallel numbering creates ambiguous audit references. |
| B5 | C verified → B · Current schema 7 | Version 6 is historical. Plan 7 → 8 only if 7 is still current when catalog work begins. |
| B6 | A · Personal experiments, D · Evaluate an authorized Qobuz integration for production | Retain the master provider review. Personal use does not grant provider permissions. Omit unsupported integrations from distribution. |

## 2. Evidence and decision summary

[LibraryDatabase.kt](../app/src/main/java/com/sonora/data/LibraryDatabase.kt) declares version 7 at line 73. Lines 105–112 register 5 → 6 for cached_lyrics and 6 → 7 for ReadingOverride. On 15 December a read-only SQLite check of a temporary copy of the Redmi 2312DRA50G database and WAL returned these results.

| Query | Result |
|---|---|
| PRAGMA user_version | 7 |
| PRAGMA quick_check | ok |
| SELECT count(*) FROM ReadingOverride | 0 |
| SELECT count(*) FROM cached_lyrics | 9 |

The temporary files were removed. This check establishes the installed schema. It does not exercise an upgrade. [Sinc64](../core-audio/src/main/cpp/resampler_64.h) already uses a Kaiser window with beta 8.6 and cutoff 0.93. [The app build](../app/build.gradle.kts) declares minSdk 26.

## 3. Draft edits

### 3.1 [streaming.md](streaming.md) v2.1

**Header** — Retain the module and stack inventory. Name existing Sinc64 and retain the libsamplerate exclusion.

> **Min SDK** 26. Guard AudioMixerAttributes on API 34+.
>
> **Scope** Optional implementation plan for [Phase 12](SONORA-Update-1.2-Engineering-Roadmap.md). Evaluate source-rate bypass, dual-engine routing, Qobuz FLAC, YouTube Music, Spotify playlist import and a unified LOCAL/QOBUZ/YTM catalog. Each provider must pass the master roadmap’s feasibility review.
>
> **Distribution** Personal experiments only. Exclude experimental integrations from Play Store builds. See §14 item 7.

**§1.2** — Append after the vendor downgrade note.

> Run step 4 only on API 34+ with an eligible route. On API 26–33 skip directly to step 5. Keep the vendor downgrade result unverified.

**§1.3** — Replace the libsamplerate instruction.

> Invoke existing Sinc64 only after the route rejects every source-rate path. Record the route and rejection reason, emit DOWNRESAMPLED_SAFETY_NET and suppress the Pure Bypass badge.

**§4** — Label the catalog SQL as a proposed 7 → 8 migration. Test row preservation using a sanitized v7 fixture. Keep private database snapshots out of version control. Export the schema for LibraryDatabase.

**§13** — Use “Phase 12 Sub-Roadmap” and link the master roadmap. Update headings, exit gates, fixture descriptions, report links and the closing next step together. Preserve existing filenames for historical evidence.

| Former phase | New phase | Deliverable |
|---|---|---|
| 0 | 12.0 | Baseline audit and route-aware source-rate bypass |
| 1 | 12.1 | Qobuz feasibility and authorized native FLAC playback |
| 2 | 12.2 | YouTube Music feasibility and supported Media3 integration |
| 3 | 12.3 | Supported Spotify playlist import, catalog resolution and UI |

**§14** — Assign item 6 VBR seeking measurements to 12.1. Treat timing estimates as unverified until measured. Add item 7.

> Experimental builds remain subject to provider review. Document authorized capabilities separately for login, search, import and playback. Exclude unapproved paths from public builds and make no partnership claims.

**§15** — Rename to “Change Log”. Insert “v2.1 — Decision reconciliation” above “v2 — Initial streaming specification”. Record the Sinc64 gate, API 34 guard, minSdk 26, Phase 12 cross-reference, subphase numbering, proposed migration and distribution restrictions.

### 3.2 [Blueprint](sonora-blueprint.md) §6

> Use one catalog and one playback session. Local FLAC playback works independently of network and account state. Connected services are optional Phase 12 experiments subject to provider review and distribution limits. Video remains outside scope. Listeners choose whether to fetch lyrics.

### 3.3 [Engineering roadmap](SONORA-Update-1.2-Engineering-Roadmap.md) Phase 12

> The master roadmap governs feasibility and release decisions. [Streaming](streaming.md) describes implementation phases 12.0–12.3. Keep experimental integrations out of Play Store builds and review §14 item 7 before distribution.

### 3.4 [Session integration](app-session-integration.md)

> Room 6 introduced cached_lyrics keyed by (trackId, providerId), with the raw payload, Romaji JSON and cache timestamp. Migration 6 → 7 added ReadingOverride keyed by (trackId, token) with a kana reading. The current schema is 7.

### 3.5 [Baseline audit](BASELINE_AUDIT.md)

Append after the original snapshot results.

> The archived 5 → 6 checks predate the 6 → 7 reading override migration. The [15 December audit](phase-0-audit.md) reports schema 7 on Redmi. See the [verification record](decision-reconciliation.md) for the independent SQLite check.

## 4. Edit checklist

| Document | Proposed edits | Status |
|---|---|---|
| streaming.md | Header, §§1.2, 1.3, 4, 13, 14, 15 | Draft ready |
| sonora-blueprint.md | §6 scope | Draft ready |
| Engineering roadmap | Phase 12 scope and distribution | Draft ready |
| app-session-integration.md | Room history | B5 verified |
| BASELINE_AUDIT.md | Historical snapshot note | B5 verified |

## 5. Related records

In [phase-0-audit.md](phase-0-audit.md), retain version 7 and the zero reading override count. Add migration history and mark the SDK and resampler conflicts as historical after applying the edits. In [CHANGELOG_1.2.md](CHANGELOG_1.2.md), record the reconciliation once applied. Leave the v1 architecture documents, known limitations and audio routing unchanged.

## 6. Execution order

1. Completed B5 against source and a device snapshot.
2. Apply the two schema notes without rewriting earlier test results.
3. Apply the streaming, blueprint and roadmap edits together.
4. Recheck phase references and links, then update the audit and changelog.
5. Keep release qualification separate from this documentation pass.

## 7. Conflict register and document index

| # | Finding | Disposition |
|---|---|---|
| 1 | Room 6 vs 7 | B5 verified above |
| 2 | 159 vs 156 albums | Compare snapshot dates and album grouping before reconciling counts |
| 3 | 86 vs 111 JVM and 20 instrumentation tests | Keep versioned results separate |
| 4 | SDK 26 vs 34 | B2 |
| 5 | UI complete vs missed p95 target | Track implementation and performance separately |
| 6 | Resampler policy | B1 |
| 7 | Streaming scope | B3 |
| 8 | Phase numbering | B4 |
| 9 | Provider permissions | B6, authorization remains open |
| 10 | 32-bit FLAC | Specify integer source PCM and distinguish float output |
| 11 | Prebuffer threshold | Specify the longer audio duration of 2 MB and 3 seconds |
| 12 | EncryptedSharedPreferences | Review storage migration and compatibility |
| 13 | Thread priority | Verify effective priority and avoid subtracting one from urgent audio |
| 14 | CDN pinning | Review API host boundaries and certificate rotation |
| 15 | Qobuz tier | Use confirmed subscription capabilities |
| 16 | Premium flag | Specify an authorized entitlement source |
| 17 | normalizedKey | Define featured artist, edition and article handling |
| 18 | resolutionTrace | Bound entries and serialized size |
| 19 | Spotify import | Handle unavailable sources and rate limits |
| 20 | Playback status | Fail safely for unknown responses |
| 21 | Ring flush | Verify consumer quiescence before seek flush |
| 22 | Generation ownership | Assign one owner and document worker responsibilities |
| 23 | Session service | [PlaybackService](../app/src/main/java/com/sonora/playback/PlaybackService.kt) already extends MediaSessionService |

| Area | Reference documents |
|---|---|
| Audio contracts | AUDIO_ROUTING.md, AUDIO_INTEGRITY.md, AUDIO_PIPELINE.md, DSP_AND_EQ.md, PCM_DATA_CONTRACT.md |
| Library and runtime | library-and-gapless-engine.md, app-session-integration.md, KNOWN_LIMITATIONS.md |
| Audit history | BASELINE_AUDIT.md, phase-0-audit.md, CHANGELOG_1.2.md |
| Historical architecture and QA | ARCHITECTURE.md, core-audio-architecture.md, qa-and-performance-report.md, engine-comparison.md |
| UI | frontend-roadmap.md, frontend-ui-audit.md, sonora-blueprint.md, SONORA-Motion-Design-Specification.md |
| Device evidence | hal-direct-pcm-inspection.md, direct-pcm-validation.md, redmi-audio-validation.md, core-engine-completion.md |
| Earlier research | native-audio-investigation.md, native-prototype-validation.md |
| Planning | SONORA-Update-1.2-Engineering-Roadmap.md, streaming.md, decision-reconciliation.md |
