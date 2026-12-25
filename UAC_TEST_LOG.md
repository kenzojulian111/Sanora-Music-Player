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
| U2 | 2026-12-25 | — | — | — | — | — | — | PASS | Instalasi melalui ADB nirkabel pada 2312DRA50G dan pembukaan `com.sonora.streamingqa` berhasil. SHA-256 APK terpasang cocok dengan artefak probe. `com.sonora` tetap terpasang terpisah. Belum ada uji audio. |
| U2 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | 48 kHz / S16LE stereo | — | — | — | PASS | Dump fisik 236 byte diterima dan diperiksa. Adaptive, tanpa feedback. Pemilik menyetujui U3. |
| U3 | 2026-12-25 | Sintetis | — | Paket FS/HS dan feedback | — | — | — | PASS | `sonora_uac_tests` lulus di Windows x64 dan Android arm64-v8a pada 2312DRA50G. Tidak membuka perangkat USB. |
| U3 | 2026-12-25 | Fixture AB13X dan simulasi | 1.0, 2.0, 3.0 | Descriptor, kontrol IN, siklus FD | — | 51 dtk | — | PASS | `./gradlew.bat testDebugUnitTest assembleDebug` lulus 365/365 tes JVM. Pembacaan kontrol dan 20 siklus pada tahap ini memakai simulasi. |
| U3 | 2026-12-25 | — | — | — | — | 20 dtk build | — | PASS | QA terisolasi arm64-v8a berhasil dibuat dan dipasang melalui ADB nirkabel. SHA-256 terpasang cocok. Uji fisik 20 siklus belum dijalankan. |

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

### Gate U2 · dump AB13X diterima

1. Gunakan `app/build/outputs/apk/uac-u2/SONORA-U2-probe.apk` di worktree UAC. Paket `com.sonora.streamingqa`, label SONORA, arm64-v8a, SHA-256 `5F3F1F958022CFEA207906457C7E562D7AA06A714F588F6532BB39D604D28C29`. APK terpisah ini dibuat dengan `./gradlew.bat :app:assembleDebug -PisolatedQa=true` dan disalin sebelum build standar.
2. Hentikan playback. Hubungkan AB13X, buka Settings → Audio Engine → Device audio capabilities → Audio Pipeline → Raw. Tekan **Probe USB DAC Descriptors**, izinkan akses, lalu **Copy Report**. Pratinjau dipersingkat, salinan memuat laporan lengkap. Jangan tekan Play.
3. Hasil pengguna tersimpan sebagai [fixture mentah 236 byte](core-audio/src/test/java/com/sonora/core/audio/usb/Ab13x.kt). Checkpoint U2 di `e899be8f1f0143608cb2760534fc015ccd114a3e`, sebelum perubahan U3.

## U3 · hasil descriptor dan batas perangkat · 25 Desember 2026

- Generic AB13X USB Audio `001F:0B21` melaporkan `bcdUSB=0x0200`, EP0 64 byte dan konfigurasi bus-powered `bMaxPower=50` (100 mA). Header `bcdADC=0x0100` dan protokol AC/AS `0x00` mengonfirmasi UAC1. Satu-satunya alt playback adalah IF 1 alt 1, PCM stereo 2 × 16 bit, slot 2 byte, hanya 48.000 Hz. Tidak ada alt 24-bit atau 96 kHz.
- IT 1 → FU 2 → OT 3. Hanya master CN=0 punya mute dan volume (`0x03`). EP OUT `0x03` Adaptive, kapasitas 384 byte, `bInterval=1`, tanpa feedback IN. CS_ENDPOINT `bmAttributes=0x01`, `bLockDelayUnits=1`, `wLockDelay=1`. IF 2 adalah mic mono 48 kHz 16-bit Async IN `0x83` melalui FU 5. IF 3 adalah HID IN `0x82`. SONORA tidak mengklaim IF 2 atau IF 3.
- Kecepatan fisik belum diketahui. ADB shell tidak punya izin membaca direktori sysfs perangkat. Aplikasi memeriksa `USBDEVFS_GET_SPEED` dan `USBDEVFS_CONNINFO_EX`, serta mencatat nilai atau errno dan flag `CONNECTINFO.slow`. Nilai 0 saja tidak membedakan FS dari HS. Konflik atau bukti tidak cukup menghasilkan `Unknown`. Pada 48 kHz stereo S16LE, skenario FS adalah 192 byte/ms dan HS 24 byte/125 µs. Kedua angka hanya vektor uji.

### Implementasi dan validasi U3

- Hanya [empat file C++ MagosVox](core-audio/third_party/MagosVox-libuac/UPSTREAM.md) pada `71d82fd14a1a93d28b0807c5744dfe901df9cf21` masuk ke target tes native terpisah. Pembandingan dengan sumber lokal mengonfirmasi isi implementasi identik setelah header atribusi tambahan diabaikan. LICENSE dan NOTICE identik byte per byte. Tidak ada libusb. Ekspor JNI untuk pengukuran speed, pemeriksaan driver, klaim, pelepasan dan pemulihan tersedia di `libsonora_native.so`.
- `UsbDeviceConnection` adalah pemilik tunggal FD. Worker IO memeriksa identitas, descriptor, izin dan status audio sebelum mengklaim. Hanya driver `snd-usb-audio` boleh dilepas dengan pemeriksaan nama atomik. Pada AB13X, tes mengklaim IF 1 dan IF 0 untuk FU 2. Sesi membaca speed, EP GET_CUR 3 byte, mute master GET_CUR 1 byte, volume master GET_CUR/MIN/MAX/RES LE 2 byte (1/256 dB). UAC2 membaca CUR dan RANGE pada Clock Source yang terhubung, `wValue=0x0100` dan `wIndex=(clockId << 8) | acInterface`. UAC3 tetap sebatas descriptor.
- Setiap permintaan kontrol dibatasi 500 ms. Penutupan melepaskan semua klaim sebelum mencoba memasang kembali driver yang sebelumnya terikat, memeriksa hasil, lalu menutup koneksi. Kesalahan menghentikan pengulangan dan tampil sebagai FAIL. Hitung FD proses dan FD khusus DAC melalui `/proc/self/fd` sesudah setiap close. Tanpa bukti jumlah FD perangkat yang stabil, tes tidak lulus. PASS siklus tidak membuktikan rute mic Android sudah pulih atau speed telah terukur.
- Kompilasi awal menemukan pesan galat Kotlin nullable di pemeriksaan hasil EP. Setelah diperbaiki, build lengkap lulus 363 tes. Setelah menambahkan pengujian kegagalan GET_RES dan rate di luar descriptor, XML akhir memuat 106 tes `:core-audio` dan 259 tes `:app`, nol gagal atau terlewat. Termasuk 66 tes kelas USB (20 parser, 7 kontrol, 9 target, 15 sesi, 10 probe dan 5 laporan). `:prototype:testDebugUnitTest` berstatus NO-SOURCE. Peringatan lama tentang layout URB GNU masih muncul. `git diff --check` dan daftar file diperiksa. Tidak ada perubahan internal Oboe atau AudioTrack. Blokir raw USB FLAC dan DoP tetap aktif.
- `./gradlew.bat :app:assembleDebug -PisolatedQa=true` menghasilkan `app/build/outputs/apk/uac-u3/SONORA-U3-test.apk`. Tanda tangan cocok dengan U2. Paket `com.sonora.streamingqa` di 2312DRA50G diperbarui tanpa mengubah lokasi paket harian `com.sonora`. SHA-256 lokal dan terpasang `C7D6031695A239EDFFA73C0B5143A05EFBB7C32EF2A50770103E7D722BD1667F`. Tidak ada klaim fisik atau playback dari tes otomatis.

### Gate U3 · menunggu hasil fisik AB13X

**Jangan tekan Play. Hentikan playback, panggilan dan perekaman sebelum tes. U3 tidak mengirim URB audio, mengubah alt streaming atau menulis SET_CUR. Dilarang menguji audio AB13X sebelum gain awal −40 dB dan ramp USB 10–20 ms masuk dan terverifikasi di U4.**

1. Di APK QA, buka Audio Pipeline → Raw. Sambungkan AB13X, tekan **Probe USB DAC Descriptors** dan izinkan akses. Simpan laporan bila speed belum terukur.
2. Tekan **Test Open/Release 20x** sekali. Biarkan panel terbuka hingga selesai, lalu tekan **Copy Report** dan kirim hasilnya termasuk bila FAIL. Cek speed mentah, rate EP, mute, rentang FU 2, waktu rata-rata, jumlah FD, dan hasil pemulihan driver.
3. Simpan laporan sebelum mencabut kabel. Uji cabut dan pasang kembali tanpa memutar audio. Pengambilalihan IF 0 sementara dapat memengaruhi rute audio Android. Bila rute tidak kembali, cabut dan pasang ulang DAC serta laporkan gejalanya. Tunggu verifikasi fisik dan persetujuan sebelum U4.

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
