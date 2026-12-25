# Log uji Direct USB (UAC)

Hasil berlaku untuk worktree `feat/direct-usb-uac` di commit awal `b63cb1505eaaff122744173b3d02827fe58517e2`. Lihat [audit U1](docs/UAC_U1_AUDIT.md) untuk revisi upstream, batas lisensi dan rencana routing. Tanda — berarti tidak diukur atau tidak berlaku. Tidak ada pengujian fisik pada U1.

| Iterasi (U#) | Tanggal | DAC (VID:PID) | UAC Ver | Rate / Format | Buffer / URB | Durasi Tes | XRun / Glitch | Status (PASS/FAIL) | Catatan / Next Step |
|---|---|---|---|---|---|---|---|---|---|
| U1 | 2026-12-25 | — | — | — | — | — | — | PASS | 4/4 clone terverifikasi di luar repo, studi kode dan lisensi, audit tambahan libusb v1.0.30. Perubahan hanya dokumentasi. |
| U1 | 2026-12-25 | — | — | — | — | 33 dtk | — | PASS | `:core-audio:testDebugUnitTest :core-audio:assembleDebug --rerun-tasks` berhasil. 70/70 tes JVM termasuk 9 parser dan 6 pemilihan target USB. AAR debug arm64-v8a berhasil dibangun. |
| U1 | 2026-12-25 | — | — | — | — | 87 dtk | — | FAIL | `testDebugUnitTest assembleDebug --continue` gagal di `:app:compileDebugKotlin` pada UI di HEAD. Tes JVM aplikasi dan APK debug `:app` belum tersedia. Tahan U2 untuk persetujuan dan periksa basis build. |
| U1 | 2026-12-25 | — | — | — | — | 39 dtk | — | FAIL | Pengulangan akhir `./gradlew.bat testDebugUnitTest assembleDebug` tanpa opsi tambahan kembali gagal pada `:app:compileDebugKotlin`. |
| Pra-U2 | 2026-12-25 | — | — | — | — | 17 dtk | — | FAIL | Pemeriksaan ulang baseline `b63cb15` dengan `./gradlew.bat testDebugUnitTest assembleDebug` gagal di `:app:compileDebugKotlin`. Belum ada patch atau tes U2. |
| U2 | 2026-12-25 | — | — | — | — | 4 / 47 dtk | — | PASS | `:app:compileDebugKotlin` berhasil di main lokal dan di worktree UAC setelah rebase. |
| U2 | 2026-12-25 | Sintetis / mock | 1, 2, 3 | 16/48, 24 packed/96, 24-in-32, PCM32 | — | 8 dtk | — | PASS | 38/38 tes USB terarah. Angka format dan rate berasal dari data uji, belum diverifikasi pada AB13X. |
| U2 | 2026-12-25 | — | — | — | — | 32 dtk | — | PASS | `./gradlew.bat testDebugUnitTest assembleDebug` lulus. 337/337 tes JVM, APK debug arm64-v8a terverifikasi. |
| U2 | 2026-12-25 | — | — | — | — | 9 dtk | — | PASS | APK probe dengan opsi `-PisolatedQa=true` dibangun terpisah. Verifikasi tanda tangan dan ID paket lulus. |
| U2 | 2026-12-25 | — | — | — | — | — | — | PASS | Instalasi melalui ADB nirkabel pada 2312DRA50G dan pembukaan `com.sonora.streamingqa` berhasil. SHA-256 APK terpasang cocok dengan artefak probe. `com.sonora` tetap terpasang terpisah. Belum ada uji audio. Gate U2 menunggu dump AB13X. |

## Keputusan U1 dan persiapan U2 · 25 Desember 2026

**Dilarang menguji audio AB13X sebelum U4 memasang dan memverifikasi gain awal −40 dB serta ramp USB 10–20 ms. Lepas IEM dari telinga sebelum tes suara pertama.** Gunakan APK U2 untuk probe tanpa suara. Pada build sebelum patch U2, izin USB saja masih dapat mengaktifkan transport lama dengan gain 1,0.

U1 disetujui dengan revisi. Gunakan `UsbDeviceConnection` sebagai pemilik tunggal FD dan pertahankan transport usbfs native. Tidak ada dependensi libusb. Berikut rencana yang disetujui untuk U2.

| Urutan dan file | Perubahan yang direncanakan dan kriteria lulus |
|---|---|
| 1. `NativeFlacPlaybackEngine.kt` dan `UsbPlaybackTargetTest.kt` | Selama U2–U6, satu kebijakan memblokir promosi USB di `startOutput()` dan pembuatan `UsbPcmAudioOutput` di `startDirect()`. Uji Auto, Direct PCM manual, cache dan fallback dengan izin baru maupun tersimpan, termasuk setelah Raw ditutup. Negosiasi Android tetap berjalan. |
| 2. `UsbAudioDescriptors.kt` dan `UsbAudioDescriptorParserTest.kt` | Uji setiap prefiks terpotong, panjang 0/1/berlebih, Feature Unit UAC1 5 byte, ukuran kontrol tidak valid dan `iFeature` nonnol. Uji UAC1 protokol `0x00` dengan 16/48 dan 24 packed/96 serta header UAC2 yang sah meski protokol nol. Uji Clock Source, 24-in-32, feedback IN versus capture dan header AC UAC3 protokol `0x30` tanpa AS berikutnya. Jangan menebak kemampuan AB13X dari nama produk. |
| 3. `UsbAudioRouteManager.kt` dan `:app/UsbAudioProbe.kt` | Gunakan receiver yang ada. Periksa izin, baca descriptor di luar thread UI, tutup koneksi dalam `finally` dan abaikan hasil usang saat detach. Tanpa klaim interface, perubahan alt, kontrol kelas, URB atau suara. Siapkan antarmuka pembaca speed untuk U3. Tampilkan `Unknown` jika tidak terukur, termasuk jika hanya diketahui `CONNECTINFO.slow == 0`. |
| 4. `SignalPathSheet.kt` dan `UsbAudioProbeTest.kt` | Hanya di Raw, tambah `Probe USB DAC Descriptors` dan `Copy Report`. Uji izin ditolak, detach, hasil kosong dan laporan per perangkat dengan VID:PID, produk, versi, protokol, speed, terminal, clock, kontrol, alt, format, rate dan endpoint. Tandai rate yang memerlukan RANGE. Salin hanya hasil sesi yang berlaku, tanpa nomor seri. |

## Hasil U2 dan batas pengujian · 25 Desember 2026

- Checkpoint lokal terpisah `checkpoint/uac-baseline-20261225` di `7395296f359ee68b3c7783178dd9b11f5758df89` merekam source aplikasi, pengujian, konfigurasi, skema dan atribusi terkait. Commit dokumentasi U1 menjadi `7e45f56102568ccaf8c28d29f75efc6b01a46219` sesudah rebase. Branch dan index utama tetap di tempatnya. Gunakan commit dokumentasi tersebut sebagai dasar perbandingan patch U2.
- FLAC hanya menegosiasikan output Android. `startDirect()` hanya membuat `DirectPcmAudioOutput`. Checkpoint juga memiliki jalur DoP dengan gain 1,0 di `DsdPlaybackEngine.kt`. Blokir eksplisit berlaku sebelum membuka sumber DoP serta di awal `UsbPcmAudioOutput.start()` sebelum klaim. Penutupan panel dan izin yang masih aktif tidak membuka blokir. Belum ada proteksi gain atau ramp U4.
- Probe membaca `rawDescriptors` di luar thread UI dan menutup koneksi sebelum parsing. Hasil untuk perangkat yang sudah lepas tidak dapat disalin. `UsbDescriptorReport.kt` memisahkan hasil decode dan hex, menghilangkan descriptor STRING serta tidak mencantumkan serial. Kecepatan tetap `Unknown` dan rate yang memerlukan RANGE belum diukur. Tanpa klaim interface, pengaturan clock, URB atau nada uji.
- XML hasil Gradle melaporkan 81 tes `:core-audio` dan 256 tes `:app` tanpa gagal atau terlewat. `:prototype:testDebugUnitTest` berstatus NO-SOURCE. Di dalam total tersebut terdapat 17 tes parser, 9 tes target, 8 tes probe dan 4 tes laporan. Mock mencakup izin lama, penolakan, retry, respons terlambat, timeout, pencabutan saat membaca, pengembalian ID yang sama, penutupan koneksi dan unregister receiver. Tes JVM ini tidak menggunakan perangkat USB fisik.
- Build awal lulus 335 tes dalam 53 detik. Setelah memperketat panjang Clock Source UAC3 menjadi 12 byte dan menambahkan dua tes lifecycle, pengujian terarah dan build lengkap diulang. Peringatan build mencakup dukungan compile SDK 37 pada AGP, tata letak URB GNU di `usb_iso_out.h` dan simbol `libsonora_native.so` yang tidak di-strip. Tidak ada perubahan C++, internal Oboe/AudioTrack, switcher, dependency atau vendor di patch U2.
- Pemeriksaan perubahan memakai `git diff --check`, `git diff --name-only`, `git diff --cached --name-only` dan `git status -s`, termasuk empat file Kotlin baru. Artefak debug berada di folder build yang diabaikan Git.

### Gate U2 · menunggu dump AB13X

1. Gunakan `app/build/outputs/apk/uac-u2/SONORA-U2-probe.apk` di worktree UAC. Paket `com.sonora.streamingqa`, label SONORA, arm64-v8a, SHA-256 `5F3F1F958022CFEA207906457C7E562D7AA06A714F588F6532BB39D604D28C29`. APK terpisah ini dibuat dengan `./gradlew.bat :app:assembleDebug -PisolatedQa=true` dan disalin sebelum build standar.
2. Hentikan playback. Hubungkan AB13X, buka Settings → Audio Engine → Device audio capabilities → Audio Pipeline → Raw. Tekan **Probe USB DAC Descriptors**, izinkan akses, lalu **Copy Report**. Pratinjau dipersingkat, salinan memuat laporan lengkap. Jangan tekan Play.
3. Tempel laporan untuk memeriksa VID:PID, versi, protokol, format, rate dan endpoint fisik. Jika gagal, catat pesan yang muncul. Tunggu persetujuan sebelum U3.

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
