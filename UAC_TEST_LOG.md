# Log uji Direct USB (UAC)

Hasil berlaku untuk worktree `feat/direct-usb-uac` di commit awal `b63cb1505eaaff122744173b3d02827fe58517e2`. Lihat [audit U1](docs/UAC_U1_AUDIT.md) untuk revisi upstream, batas lisensi dan rencana routing. Tanda — berarti tidak diukur atau tidak berlaku. Tidak ada pengujian fisik pada U1.

| Iterasi (U#) | Tanggal | DAC (VID:PID) | UAC Ver | Rate / Format | Buffer / URB | Durasi Tes | XRun / Glitch | Status (PASS/FAIL) | Catatan / Next Step |
|---|---|---|---|---|---|---|---|---|---|
| U1 | 2026-12-25 | — | — | — | — | — | — | PASS | 4/4 clone terverifikasi di luar repo, studi kode dan lisensi, audit tambahan libusb v1.0.30. Perubahan hanya dokumentasi. |
| U1 | 2026-12-25 | — | — | — | — | 33 dtk | — | PASS | `:core-audio:testDebugUnitTest :core-audio:assembleDebug --rerun-tasks` berhasil. 70/70 tes JVM termasuk 9 parser dan 6 pemilihan target USB. AAR debug arm64-v8a berhasil dibangun. |
| U1 | 2026-12-25 | — | — | — | — | 87 dtk | — | FAIL | `testDebugUnitTest assembleDebug --continue` gagal di `:app:compileDebugKotlin` pada UI di HEAD. Tes JVM aplikasi dan APK debug `:app` belum tersedia. Tahan U2 untuk persetujuan dan periksa basis build. |
| U1 | 2026-12-25 | — | — | — | — | 39 dtk | — | FAIL | Pengulangan akhir `./gradlew.bat testDebugUnitTest assembleDebug` tanpa opsi tambahan kembali gagal pada `:app:compileDebugKotlin`. |
| Pra-U2 | 2026-12-25 | — | — | — | — | 17 dtk | — | FAIL | Pemeriksaan ulang baseline `b63cb15` dengan `./gradlew.bat testDebugUnitTest assembleDebug` gagal di `:app:compileDebugKotlin`. Belum ada patch atau tes U2. |

## Keputusan U1 dan persiapan U2 · 25 Desember 2026

**Dilarang menguji audio AB13X sebelum U4 memasang dan memverifikasi gain awal −40 dB serta ramp USB 10–20 ms. Lepas IEM dari telinga sebelum tes suara pertama.** Pada baseline ini, izin saja masih dapat mengaktifkan playback USB lama dengan gain 1,0. Tunda pemberian izin untuk probe sampai kedua jalur di bawah sudah diblokir dan diuji.

U1 disetujui dengan revisi. Gunakan `UsbDeviceConnection` sebagai pemilik tunggal FD dan pertahankan transport usbfs native. Tidak ada dependensi libusb. Implementasi U2 menunggu konfirmasi baseline aplikasi hijau atau commit perbaikan di `main` untuk diverifikasi. Rencana berikut belum dijalankan.

| Urutan dan file | Perubahan yang direncanakan dan kriteria lulus |
|---|---|
| 1. `NativeFlacPlaybackEngine.kt` dan `UsbPlaybackTargetTest.kt` | Selama U2–U6, satu kebijakan memblokir promosi USB di `startOutput()` dan pembuatan `UsbPcmAudioOutput` di `startDirect()`. Uji Auto, Direct PCM manual, cache dan fallback dengan izin baru maupun tersimpan, termasuk setelah Raw ditutup. Negosiasi Android tetap berjalan. |
| 2. `UsbAudioDescriptors.kt` dan `UsbAudioDescriptorParserTest.kt` | Uji setiap prefiks terpotong, panjang 0/1/berlebih, Feature Unit UAC1 5 byte, ukuran kontrol tidak valid dan `iFeature` nonnol. Uji UAC1 protokol `0x00` dengan 16/48 dan 24 packed/96 serta header UAC2 yang sah meski protokol nol. Uji Clock Source, 24-in-32, feedback IN versus capture dan header AC UAC3 protokol `0x30` tanpa AS berikutnya. Jangan menebak kemampuan AB13X dari nama produk. |
| 3. `UsbAudioRouteManager.kt` dan `:app/UsbAudioProbe.kt` | Gunakan receiver yang ada. Periksa izin, baca descriptor di luar thread UI, tutup koneksi dalam `finally` dan abaikan hasil usang saat detach. Tanpa klaim interface, perubahan alt, kontrol kelas, URB atau suara. Siapkan antarmuka pembaca speed untuk U3. Tampilkan `Unknown` jika tidak terukur, termasuk jika hanya diketahui `CONNECTINFO.slow == 0`. |
| 4. `SignalPathSheet.kt` dan `UsbAudioProbeTest.kt` | Hanya di Raw, tambah `Probe USB DAC Descriptors` dan `Copy Report`. Uji izin ditolak, detach, hasil kosong dan laporan per perangkat dengan VID:PID, produk, versi, protokol, speed, terminal, clock, kontrol, alt, format, rate dan endpoint. Tandai rate yang memerlukan RANGE. Salin hanya hasil sesi yang berlaku, tanpa nomor seri. |

Setelah patch, jalankan tes terarah, `./gradlew.bat testDebugUnitTest assembleDebug`, `git diff --check`, `git diff --name-only` dan `git status -s`. Catat hasil aktual di sini. Berhenti di U2 untuk menunggu dump descriptor fisik AB13X dan persetujuan sebelum U3.

## Catatan reproduksi U1

- Gradle Wrapper 8.13, JDK 17, SDK dari `ANDROID_HOME`, NDK 27.2.12479018, CMake 3.22.1. Build awal dilakukan di worktree bersih dan diulang setelah penulisan dokumentasi. Tidak ada perubahan konfigurasi proyek.
- Percobaan awal `./gradlew.bat testDebugUnitTest assembleDebug` kehilangan daemon Gradle. Satu percobaan ulang berhenti sebelum kompilasi karena PowerShell memecah argumen properti. Dengan argumen yang dikutip dan satu worker, kegagalan kompilasi aplikasi muncul berulang. Perintah berikut melanjutkan modul independen.

~~~powershell
./gradlew.bat testDebugUnitTest assembleDebug --continue --console=plain --no-daemon --max-workers=1 '-Pkotlin.compiler.execution.strategy=in-process'
./gradlew.bat :core-audio:testDebugUnitTest :core-audio:assembleDebug --rerun-tasks --console=plain --no-daemon --max-workers=1 '-Pkotlin.compiler.execution.strategy=in-process'
~~~

- Contoh kegagalan di `app/src/main/java/com/sonora/ui/` meliputi `lockscreen/LockscreenDisc.kt:605` (parameter `manuallyScrolling` dan `browsing`), `nowplaying/LyricsTimingControls.kt:132` (`LyricsTiming`), `nowplaying/QueueCanvas.kt:501` (`SkipButton`) dan `nowplaying/PlayerThemes.kt:97` (argumen `CoverBitmap`). `LyricsTiming.kt` dan `TransportMotion.kt` ada sebagai file lokal yang belum dilacak di checkout utama. File tersebut tidak dimasukkan ke branch audit.
- `:prototype:assembleDebug` berhasil dan `:prototype:testDebugUnitTest` berstatus `NO-SOURCE`. Hasil JVM berasal dari XML `core-audio/build/test-results/testDebugUnitTest/`. Executable tes native dikompilasi, belum dieksekusi pada perangkat. Tidak ada pemasangan APK, streaming, klaim interface atau pengukuran XRun.
- Kontrol sumber diperiksa dengan `git diff --check`, `git diff --name-only`, `git diff --cached --name-only` dan `git status --short --untracked-files=all`. Dokumen baru muncul pada status sebagai file yang belum dilacak sampai ditambahkan ke index.
