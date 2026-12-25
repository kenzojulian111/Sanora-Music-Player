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
| U3 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | FS / 48 kHz / S16LE stereo | Tanpa URB audio | 102,53 ms/siklus | — | PASS | Laporan fisik pengguna 20/20. FD USB 0 → 0 setiap siklus. FD proses 247 → 250, pantau trennya di U4. |
| U4 | 2026-12-25 | Simulasi MSVC x64 dan Android arm64 | 1.0 | 440 Hz / 48 kHz / S16LE stereo | 8 × 8, 192 B/paket | 60 dtk simulasi | 0 pada simulasi normal | PASS | 60.000 paket, 7.500 URB, stop, kegagalan dan cabut simulasi. Tanpa I/O USB. |
| U4 | 2026-12-25 | Fixture dan simulasi | 1.0 | Kontrol EP, FU, sesi, laporan | — | 11 dtk build | — | PASS | 385/385 tes JVM. Build debug standar dan verifikasi diff berhasil. |
| U4 | 2026-12-25 | 2312DRA50G | — | APK QA arm64-v8a | — | 9 dtk build | — | PASS | Instalasi terisolasi dan SHA-256 terverifikasi. |
| U4 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | 440 Hz / −40 dB | 8 × 8 | 60.000 s | 0 / 0 | PASS | 7500/7500 URB, USB FD 0 → 0. Kualitas audio dikonfirmasi pengguna. |
| U4 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | Stop manual | 8 × 8 | 25.140 s | — | PASS | 3143/3143 URB, unreaped 0, USB FD 0 → 0. |
| U4 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | Cabut saat nada | — | — | — | PASS | Konfirmasi manual pengguna, tidak ada Copy Report terpisah. |
| U5 | 2026-12-25 | Fixture FS/HS | 1.0 | 44,1–192 kHz, 2/3/4 byte | 16.000 paket per kasus valid | Sintetis | Drift 0 | PASS unit/native | Uji fisik multi-rate menunggu DAC kedua di U14. |
| U6 | 2026-12-25 | Fixture PCM | 1.0 | S16LE, S24_3LE, 24-in-32, S32LE | 24 sweep native | 1 s per sweep | — | PASS unit/native | Verifikasi fisik 24/32 bit menunggu DAC kedua di U14. |
| U7 | 2026-12-25 | Fixture AB13X dan DAC sintetis | 1.0 | Rate asli 44,1/16, 48/16, 96/24 | 8 URB × 8 ms | Hingga 63 dtk simulasi | — | PASS unit/native | Tanpa I/O USB. AB13X menolak 44,1 dan 96 kHz. Tes playback kedua rate tersebut menggunakan endpoint simulasi yang mendukungnya. |
| U7 | 2026-12-25 | 2312DRA50G | — | APK QA arm64-v8a | — | 20 dtk build, 12 dtk QA | — | PASS | 428/428 tes JVM, instalasi dan SHA-256 terverifikasi. Belum menjalankan audio. |
| U7 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | 48 kHz S16LE stereo hening | 16 × 8 ms | 2 × 40 s | Tidak dinilai secara analog | PASS transport | Dua EOF bersih dan empat snapshot AudioFlinger saat berpindah aplikasi. |
| U7 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | 48/24 → 48/S16LE | 16 × 8 ms | 35,496 s selesai saat snapshot | 0 XRun, 0 underrun | Sampel aktif | Konfirmasi musik saat beban berat dan recovery timeout fisik masih terbuka. |
| U8 | 2026-12-25 | Fixture AB13X, mocks | 1.0 | Kontrol FU, rute, tombol | 16 × 8 ms simulasi | — | — | PASS unit | 486/486 JVM. Izin, toggle, volume, mute, tombol, penanganan gagal dan pemisahan sesi. |
| U8 | 2026-12-25 | Windows x64 dan Android arm64 | — | PCM, FLAC referensi, URB simulasi | Tanpa I/O USB | — | — | PASS native | MSVC termasuk ASan UAC dan 3 executable arm64, 2.990.262 assertion runtime pada build terisolasi. |
| U8 | 2026-12-25 | 2312DRA50G tanpa DAC | — | APK QA arm64-v8a | — | 254 dtk debug, 14 dtk QA | — | PASS build dan instalasi | Snapshot kode dari index, SHA-256 lokal dan terpasang identik. |
| U8 | 2026-12-25 | AB13X (001F:0B21) | 1.0 | 48000 / S16LE | — | — | Belum diukur | MENUNGGU | Belum ada tes fisik dengan DAC pada U8. LEPAS IEM sebelum tes pertama. |
| U9 | 2026-12-25 | Mock dan FLAC lokal | 1.0 | 44,1/16, 48/24, 96/24 | 16 × 8 ms simulasi | — | — | PASS unit/native | Posisi 64-bit, generasi, pause, seek, batas gapless, Retry di kedua sisi transisi. |
| U10 | 2026-12-25 | Endpoint sintetis FS/HS | 1.0 | Async eksplisit 10.14 / 16.16 | 4 slot IN, 16 OUT | — | Injeksi error | PASS unit/native | Uji loss dan recovery, guard bandwidth. AB13X Adaptive tidak memiliki feedback. |
| U11 | 2026-12-25 | Mock layanan dan fokus | — | AudioFocus, izin, WakeLock | — | Waktu virtual | — | PASS unit | Pause USB, callback usang, interupsi dan cleanup. Uji layar mati tertunda. |
| U12 | 2026-12-25 | PCM → FLAC → PCM di RAM | — | 5 layout stereo | 2.880 frame/kasus | — | — | PASS native | Byte cocok di luar ramp untuk kondisi unity yang diuji. Tidak ada pengukuran DAC. |
| U13 | 2026-12-25 | Simulasi | — | Raw, Overview, CPU, PSS | — | — | — | PASS unit dan self-test | Pisahkan estimasi antrean PCM sumber dan kapasitas bus. Perbandingan 2 menit masih menunggu DAC. |
| U14 | 2026-12-25 | Mock dan descriptor | 1.0 | Identitas IF/alt/EP dan revisi | 120 siklus simulasi | — | — | PASS unit | Tidak ada quirk aktif. Uji kabel dan DAC kedua masih terbuka. |
| U15 | 2026-12-25 | Checkout terisolasi | — | JVM dan debug arm64-v8a | — | 55 dtk | — | PASS build/unit | 511/511, 128 tugas dieksekusi. Dua suite host dan tiga executable arm64 lulus tanpa DAC. |
| U15 | 2026-12-25 | 2312DRA50G tanpa DAC | — | APK QA, arm64-v8a | — | 11 dtk build QA | — | PASS instalasi | SHA-256 APK lokal cocok dengan base.apk di HP. |
| U8–U15 | 2026-12-25 | AB13X dan DAC kedua | — | Uji fisik lanjutan | — | — | Tidak diukur | MENUNGGU | LEPAS IEM. FU, tombol, reattach, audio, fokus, OTG, profil dan soak belum diverifikasi. |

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

### Gate U3 · hasil fisik AB13X diterima, U4 disetujui

Checkpoint kode U3 `bf0853d25131481172da0bc979e9f2272cde7a45`. Hasil dari laporan pengguna tanggal 25 Desember 2026 untuk AB13X `001F:0B21` UAC 1.0.

- Open/Release PASS 20/20, rata-rata 102.53 ms. FD proses 247 → 250 (+3 total), FD perangkat USB 0 → 0 dan stabil pada setiap close. Periksa pertumbuhan linier antar sesi U4.
- IF 1 dan IF 0 memakai `snd-usb-audio`, klaim dan pemulihan berhasil. IF 2 (mikrofon) dan IF 3 (HID) tidak disentuh. Tidak ada alt streaming, SET_CUR ataupun URB audio.
- Full-Speed, GET_SPEED=2, CONNINFO_EX.speed=2, CONNECTINFO.slow=0. Dengan bInterval=1, interval ISO 1 ms. EP 0x03 GET_CUR = 48000 Hz [80 BB 00].
- FU 2 master CN=0x00 pada IF 0. Mute GET_CUR=false [00], volume GET_CUR=0.0 dB (raw=0) [00 00], GET_MIN=−45.0 dB (raw=−11520) [00 D3], GET_MAX=0.0 dB (raw=0) [00 00], GET_RES=0.00390625 dB (raw=1) [01 00]. **Hardware berada di 0 dB. Lepas IEM sebelum tes U4.**

#### Prosedur U3 tanpa suara

**Jangan tekan Play. Hentikan playback, panggilan dan perekaman sebelum tes. U3 tidak mengirim URB audio, mengubah alt streaming atau menulis SET_CUR. Dilarang menguji audio AB13X sebelum gain awal −40 dB dan ramp USB 10–20 ms masuk dan terverifikasi di U4.**

1. Di APK QA, buka Audio Pipeline → Raw. Sambungkan AB13X, tekan **Probe USB DAC Descriptors** dan izinkan akses. Simpan laporan bila speed belum terukur.
2. Tekan **Test Open/Release 20x** sekali. Biarkan panel terbuka hingga selesai, lalu tekan **Copy Report** dan kirim hasilnya termasuk bila FAIL. Cek speed mentah, rate EP, mute, rentang FU 2, waktu rata-rata, jumlah FD, dan hasil pemulihan driver.
3. Simpan laporan sebelum mencabut kabel. Uji cabut dan pasang kembali tanpa memutar audio. Pengambilalihan IF 0 sementara dapat memengaruhi rute audio Android. Bila rute tidak kembali, cabut dan pasang ulang DAC serta laporkan gejalanya. Tunggu verifikasi fisik dan persetujuan sebelum U4.

## U4 · nada uji terisolasi · 25 Desember 2026

**LEPAS IEM sebelum tekan tes.** Pada U3, FU 2 master terbaca 0 dB. Hentikan musik, panggilan dan perekaman. Jangan tekan Play. Akses USB, izin tersimpan dan Probe tidak memulai nada.

- Di build debug, Audio Pipeline → Raw hanya mengaktifkan tombol nada untuk profil AB13X yang cocok. Periksa ulang descriptor mentah dan izin, klaim IF 1 dan IF 0, ukur ulang Full-Speed, pilih IF 1 alt=1, lalu SET_CUR EP 0x03 dengan `0x22/0x01/0x0100/0x0003` dan 3 byte `[80 BB 00]`. GET_CUR harus mengonfirmasi 48000 Hz. Baca GET_CUR mute dan volume FU 2 master saja. Kegagalan persiapan menghentikan sesi sebelum URB pertama. Hardware volume dan mute tidak ditulis.
- PacketSizer MagosVox menghasilkan 48 frame × 2 channel × 2 byte = **192 byte setiap 1 ms**. Batas EP 384 byte. Generator 440 Hz stereo S16LE menggunakan fase kontinu, fade-in dan fade-out 20 ms (960 frame), default −40 dB (328 LSB), opsi −35 (583) dan −30 (1036). Pilihan direset saat memulai tes dan saat pasang ulang. Pembatas generator −25 dB tetap terpisah dari tiga opsi yang diizinkan di JNI. Tidak ada sumber musik, feedback atau libusb. Blokir raw FLAC dan DoP tetap aktif. Kode internal Oboe dan AudioTrack tidak berubah.
- Satu worker khusus meminjam FD Android. Pool 8 URB × 8 paket disiapkan sebelum streaming. Loop submit/reap tanpa alokasi heap atau mutex memakai poll 5 ms dan REAPURBNDELAY. SCHED_FIFO prioritas 1 dicoba lebih dahulu, kemudian nice −19 sebagai fallback. Hasil atau errno tercantum di laporan. Monitor FD dan statistik berjalan terpisah setiap 250 ms. Probe menunggu sesi lama selesai menutup FD saat Activity dibuat ulang.
- Stop normal membiarkan antrean yang sudah terkirim (maksimal 64 ms) dan ramp akhir 20 ms selesai. Stop saat setup mencegah streaming. Batas tanpa kemajuan 300 ms, batas Stop 350 ms, batas sesi native 62 detik. Jika worker baru memperoleh completion setelah jeda lebih panjang dari seluruh antrean saat nada belum selesai, catat XRun dan hentikan pengisian ulang. Angka XRun dan underrun hanya mencakup kegagalan atau keterlambatan yang terdeteksi transport.
- Saat cabut atau gagal, coba DISCARDURB untuk setiap slot aktif dan batasi polling pembatalan hingga 150 ms. Panggilan kernel sinkron sendiri tidak punya jaminan waktu balik. Worker tidak menahan UI. Laporan membedakan pembatalan terkonfirmasi dari slot yang belum bisa diambil kembali saat close. Pool bertahan sampai FD ditutup. Jika masih terpasang, kembalikan IF 1 alt=0 sebelum release, restore dan close.

### Validasi U4

- `./gradlew.bat testDebugUnitTest assembleDebug` lulus. XML akhir berisi 126 tes core-audio dan 259 app, termasuk 86 tes USB (20 baru untuk setup, sesi dan laporan U4). Nol gagal atau terlewat. Prototype NO-SOURCE. Gradle memperingatkan kompatibilitas compileSdk dan mengemas libsonora_native.so debug tanpa stripping. SHA-256 library dalam APK cocok dengan output CMake terbaru dan simbol JNI U4 tersedia.
- `sonora_uac_tests` lulus di Windows MSVC x64 dan pada HP Android arm64. Simulasi meliputi nilai setiap sampel stereo 60 detik, batas gain, fase, ramp, Stop saat startup dan streaming, kegagalan submit/reap, antrean macet, worker terlambat, pembatalan dan cabut. Tidak ada akses USB ke DAC dalam tes tersebut.
- `./gradlew.bat :app:assembleDebug -PisolatedQa=true` menghasilkan `app/build/outputs/apk/uac-u4/SONORA-U4-test.apk`. Tanda tangan cocok dengan U3. Instalasi ADB nirkabel memperbarui `com.sonora.streamingqa` saja. SHA-256 lokal dan terpasang `95A0B90E45872F172A05B31097EB3E983A94D2559BB37D2B79B27ACC02382899`. Lokasi paket harian `com.sonora` tetap sama. Aplikasi dan nada tidak dijalankan saat pemasangan.

### Gate U4 · PASS fisik, ditutup pengguna

- Build 73a0637, 440 Hz pada −40 dB dengan ramp 20 ms. Full-Speed (GET_SPEED=2, CONNINFO_EX.speed=2, CONNECTINFO.slow=0), 48000 Hz S16LE stereo, 192 B/paket setiap 1 ms. Elapsed 60.000 / 60 s, submitted/completed 7500/7500, errors 0, cancelled 0, unreaped 0, XRuns 0, underruns 0. SCHED_FIFO errno=1, nice −19 OK.
- IF 1 dan IF 0 semula memakai snd-usb-audio. IF 1 alt=1, EP 0x03 SET_CUR dan GET_CUR 48000 Hz [80 BB 00] berhasil. FU 2 master CN=0x00 IF 0 mute=false [00], volume 0.0 dB (raw=0) [00 00]. IF 1 alt=0 restored, IF 0/1 dilepas dan FD ditutup. USB FD 0 → 0, FD proses 201 → 221.
- Stop manual setelah 25.140 s, 3143/3143 URB, unreaped 0, USB FD 0 → 0, FD proses 247 → 182. Suara dan hot-unplug lulus berdasarkan konfirmasi manual pengguna. Tidak ada angka URB untuk run cabut.
- Tiga sampel pascates dari proses QA yang sama via ADB menunjukkan 178 FD, 0 USB, 13 eventfd, 0 timerfd, 12 socket dan 2 pipe di setiap sampel. U4 memakai poll pada FD pinjaman, tanpa dup, eventfd atau timerfd milik transport. Penghitungan akhir mencakup seluruh proses sebelum worker dan monitor selesai. Dua run tidak menunjukkan kenaikan konsisten. Asal persis tambahan 20 FD tidak dapat dipastikan dari hitungan agregat. Uji berikutnya mencatat eventfd dan timerfd terpisah.

#### Prosedur pengulangan U4

1. **Lepas IEM dari telinga sebelum setiap tes.** Di QA → Audio Pipeline → Raw, hubungkan AB13X, jalankan Probe dan beri izin bila diminta. Pastikan gain −40 dB. Tekan **Test 440Hz Sine (60s)** sekali. Hentikan jika ada kejanggalan.
2. Setelah 60 detik, simpan **Copy Report**. Periksa 7.500 URB selesai, nol error, XRun, underrun dan URB tertinggal, serta FD USB kembali ke awal. Laporkan bunyi putus, click, pop atau distorsi secara terpisah. Status Transport PASS tidak memverifikasi keluaran analog.
3. Dalam dua percobaan terpisah, tekan **Stop** di tengah nada lalu uji cabut kabel di tengah nada. Simpan masing-masing laporan sebelum memulai tes berikutnya. Periksa tidak ada hang atau crash, pemulihan setelah pasang ulang dan tren FD proses. Tunggu hasil dan persetujuan pengguna sebelum U5.

## U5 — Perencanaan paket dan pergantian rate

Pada 576 kombinasi kecepatan, interval, rate dan ukuran subslot, 102 lolos batas kapasitas. Total 1.632.000 paket tanpa drift, termasuk pola FS 9 × 44 + 1 × 45. Pengujian mencakup penolakan rate di luar descriptor dan 30 pergantian sintetis dengan fade, drain, alt 0, SET/GET, alt aktif dan fade masuk. Urutan ini belum diuji pada perangkat multi-rate. Raw menjelaskan batas tunggal AB13X 48000 Hz.

`./gradlew.bat testDebugUnitTest assembleDebug` lulus (134 core + 259 app). MSVC dan executable arm64 Android lulus tanpa mengakses DAC. Pemeriksaan diff lulus.

## U6 — Format PCM

Tes byte-exact mencakup batas negatif dan positif, nol, endian, saturasi, nilai non-finite, serta sweep sintetis −35 dB dengan ramp 20 ms. Pada UAC 24-in-32, 24 bit valid rata kiri dengan byte rendah nol (`00 LL MM HH`). Sebutan ALSA S24_LE untuk data rata kanan perlu dibedakan dari susunan di kabel. Pemetaan descriptor diuji pada 204 kombinasi. Keempat format lulus MSVC dan executable arm64 Android. Build debug dan 397 tes JVM lulus (138 core + 259 app), diff bersih. Tidak ada suara dikirim.

## U7 — Direct USB pada sample rate asli

**LEPAS IEM sebelum play pertama — FU 2 masih 0.0 dB pada pembacaan U3.** Periksa kembali nilai aktual di Raw. Tiap sesi musik baru dimulai pada −35 dB, dengan ramp 20 ms. Volume Android tidak mengatur gain USB. Kecilkan volume sistem sebelum mencabut DAC atau mematikan Direct USB.

Keputusan terbaru pengguna menggantikan rencana konversi ke 48 kHz dan fallback otomatis saat DAC terpasang. Selama Direct USB ON dan antarmuka playback USB terdeteksi, jalur musik hanya memakai libFLAC → ring I32 → DSP64 → gain dan packing → usbfs. Izin diperlukan. Ketidakcocokan rate menghentikan playback sebelum klaim interface, SET_CUR atau URB. Tidak ada upsampling, downsampling, percobaan Shared, AudioTrack atau Media3 untuk memulihkan playback yang ditolak. Sumber yang memerlukan PCM bridge atau Media3 juga diblokir. Android tersedia lagi saat OFF atau DAC dilepas, mengikuti preferensi jeda ketika kabel dicabut.

Kecocokan rate diverifikasi dari descriptor, GET_CUR dan rate decoder. U7 mendukung endpoint PCM stereo UAC1 Adaptive/Synchronous yang lolos pemeriksaan kecepatan, interval dan kapasitas. AB13X hanya menerima 48000 Hz / S16LE. Untuk 48000 Hz / 24-bit, rate tetap dan presisi turun ke 16 bit. Pengurangan presisi tampil di laporan. Gain, ramp dan DSP dapat mengubah sampel. Tidak ada klaim bit-perfect. FU hanya dibaca. DoP dan sink USB lama tetap terkunci.

### Hasil sebelum uji fisik

- MSVC x64 dan `sonora_uac_tests` Android arm64 lulus untuk antrean simulasi, penolakan perbedaan rate tanpa konsumsi PCM, paket pecahan, format, gain, ramp, drain dan pembatalan. Tidak ada audio dikirim ke perangkat.
- `sonora_core_tests --usb-music` lulus di Android arm64 dengan libFLAC asli, input dan output 44100/16, 48000/16 dan 96000/24 pada rate yang sama. Pause, resume, seek, EOF dan hitungan FD stabil. Penyelesaian paket USB disimulasikan.
- Setelah koreksi parameter tipe Mockito di tes koordinator, `./gradlew.bat testDebugUnitTest assembleDebug` lulus. Hasil XML 160 core-audio dan 268 app, nol gagal dan nol terlewat. Termasuk kasus izin, cache, penolakan Shared dan Media3, serta DAC terpasang ketika sesi Android sudah berjalan.
- `./gradlew.bat :app:assembleDebug -PisolatedQa=true` menghasilkan `app/build/outputs/apk/uac-u7/SONORA-U7-test.apk` untuk `com.sonora.streamingqa` arm64-v8a. Tanda tangan sesuai QA sebelumnya dan library native cocok dengan CMake. Instalasi ADB nirkabel berhasil. SHA-256 lokal dan terpasang `910B724492667139C0817369109ED8300E5D35105D4A593603E2B9DB7A2C8855`. Lokasi instalasi harian `com.sonora` tetap. Tidak membuka aplikasi atau menekan Play.

### Revisi stabilitas U7 · 25 Desember 2026

- Insiden awal terjadi saat SONORA kembali ke foreground pada 18:43:34.006. Log lama mencatat `UsbDeviceConnectionJNI: close` pada 18:43:34.281 (+275 ms, PID 14166/TID 632) dan errno=110 di koordinator pada 18:43:34.980 (+699 ms). Tidak ada identitas pemilik, FD, tahap atau waktu return native dalam log tersebut. Urutan ini tidak membuktikan siapa pemanggil close, watchdog mana yang aktif, atau throttling oleh MIUI. Perubahan fokus terakhir sekitar 49 detik sebelumnya.
- Penyebab yang terbukti di kode lama dan simulasi adalah keterlambatan satu completion yang valid melewati antrean 64 ms sudah cukup untuk menggagalkan sesi. Kegagalan kemudian mengunci attachment sampai replug. Worker musik kembali dari native sebelum menutup sesi, baru setelah cleanup galat diteruskan lewat poll. Kini SonoraUSB mencatat pemilik, FD, alasan close, stage, errno, jeda completion dan foreground. Service mempertahankan sesi saat Activity hilang. Probe sukarela melewati FD yang sedang dipakai. Refresh rute Android tidak membuka ulang stream usbfs. Setelah timeout, Play memulihkan posisi terakhir dan membuka sesi baru pada −35 dB, maksimal dua retry manual berurutan. Tidak ada retry otomatis. Cabut fisik atau gagal openDevice tetap meminta reconnect.
- Musik memakai 16 URB × 8 ms = 128 ms. Tambahan toleransi 64 ms juga bisa menambah waktu drain hingga 64 ms. U4 tetap 8 × 8 ms. Jika worker telat saat render, slot yang belum dikirim tetap dimiliki sampai antrean lama selesai lalu masuk lagi dari nol dengan ramp 20 ms. Perhitungan memakai jumlah slot aktual saat awal pengisian. Saat decoder kehabisan data, sisa paket diisi nol tanpa memajukan posisi sumber. XRun, underrun dan recovery dicatat. Simulasi memeriksa memori berisi 0xA5, 16 paket terdampak, satu recovery, dan ramp 960 frame pada 48 kHz. Tiga pemulihan berdekatan diizinkan sebelum satu antrean sehat, berikutnya gagal. EPROTO berulang tetap fatal.
- Stop lama meneruskan abort sebagai detach. Sinyal drain paksa sekarang terpisah. Tanpa kemajuan 300 ms atau batas drain 350 ms saat Stop/EOF menghasilkan `stop drain timeout`, tanpa memblokir Play berikutnya. Pembatalan dicoba untuk semua URB dengan polling maksimal 150 ms. ENODEV, ESHUTDOWN atau broadcast detach tetap diutamakan. Worker memegang lease hingga alt 0 bila terpasang, release, restore dan close. Durasi ioctl sinkron tetap bergantung pada kernel.
- Pesan untuk rate diskret yang tidak diiklankan kini menampilkan rate lagu, daftar rate DAC dan SRC OFF. Contoh AB13X hanya 48000 Hz. Tidak ada pengiriman 44100/96000 Hz ke DAC ini.

### Bukti fisik U7 sebelum dua koreksi terakhir

Build QA SHA-256 `9DCB892C7BC0EBC4EDB6C047E2B74ADC144A05761844913538EF8EE79141C49B` lulus 441/441 JVM dan tiga executable native arm64. FLAC uji 1.920.000 frame stereo nol, 48 kHz/16 bit. PID 19127, UID 10413.

| Sesi | Buka | TID / FD | Return native | Close EOF |
|---|---|---|---|---|
| 2 | 19:25:39.415 | 29958 / 184 | 0, stage=none · 19:26:19.449 | 19:26:19.526, cleanupFailed=false |
| 3 | 19:27:08.631 | 30556 / 181, nice −19 | 0, stage=none · 19:27:48.665 | 19:27:48.744, cleanupFailed=false |

Sesi 3 mempertahankan worker dan FD 181 yang sama pada /dev/bus/usb/002/002. Service foreground id 1001 aktif. Empat snapshot `dumpsys media.audio_flinger` pada 19:27:11 (QA), 19:27:13 (Home), 19:27:15 (kembali pertama), 19:27:19 (kembali kedua) menunjukkan nol track aktif milik QA. AudioOut_D-MIXER, AudioOut_25-MIXER dan AudioOut_235-MIXER masing-masing memiliki 0/2, 0/1 dan 0/1 track aktif. FD USB hilang setelah EOF. Ini hanya bukti pada empat waktu tersebut.

Copy Report pengguna saat streaming 48000 Hz/24-bit → 48000 Hz/S16LE stereo, 192 B/ms, SRC OFF, SW −15 dB, ramp 20 ms, bit-perfect OFF. 4453 submitted, 4437 completed, 16 in flight, nol error/cancel/XRun/underrun, stage=none, errno=0, jeda 0 ms, foreground=true, recoveries=0, affectedFrames=0. FD proses 223 → 260, USB 0 → 1, eventfd 13 → 14, timerfd 0 → 0. Snapshot aktif belum mengukur kebocoran pasca-close. FIFO errno=1, nice −19 OK. IF 1 dan IF 0 semula snd-usb-audio, Full-Speed 2/2/slow=0, IF 1 alt=1, SET/GET_CUR EP 0x03 48000 Hz [80 BB 00], FU 2 master read-only mute=false dan volume 0,0 dB.

### Validasi akhir revisi U7

Build pertama mendeteksi coroutine pembacaan descriptor yang kembali ke Main setelah dispatcher tes direset. Teardown menunggu semua job pembacaan selesai sebelum reset. Pengulangan `./gradlew.bat testDebugUnitTest assembleDebug` lulus 443/443 JVM (271 app, 172 core), nol skip. MSVC x64 UAC termasuk ASan dan tes primitif lulus. Android arm64 menjalankan sonora_uac_tests, sonora_native_tests, sonora_core_tests --usb-music dan seluruh suite runtime tiga fixture FLAC (2.988.045 assertion) tanpa I/O DAC. git diff --check bersih.

APK SONORA-U7-test.apk, com.sonora.streamingqa arm64-v8a, dipasang melalui ADB. Tanda tangan valid, SHA-256 lokal dan terpasang 7A0D5971A6ED5D0CA7F90E0D1608749AC56475E155FF5B61C716DF2975E562BB. Lokasi paket harian tetap sama. Pengguna mengizinkan implementasi U8 setelah checkpoint ini. Tidak ada tes musik tambahan saat instalasi.

### Gate U7 — konfirmasi musik saat pindah aplikasi berat dan recovery timeout fisik masih menunggu pengguna

1. Lepas IEM. Beri izin AB13X di Audio Pipeline → Raw dan pastikan Direct USB ON. Putar FLAC 48000/16. Simpan Copy Report saat streaming dan setelah pause. Periksa SRC OFF, 192 B/paket, GET_CUR 48000, gain −35 dB dan FU 2 read-only. Periksa URB, XRuns, underrun, FD USB, eventfd dan timerfd serta pemulihan alt 0 dan pelepasan IF 0/1.
2. Periksa `adb shell dumpsys media.audio_flinger` selama lagu 48 kHz. Cocokkan UID/PID aplikasi QA dengan track mixer aktif. Keberadaan nama DAC saja tidak membuktikan ada stream SONORA di mixer. Output analog belum diukur.
3. Coba FLAC 44100/16 dan 96000/24. Harus ditolak dengan rate sumber dan batas DAC, tanpa suara dan tanpa sesi mixer baru. Putar kembali 48000/16. Uji resume, seek, next, stop, lepas dan pasang ulang. Simpan laporan terakhir tiap kasus sebelum memulai sesi berikutnya. Alt 0 hanya bisa dipulihkan saat perangkat masih terhubung.

## U8 · Kontrol Direct USB dan pengujian tanpa DAC · 25 Desember 2026

**LEPAS IEM sebelum tes pertama.** Kecilkan juga volume media Android sebelum beralih ke OFF. Nilai dalam dB mengatur atenuasi digital. Tingkat suara di telinga bergantung pada DAC, amplifier dan IEM.

Checkpoint stabilitas U7 `cf3b032415573cda7912ffcd0706d6e88ea5224a` sudah bersih dan tersedia di origin sebelum pengerjaan U8. [Lampiran engineering A–H](docs/UAC_ENGINEERING_REVIEW.md) berlaku bersama master prompt. [Audit U1](docs/UAC_U1_AUDIT.md) memisahkan bukti dari kode, prototipe, perangkat fisik dan hal yang belum terukur. U8 tidak mengubah vendor, dependency, internal Oboe/AAudio atau AudioTrack. DoP lama tetap diblokir. Jalur aktual memakai usbfs. Dukungan libusb pada perangkat ini tidak diuji.

### Kebijakan izin dan transisi

| Peristiwa | Tindakan dan bukti yang dibutuhkan |
|---|---|
| Tanpa DAC atau OFF | Preferensi backend Android tetap berlaku. Toggle Direct USB tersimpan dan default ON. Izin dan persetujuan penulisan hardware tidak disimpan sebagai preferensi. |
| DAC terpasang atau ON saat FLAC berjalan | Jeda dan simpan posisi sebelum menentukan rute. Termasuk FLAC yang tadinya dipaksa lewat Media3. Periksa izin saat refresh, resume, hasil dialog dan sebelum open. Hanya tombol Grant USB Access meminta izin. Saat ditolak, tawarkan tombol lagi tanpa retry otomatis. |
| Izin hilang, belum diberikan atau baru diterima | Hentikan lease yang kehilangan izin. Selama ON dan ada DAC, musik menunggu izin atau tindakan pengguna. Gunakan posisi tersimpan setelah akses serta descriptor siap. Setiap pemasangan mendapat identitas sesi baru. Membuka Raw atau kembali ke foreground tidak menutup koneksi layanan. |
| Claim, alt, clock, format atau inisialisasi gagal | Catat tahap dan hasil, lepas sumber daya melalui pemilik sesi. Kebijakan Direct USB ON menolak fallback musik lewat mixer. AB13X menolak 44.100 dan 96.000 Hz. Sumber 48/24 turun presisi ke S16LE tanpa SRC. Video YTM memakai Media3 Android. |
| Streaming | Status Active menunggu submit dan completion ISO sukses. Laporan memisahkan REPORTED, VERIFIED, ESTIMATED dan UNAVAILABLE. Descriptor, versi perangkat, sidik descriptor, IF/alt/EP, sumber, format, kontrol, waktu submit/completion terakhir sejak awal antrean, FD, prioritas dan kesalahan tersedia lewat Copy Report. Tidak menyimpan serial. AudioFlinger dan keluaran listrik tidak diukur aplikasi. |
| OFF saat musik berjalan | Fade 20 ms, drain terbatas, alt 0 bila terpasang, release IF 0/1, periksa GETDRIVER. Coba USBDEVFS_CONNECT hanya jika antarmuka tidak terikat, lalu periksa lagi. Pemilik UsbDeviceConnection menutup FD sesudah worker kontrol berhenti. Lanjut di posisi tersimpan hanya bila pelepasan sukses dan Android API 33+ dalam 1,2 detik melaporkan satu keluaran USB media yang sesuai. Jika ragu, jeda dan periksa rute sebelum Play. Seek yang beririsan dengan OFF tidak boleh memulai Android sendiri. |
| Cabut fisik | Hentikan pengiriman, batalkan URB, pertahankan lease sampai cleanup selesai. Ikuti preferensi pause saat disconnect. Hapus HW opt-in, abaikan callback lama dan kembalikan volume ke sistem. Timeout drain Stop tetap terpisah dari unplug. |

### Volume, tombol dan batas keselamatan

- Mulai tiap sesi dengan target −35 dB dan ramp 20 ms. Default SW, FU hanya dibaca. Sesudah Grant dan saat Standby, pengguna dapat memilih **Hardware Volume (Feature Unit)** di Raw untuk pemasangan ini. Tidak ada restore otomatis ke maksimum. U8 memproses DSP dan tidak mengklaim bit-perfect, termasuk selama ramp. Pengujian bit-exact menyeluruh tetap di U12.
- Gunakan entitas playback dari descriptor, AB13X IF 0 FU 2 master CN=0. Baca mute, CUR, MIN, MAX dan RES. Sebelum pengiriman PCM, mute bila didukung, tulis level aman, cocokkan tiap SET_CUR dengan GET_CUR dan verifikasi ulang sesudah rate disetel. Tolak rentang terbalik, RES nol atau di atas 2 dB. Mode HW terverifikasi memakai SW unity dalam jangkauan. Di bawah MIN, hardware tetap di MIN dan SW mengisi sisanya. Jika kontrol gagal, pilih SW konservatif atau tahan mute. Jika DAC masih meredam, atenuasi fisik tambahan dapat tetap ada. Jangan menulis 0 dB pada release.
- Step 0 mute, 1 = −60 dB, 2 = −59 dB, 14 = −35 dB, 31 = −1 dB, 32 = 0 dB. Perubahan 1–2 dB per langkah. Pada perubahan HW, ramp ke senyap dan tunggu 21 completion untuk menutup antrean 16 × 8 ms, satu slot render dan fade. Batas tunggu 450 ms. Ini menambah latensi nominal sekitar 168 ms sebelum SET dan bisa terdengar sebagai jeda. Periksa secara fisik. Antrean perintah menampung dua aksi tertunda dan memprioritaskan mute. Pembacaan ulang saat resume, membuka Raw atau Refresh HW dilakukan di luar thread URB. Perubahan mandiri DAC tidak dapat dicegah sebelum terdeteksi.
- Media3 mengiklankan kendali relatif ketika Direct USB aktif. Tombol foreground dikonsumsi sekali. Tombol lain lewat MediaSession, termasuk stop, next/previous sesuai shuffle, seek ±10 detik dan headset 1/2/3 klik dalam 380 ms. Repeat diabaikan. OS dapat mengambil long-press atau tombol layar mati. Kembali ke kontrol lokal saat USB berhenti. Tidak ada klaim IF 2 atau IF 3 dan tidak ada pembaca HID kustom.

### Hasil dan reproduksi

1. **Unit JVM** — `./gradlew.bat testDebugUnitTest assembleDebug` lulus. XML mencatat 283 app dan 203 core, 0 gagal, 0 error, 0 skip. Prototype NO-SOURCE. Termasuk EngineCoordinatorTest, StreamNegotiatorTest, OutputNegotiationTest, tes izin/reattach, anti double-step, multi-klik, volume SW/HW, penolakan profil dan status Opening. Pemeriksaan backend Android menggunakan tes dan mock yang tersedia.
2. **Native dan integrasi tanpa DAC** — MSVC x64 dan arm64 lulus. UAC menguji antrean simulasi, timestamp, ramp, mute dan gain invalid. Tes primitif juga memeriksa ring, DSP dan packing. Android menjalankan tiga fixture FLAC pada rate masing-masing, pause/resume, seek, EOF, stabilitas FD/thread, kesalahan input dan 12 siklus lifecycle. Hasil akhir 2.990.262 assertion runtime. Tidak ada I/O audio USB.
3. **Build dan pemeriksaan statis** — Build debug terisolasi menjalankan 128 tugas, seluruhnya lulus. QA terpisah lulus. Peringatan mencakup ekstensi GNU pada layout URB di header lama dan simbol native yang tidak di-strip. `git diff --check` dan `git diff --cached --check` diperiksa. Proses paralel mengubah header lama usb_iso_out.h dan working copy UsbAudioProbeTest.kt. Build final menggunakan snapshot index U8 dari `git checkout-index --all` di luar checkout, dengan header persis dari U7 dan hanya perubahan tes U8 yang ditinjau. Cache .gradle-user/ tidak ikut. APK QA awal digantikan build terisolasi.
4. **Perangkat fisik tanpa DAC** — ADB nirkabel pada 2312DRA50G menjalankan tes offline dan memasang `app/build/outputs/apk/uac-u8/SONORA-U8-test.apk`, paket `com.sonora.streamingqa`, arm64-v8a. Tanda tangan debug valid. SHA-256 lokal dan base.apk di HP sama, `BBE07D59524446237E66A57FF972070084CED093BE999EE47C384492C644F5EB`. Path aplikasi harian com.sonora tetap sama. Aplikasi tidak diminta memutar musik.
5. **Belum diuji** — Tidak ada tes DAC pada revisi ini. Pemulihan snd-usb-audio, jumlah FD setelah OFF, perubahan FU, perilaku tombol layar mati, hot-unplug, audio analog, speaker, Bluetooth dan headset kabel masih perlu uji fisik. U7 masih menunggu recovery timeout dan musik saat pindah aplikasi berat. Hasil simulasi tidak membuktikan pemulihan rute Android atau volume di IEM.

Perintah utama dari root snapshot, host memakai Developer Command Prompt x64. Untuk arm64, salin executable dari output CMake dan fixture ke direktori sementara HP, lalu jalankan di sana dengan TMPDIR menunjuk ke direktori tersebut. Bersihkan hanya berkas tes setelah selesai.

~~~text
./gradlew.bat testDebugUnitTest assembleDebug --console=plain --max-workers=4
cl /nologo /utf-8 /std:c++17 /EHsc /O2 /fsanitize=address /Zi /Icore-audio/third_party/MagosVox-libuac/native/src core-audio/src/test/cpp/uac_math_tests.cpp core-audio/third_party/MagosVox-libuac/native/src/packet_sizer.cpp core-audio/third_party/MagosVox-libuac/native/src/feedback.cpp /Fe:sonora_u8_uac.exe /link /STACK:8388608
sonora_u8_uac.exe
cl /nologo /utf-8 /std:c++17 /EHsc /O2 core-audio/src/main/cpp/native_tests.cpp /Fe:sonora_u8_native.exe /link /STACK:8388608
sonora_u8_native.exe
./sonora_uac_tests
./sonora_native_tests
./sonora_core_tests --usb-music
./sonora_core_tests test-16-44100.flac test-24-48000.flac test-24-96000.flac
./gradlew.bat :app:assembleDebug -PisolatedQa=true --console=plain --max-workers=4
aapt dump badging SONORA-U8-test.apk
apksigner verify --print-certs SONORA-U8-test.apk
adb install -r SONORA-U8-test.apk
adb shell pm path com.sonora.streamingqa
adb shell sha256sum <path-base.apk>
git diff --check
git diff --cached --check
~~~

### Gate U8 · menunggu tes fisik dan persetujuan

Informasi sebelum pembatasan tes tanpa DAC berasal dari enumerasi Android terdahulu. Sistem melaporkan Generic AB13X USB Audio, versi input 0x0201, IF 3 terikat usbhid, Generic.kl, kapabilitas scan 114/115/163/164/165 untuk volume turun/naik, next, play/pause dan previous. **Belum ada keyCode aktual dari penekanan tombol.** Pemetaan PLAY_PAUSE ke jendela klik kabel hanya berlaku jika profil descriptor U2 cocok dan dapat dibaca. Tanpa kecocokan, PLAY_PAUSE tetap langsung. HEADSETHOOK tetap memakai jendela multi-klik.

- [ ] **LEPAS IEM**, kecilkan volume media sistem. Pasang AB13X, periksa Grant USB Access, Deny, Grant lagi, Granted · Standby. Uji SW dahulu, lalu saat Standby pilih Hardware Volume bila ingin menguji FU.
- [ ] Putar FLAC 48 kHz. Periksa Active, target awal −35 dB, GET_CUR, HW dan SW terpisah, mute, ramp, perubahan volume pelan, reset saat replug. Hentikan jika pembacaan berbeda dari harapan.
- [ ] Uji Vol+/Vol−/Mute HP atau DAP di foreground, aplikasi lain dan layar mati. Uji kabel IEM/DAC, klik 1/2/3 dan volume saat ON dan OFF. Catat keyCode aktual dari `adb logcat -s SonoraUSBKey:D` beserta aksi dan repeat. Pastikan satu aksi per tekanan.
- [ ] Saat OFF, periksa alt 0, release, CONNECT/GETDRIVER, USB FD kembali 0, jeda aman atau lanjut sesuai rute, dan suara aplikasi lain lewat AB13X tanpa replug. Periksa tidak ada dua output bersamaan.
- [ ] Saat ON kembali, cocokkan sesi, descriptor, GET_CUR, URB sukses dan `adb shell dumpsys media.audio_flinger` berdasarkan UID QA. Simpan Copy Report saat aktif dan sesudah OFF. Jangan simpulkan kualitas keluaran listrik dari snapshot mixer.

**Catatan historis U8.** Pengguna kemudian mengizinkan implementasi lanjutan dan tes tanpa DAC. Konfirmasi perangkat keras tetap terbuka.

### Daftar perubahan U8

Hasil `git diff --name-only cf3b032415573cda7912ffcd0706d6e88ea5224a HEAD` pada checkpoint U8, termasuk log ini.

~~~text
UAC_TEST_LOG.md
app/src/main/java/com/sonora/MainActivity.kt
app/src/main/java/com/sonora/playback/EngineCoordinator.kt
app/src/main/java/com/sonora/playback/MediaButtonReceiver.kt
app/src/main/java/com/sonora/playback/OutputBackendController.kt
app/src/main/java/com/sonora/playback/PhysicalMediaButtons.kt
app/src/main/java/com/sonora/playback/PlaybackService.kt
app/src/main/java/com/sonora/playback/SonoraSessionPlayer.kt
app/src/main/java/com/sonora/playback/UsbAudioProbe.kt
app/src/main/java/com/sonora/ui/lockscreen/LockscreenActivity.kt
app/src/main/java/com/sonora/ui/nowplaying/DirectUsbControls.kt
app/src/main/java/com/sonora/ui/nowplaying/PipelineReport.kt
app/src/main/java/com/sonora/ui/nowplaying/PlayerSliders.kt
app/src/main/java/com/sonora/ui/nowplaying/SignalPathSheet.kt
app/src/main/java/com/sonora/ui/nowplaying/SignalPresentation.kt
app/src/main/java/com/sonora/ui/settings/SettingsScreen.kt
app/src/test/java/com/sonora/playback/EngineCoordinatorTest.kt
app/src/test/java/com/sonora/playback/PhysicalMediaButtonsTest.kt
app/src/test/java/com/sonora/playback/UsbAudioProbeTest.kt
app/src/test/java/com/sonora/ui/nowplaying/SignalPresentationTest.kt
core-audio/src/main/cpp/engine.cpp
core-audio/src/main/cpp/usb_music_renderer.h
core-audio/src/main/cpp/usb_probe.cpp
core-audio/src/main/cpp/usb_tone.cpp
core-audio/src/main/cpp/usb_tone_queue.h
core-audio/src/main/java/com/sonora/core/audio/NativeEngine.kt
core-audio/src/main/java/com/sonora/core/audio/NativeFlacPlaybackEngine.kt
core-audio/src/main/java/com/sonora/core/audio/usb/DirectUsbRuntime.kt
core-audio/src/main/java/com/sonora/core/audio/usb/DirectUsbSink.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbAccessState.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbAudioRouteManager.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbMusicSession.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbOpenReleaseTest.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbProbeConnection.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbVolumeController.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbVolumeState.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbVolumeWorker.kt
core-audio/src/test/cpp/uac_math_tests.cpp
core-audio/src/test/java/com/sonora/core/audio/usb/DirectUsbRuntimeTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbAccessStateTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbMusicSessionTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbVolumeTest.kt
docs/UAC_ENGINEERING_REVIEW.md
docs/UAC_U1_AUDIT.md
~~~

## U9–U15 · Pengujian tanpa DAC · 25 Desember 2026

**LEPAS IEM sebelum tes pertama.** Pada U3, FU 2 AB13X terbaca 0,0 dB. Periksa target awal −35 dB, ramp 20 ms dan volume media Android sebelum beralih rute. Hardware volume memerlukan pilihan eksplisit dan verifikasi. Jangan menaikkan gain demi menguji klaim bit-perfect.

Pengguna mengizinkan pengerjaan berlanjut setelah U8 dengan pengujian tanpa DAC. Persetujuan ini melanjutkan implementasi, sementara seluruh kotak uji perangkat keras U8 tetap terbuka. Batas pekerjaan yang terdefinisi pada master prompt dan lampiran adalah U15. [Tinjauan teknik, cara menguji dan proposal selector](docs/UAC_RELEASE_REVIEW.md) memuat prosedur U9–U15 dan syarat sebelum rilis.

### Hasil per tahap

| Tahap | Perubahan dan bukti otomatis | Belum terukur pada perangkat audio |
|---|---|---|
| U9 | Penghitung decoded, submitted, completed, discarded dan timeline, origin sesi dan posisi lagu per generasi. Integrasi FLAC menguji posisi, antisipasi lagu yang sama formatnya, pelepasan lookahead dan penolakan rate berbeda. Review menemukan Retry berpotensi memakai URI lama bila completion terakhir melewati batas track sebelum poll 100 ms. Snapshot akhir dan rekonsiliasi generasi kini memilih lagu yang sesuai. Dua cabang kondisi diuji. Preopen dibatasi ke FLAC lokal teridentifikasi agar probe jaringan tidak menahan pause. | Sinkronisasi lirik, scrub berat, gapless yang terdengar dan timeout nyata di batas lagu. |
| U10 | Unit memvalidasi topologi, interval dan kapasitas. C++ menguji paket rusak, hilang, outlier, kunci ulang, cancel saat prime parsial dan rate terfilter. Perubahan jumlah frame utuh per paket mengikuti feedback tanpa SRC. Worker memakai FD tunggal dan slot praalokasi. | Async IN pada DAC yang benar-benar memilikinya, drift dan suara selama 30–60 menit. |
| U11 | PlaybackInterruptionsTest 5/5 dan EngineCoordinatorTest 50/50 mencakup fokus, jeda, lease, rute, status Media3 saat menunggu USB, Retry dan pergantian backend. Setelah interupsi USB, Play harus diminta kembali. WakeLock memiliki batas waktu. | Layar mati 15 menit, alarm, panggilan, Battery Saver, pemulihan proses dan kebijakan HyperOS. |
| U12 | Vektor stereo asli sebelum encoding dibandingkan dengan hasil renderer melalui libFLAC dan ring I32. S16, S24 packed, S24 dalam 32, S32 dan pelebaran 16 ke 24 lulus. Mode DSP memeriksa gain, clipping, EQ dan reset. Bukti exact dibatasi pada paket hasil render yang memenuhi syarat, di luar transisi. | Transfer listrik, pemrosesan internal DAC, pengaruh knob, FU dan uji dengar. |
| U13 | UsbFrameClockTest 3/3, UsbTelemetryTest 3/3. Raw dan Overview membedakan sumber data, hitungan URB, error dan durasi musik. Regresi mencakup 16 URB masih aktif dengan 0 ms PCM ketika mengirim hening. Self-test skrip CPU dan PSS lulus. | Snapshot selama streaming revisi ini dan dua run nyata masing-masing 2 menit pada Direct USB dan Oboe. |
| U14 | UsbQuirksTest 4/4, profil sempit berbukti dengan tabel produksi kosong. UsbMusicSessionTest 29/29 termasuk 120 siklus mock bergantian attached dan detached, close dua kali, tanpa kontrol setelah close atau claim mic/HID. | Ulangi U2–U11 dengan DAC kedua dan kabel OTG pembanding. |
| U15 | Build dari clone terpisah, pemeriksaan checksum, lisensi dan atribusi, integrasi native, instalasi QA. Tidak ada penambahan libusb atau perubahan internal Oboe dan AudioTrack. DoP lama tetap diblokir. | Soak beberapa jam, replug berulang, tren resource saat memakai DAC, regresi keluaran fisik dan audit calon tag rilis. |

### Hasil build dan reproduksi

1. **Unit.** Build bertahap mencatat 498 tes hingga U12, 503 hingga U13 dan 508 hingga U14. Kesalahan kompilasi literal multiline Kotlin pada pengembangan sudah diperbaiki. Sesudah review batas track dan label antrean, pengulangan akhir terisolasi menghasilkan 294 tes app dan 217 core, 0 error, 0 gagal, 0 skip. Termasuk OutputNegotiationTest 9/9 dan StreamNegotiatorTest 13/13. Prototype NO-SOURCE. Total berdasarkan XML testDebugUnitTest.
2. **Native dan integrasi.** Windows x64 MSVC 2022 untuk UAC dengan AddressSanitizer serta tes primitif lulus. Tiga executable Android arm64 berjalan di 2312DRA50G lewat ADB nirkabel. Uji runtime terakhir menghasilkan 3.053.969 assertion, termasuk PCM referensi, pause/resume, seek, EOF, input terpotong/rusak, stall, 12 siklus lifecycle, FD dan thread. Pesan bitreader pendek berasal dari kasus input rusak. Simulasi URB dan tes FLAC berjalan tanpa membuka output audio.
3. **Build dan statis.** Checkpoint U8 `3f647cc637825ce4dc4136cba99c8d17fe93202e` → U9–U14 `fac5f0c44ae56da38dea8ef7f3d1be9c14ea988a` → koreksi `6cffc7640f489fbfbae14f506e881d3abfbf60a7` → pemeriksaan runtime U15 `16b92e964f97ec671f99bdd40289d67cda93cb7d`. Build pertama di clone bersih 102 detik, pengulangan dengan semua tugas setelah koreksi 55 detik. QA 11 detik. Peringatan mencakup layout URB GNU pada header legacy dan API Android deprecated. Diff diperiksa sebelum commit. Edit lokal terpisah pada usb_iso_out.h, UsbAudioRouteManager.kt dan UsbAudioProbeTest.kt serta cache .android-user/ dan .gradle-user/ tidak dimasukkan. Clone build hanya berisi sumber tercatat. Referensi ada di luar repo.
4. **Perangkat tanpa DAC.** Tanda tangan debug valid, paket `com.sonora.streamingqa` hanya arm64-v8a. Instalasi pembaruan sukses. SHA-256 lokal dan base.apk terpasang identik, `5790C9492F7D3BFFC34A0A25CD09259D6823649A419BB7B92FC377CB5590F02D`. Artefak lokal `app/build/outputs/apk/uac-u15/SONORA-U15-test.apk`. Path paket harian tetap sama. Tidak ada perintah Play.
5. **Belum diuji.** Tidak ada hasil DAC baru. Empat snapshot AudioFlinger U7 tetap bukti historis. Belum ada pengukuran mixer, volume, tombol, pemulihan driver, kebocoran transport live, speaker, 3,5 mm, Bluetooth atau audio analog di build ini. Rilis dan penggabungan selector resmi masih menunggu verifikasi fisik.

### Audit sumber dan perintah

Temurin 17.0.21.1, Gradle 8.13, SDK compile app 37 dan core 36, target app 36, NDK 27.2.12479018, CMake 3.22.1. Verifikasi terhadap checkout MagosVox `71d82fd14a1a93d28b0807c5744dfe901df9cf21` lulus untuk empat file sesudah pengecualian komentar atribusi, LICENSE dan NOTICE. U10 menghubungkan feedback.cpp ke library native, tanpa mengubah sumber vendor. [Verifier](scripts/verify-uac-sources.ps1) mencatat hash masing-masing. Git tree FLAC 1.5.0 `335965b6b63c42b3082b689e4c9dcd3643d578b7` dan Oboe 1.11.2 `2729f2d7c522d319071d8fc217d4855798f06978` adalah identitas pohon sumber SONORA. SHA-256 wrapper JAR `81a82aaea5abcc8ff68b3dfcb58b3c3c429378efd98e7433460610fecd7ae45f`. Arsip Gradle diunduh terpisah dari URL wrapper dan byte ZIP cocok dengan pin `20f1b1176237254a6fc204d8434196fa11a4cfb387567519c61556e8710aed78`. Pemeriksaan offline mencocokkan 165 artefak runtime debug eksternal unik dengan [snapshot QA](docs/UAC_QA_RUNTIME.sha256). Snapshot mencatat dependensi yang terpakai dan membantu mendeteksi perubahan selanjutnya. Penilaian distribusi final tetap terpisah.

Perintah host dijalankan dari checkout build bersih dengan ANDROID_HOME terisi. Gunakan Developer Command Prompt x64 untuk cl. Perintah executable Android dijalankan di direktori sementara dengan TMPDIR dan tiga fixture yang sama dengan U8. Verifikasi package, ABI dan tanda tangan sebelum memasang APK QA.

~~~text
./gradlew.bat testDebugUnitTest assembleDebug --console=plain --max-workers=4
./gradlew.bat testDebugUnitTest assembleDebug --rerun-tasks --console=plain --max-workers=4
cl /nologo /utf-8 /std:c++17 /EHsc /O2 /fsanitize=address /Zi /Icore-audio/third_party/MagosVox-libuac/native/src core-audio/src/test/cpp/uac_math_tests.cpp core-audio/third_party/MagosVox-libuac/native/src/packet_sizer.cpp core-audio/third_party/MagosVox-libuac/native/src/feedback.cpp /Fe:sonora_uac_tests.exe /link /STACK:8388608
sonora_uac_tests.exe
cl /nologo /utf-8 /std:c++17 /EHsc /O2 core-audio/src/main/cpp/native_tests.cpp /Fe:sonora_native_tests.exe /link /STACK:8388608
sonora_native_tests.exe
./sonora_uac_tests
./sonora_native_tests
./sonora_core_tests --usb-music
./sonora_core_tests test-16-44100.flac test-24-48000.flac test-24-96000.flac
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/profile-usb.ps1 -SelfTest
powershell.exe -NoProfile -ExecutionPolicy Bypass -File scripts/verify-uac-sources.ps1 -DistributionZip build/gradle-8.13-bin.zip
./gradlew.bat --offline -I scripts/uac-runtime-checksums.gradle :app:checkUsbQaRuntime :app:assembleDebug -PisolatedQa=true --max-workers=3 --console=plain
aapt dump badging SONORA-U15-test.apk
apksigner verify --print-certs SONORA-U15-test.apk
adb install -r SONORA-U15-test.apk
adb shell pm path com.sonora.streamingqa
adb shell sha256sum <path-base.apk>
git diff --check
git diff --cached --check
git diff --name-only 3f647cc HEAD
~~~

### Daftar perubahan U9–U15

Daftar kumulatif terhadap checkpoint U8. Tahap-tahap ini berbagi kode transport, router dan renderer.

~~~text
README.md
THIRD_PARTY_NOTICES.md
UAC_TEST_LOG.md
app/src/main/java/com/sonora/playback/EngineCoordinator.kt
app/src/main/java/com/sonora/playback/PlaybackInterruptions.kt
app/src/main/java/com/sonora/playback/PlaybackService.kt
app/src/main/java/com/sonora/playback/SonoraSessionPlayer.kt
app/src/main/java/com/sonora/ui/nowplaying/DirectUsbControls.kt
app/src/main/java/com/sonora/ui/nowplaying/SignalPathSheet.kt
app/src/test/java/com/sonora/playback/EngineCoordinatorTest.kt
app/src/test/java/com/sonora/playback/PlaybackInterruptionsTest.kt
core-audio/src/main/cpp/CMakeLists.txt
core-audio/src/main/cpp/core_runtime_tests.cpp
core-audio/src/main/cpp/engine.cpp
core-audio/src/main/cpp/usb_feedback.h
core-audio/src/main/cpp/usb_music_feed.h
core-audio/src/main/cpp/usb_music_renderer.h
core-audio/src/main/cpp/usb_packet_plan.h
core-audio/src/main/cpp/usb_tone.cpp
core-audio/src/main/cpp/usb_tone_queue.h
core-audio/src/main/java/com/sonora/core/audio/DeviceAudioProfileStore.kt
core-audio/src/main/java/com/sonora/core/audio/NativeEngine.kt
core-audio/src/main/java/com/sonora/core/audio/NativeFlacPlaybackEngine.kt
core-audio/src/main/java/com/sonora/core/audio/usb/DirectUsbRuntime.kt
core-audio/src/main/java/com/sonora/core/audio/usb/DirectUsbSink.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbAudioDescriptors.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbFeedback.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbFrameClock.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbMusicSession.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbQuirks.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbRatePlan.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbTelemetry.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbToneSetup.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbTransportFailure.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbVolumeController.kt
core-audio/src/main/java/com/sonora/core/audio/usb/UsbVolumeWorker.kt
core-audio/src/test/cpp/uac_math_tests.cpp
core-audio/src/test/cpp/usb_feedback_tests.h
core-audio/src/test/java/com/sonora/core/audio/usb/DirectUsbRuntimeTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbFeedbackTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbFrameClockTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbMusicSessionTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbQuirksTest.kt
core-audio/src/test/java/com/sonora/core/audio/usb/UsbTelemetryTest.kt
core-audio/third_party/MagosVox-libuac/UPSTREAM.md
docs/UAC_QA_RUNTIME.sha256
docs/UAC_RELEASE_REVIEW.md
scripts/profile-usb.ps1
scripts/uac-runtime-checksums.gradle
scripts/verify-uac-sources.ps1
~~~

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
