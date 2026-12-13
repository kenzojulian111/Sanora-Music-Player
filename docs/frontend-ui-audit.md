# SONORA frontend UI audit

**Device:** Redmi Note 13 Pro 5G (`2312DRA50G`, ADB `18c5350e`), 1220 × 2712 logical capture, Android 16/API 36 as recorded in the existing device validation notes.  
**Audit date:** 12 December 2026.  
**Scope:** `:app` Compose UI, a live launch and hierarchy capture, source review, and requested app build/test/lint tasks.

## Result summary

The `:app:assembleDebug`, `:app:testDebugUnitTest`, and `:app:lintDebug` tasks completed with **BUILD SUCCESSFUL** (104 actionable tasks; 22 executed, 82 up to date). This establishes that the current source compiles, unit tests pass, and lint completes. It does not establish that every interactive screen passed physical-device verification.

The connected Redmi launched `com.sonora` and showed the local library, including Japanese text (`ガジュマル ～Heaven in the Rain～ -TV size-`, `ReoNa`). The captured hierarchy had no clipped glyphs in those visible rows. The main screen is inset with `safeDrawingPadding()`, and the bottom mini-player/navigation are laid out after the weighted content region. Lists in that region should therefore scroll within the remaining area; however, the final visible library rows were close to the bottom edge in the captured hierarchy, so full last-item clearance at maximum scroll remains to be checked interactively.

## Device evidence and performance

ADB actions performed: confirmed the attached device, reset `dumpsys gfxinfo com.sonora`, launched the installed app, and captured a UIAutomator hierarchy. The package reported `versionName=1.0`; this audit did not install a newly built APK before the capture. The device UI may therefore represent an earlier APK than the current working tree.

The subsequent `gfxinfo` output reported 1,933 total frames and 20 janky frames (**1.03%**), with 50th/90th/95th/99th frame percentiles of **15/27/40/250 ms**. These are device counters after app launch and an uncontrolled period; they are **not** a controlled rapid-scroll or 96 kHz playback benchmark. They cannot substantiate the requested `<5%` stress target or 60/120 Hz smoothness under load. Legacy jank was 67.72%; the modern counter is used above because legacy accounting differs on current Android.

Screenshots were not saved in the repository. The UI hierarchy was inspected from the ADB dump; it is not a visual screenshot and cannot validate artwork sharpness, gradients, clipping between pixels, animation, or color transitions.

## Source review findings

- **Insets:** `PlayerScreen` applies `safeDrawingPadding()` around the app shell. The full-screen Now Playing dialog opts into edge-to-edge with `decorFitsSystemWindows=false`; its internal inset handling needs direct device inspection. No cutout or gesture-bar overlap was established by hierarchy alone.
- **Bottom clearance:** the shell reserves separate vertical space for the mini-player and navigation after the weighted destination. Home currently uses `LazyColumn(contentPadding=PaddingValues(bottom=20.dp))`; the destination viewport also ends above those fixed shell controls. Verify the last item at the maximum scroll position on device.
- **Japanese and long text:** visible Japanese title/artist strings were present in UIAutomator with their normal text bounds and were not visibly truncated in the captured rows. This does not cover all title, album, and artist layouts or font-scale settings. Several list and card labels use one or two lines with ellipsis.
- **Numerals:** theme `labelSmall` sets `fontFeatureSettings="tnum"`. Not all timestamp styles necessarily use that typography token; the Now Playing timeline needs a direct visual jitter check during playback.
- **Artwork:** `rememberCoverBitmap` decodes off the main thread, samples large images down to a maximum dimension near 1200 px, caches by URI/FLAC picture offset, and `CoverArt` uses crop scaling with a generated fallback. Pixel-level sharpness, dominant-color behavior, and the full-bleed gradient were not verified on the attached device in this run.
- **Signal path:** `SignalPathCard` separates Source, Engine/Client Stream, and Platform/HAL data and explicitly says physical output is not measured. This presentation avoids claiming bit-perfect output. Backend switching, sheet sizing, and live audio mutual exclusion were not exercised in this frontend audit.
- **Empty states and Replay:** Home has a recent-history empty message; the library offers an Add music folder action when the library is empty and a folder section is selected. Replay's empty-state copy, SAF first-run path, range tabs, queue controls, lyrics synchronization, and image sharing were not driven end to end here.
- **Recent local edits:** at audit start, `AndroidManifest.xml`, `MainActivity.kt`, `PlayerScreen.kt`, `ReplayScreen.kt`, `ui/home/`, and `app/src/main/res/` had uncommitted working-tree changes. Those edits were preserved. The successful build above includes the working-tree state at build time; this report does not attribute or commit those edits.

## Interactive checks not completed

The following are **not verified** by this run: navigating every destination and detail screen; maximum-scroll clearance on Home/Library/Albums/Replay/Search; active Now Playing/dialog insets; rapid seek tracking; active `.lrc` line and auto-scroll after seeking; queue reorder/skip/gapless UI updates; Signal Path sheet contents while both backends are switched; album-art gradient and no-art fallback on screen; Replay time ranges and export; first-run SAF prompts; and controlled `gfxinfo` while rapidly scrolling and playing 24-bit/96 kHz audio. No defect in these interactions should be inferred from the successful compile.

## Reproduction commands

```powershell
adb devices -l
adb shell dumpsys gfxinfo com.sonora reset
adb shell monkey -p com.sonora 1
adb shell uiautomator dump /sdcard/sonora-ui.xml
adb shell cat /sdcard/sonora-ui.xml
adb shell dumpsys gfxinfo com.sonora
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain
```

## Follow-up to complete the physical audit

Install the APK built from the reviewed working tree, capture screenshots for each screen and modal, scroll each list to its final item, and execute the seek/lyrics/queue/backend/replay flows on the phone. Reset gfxinfo immediately before a repeatable scroll-and-playback sequence, record display refresh rate and the complete post-run counters, and attach the resulting screenshots/log excerpts. Update each item above with measured evidence before treating the frontend audit as complete.
