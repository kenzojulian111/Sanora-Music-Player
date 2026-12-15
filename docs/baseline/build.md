# Phase 0 build evidence

The Windows run on 14 December 2026 used the checked-in Gradle 8.13 wrapper, Temurin 17.0.21.1+2, the SDK under `tools/android-sdk`, build tools 35, NDK 27.2.12479018 and CMake 3.22.1. The Android targets use API 36, minimum 26 and arm64-v8a. The Gradle scripts pin AGP 8.13.2, Kotlin and the Compose plugin 2.3.10, Compose BOM 2025.11.01, Room 2.8.4 with KAPT, Media3 1.8.0 and WorkManager 2.12.0. There is no version catalog. The project builds the vendored libFLAC 1.5.0 and Oboe 1.11.2 sources. See the third-party notices in the repository.

## Commands and results

```powershell
$env:JAVA_HOME = "$env:TEMP/sonora-temurin17/jdk-17.0.21.1+2"
./gradlew.bat --console=plain projects tasks --all
./gradlew.bat --console=plain :core-audio:assembleDebug :core-audio:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug :prototype:assembleDebug --rerun-tasks
```

The inventory took 29 seconds. The pre-change build finished successfully in 3 minutes 3 seconds with 180 actionable tasks. The app passed 52 JVM tests and core audio passed 16. No failures, errors or skips. The instrumentation APK and the two Android native executables were compiled. Android execution remains pending. The three private test fixtures under `tools/fixtures` were `test-16-44100.flac`, `test-24-48000.flac` and `test-24-96000.flac`.

App lint reported 0 errors and 19 warnings. These included 11 GradleDependency, 3 NewerVersionAvailable and one each for OldTargetApi, AndroidGradlePluginVersion, ChromeOsAbiSupport, ExportedService and KaptUsageInsteadOfKsp. Separate build output included SDK XML skew, unused processor options, OpenJDK sharing and two prototype Kotlin warnings about a named argument and a redundant safe call. These predate the routing work.

## Frozen files

The private sibling folder `../SONORA-private-notes/baseline-1.2/` holds `v12-inventory.log`, `v12-baseline.log`, `lint-results-debug.xml`, APKs, private database copies and `SHA256SUMS.txt`. The [audit](../BASELINE_AUDIT.md) identifies the matching source and the storage checks. Only aggregate reports belong in Git.

| Artifact | Bytes | SHA-256 |
| --- | ---: | --- |
| Pre-change app-debug.apk | 35903255 | aba1323d2a9a3ac232e66e34d8ef5fd3abbebfb4c309644380d2fdb0fe79e131 |
| Pre-change app-debug-androidTest.apk | 1123101 | b6db82f8b0841b3fd95a9d05253636d69cf6dbbe72eb2b58971bf0aae79dc648 |
| Archived SONORA-v1.0.apk | 30659557 | d37065a92912c5ac056591b997a1587062813cae9e22f0913e2e440c81dc6938 |
