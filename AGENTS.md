# Shared SONORA checkout

Multiple Codex sessions work in this checkout. Preserve concurrent changes and use the repository Gradle wrapper. For the shared Windows ARM64 debug build, run `powershell.exe -NoProfile -File ./build-sonora.ps1`. Add `-Install` for a requested device deployment. The shared APK is `app/build/outputs/apk/debug/app-debug.apk`. Report the SHA-256 printed by the script when identifying a build.

Keep feature-specific builds separate from the shared APK. Avoid stopping all Gradle daemons during concurrent work. See README.md for the build workflow.
