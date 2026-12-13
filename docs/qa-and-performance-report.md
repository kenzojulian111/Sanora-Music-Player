# SONORA 1.0 · Pengujian dan performa

13 Desember 2026 · Redmi Note 13 Pro 5G · [Perbandingan engine](engine-comparison.md) · [Kembali ke halaman unduh](../README.md)

**Hasil utama.** Ke-86 tes JVM dan Android lulus, begitu pula kedua program uji C++. Pada headset kabel dan speaker, sumber FLAC 24-bit/96 kHz melewati konversi ke 48 kHz. Waktu frame p95 membaik pada grid album. Mode fokus lirik masih tersendat dan belum mencapai target 120 Hz.

## Perangkat dan perangkat lunak

| Komponen | Konfigurasi |
|---|---|
| Perangkat | Redmi 2312DRA50G, SoC SM7435, ARM64, RAM yang dilaporkan kernel 7.476.696 KiB |
| Sistem | Android 16, API 36, HyperOS 3.0, layar 1220 × 2712, pengaturan 120 Hz |
| Katalog yang terlihat di Library | 219 lagu, 159 album, 101 artis, 1 folder, 0 album CUE. Filter Hi-Res menemukan 14 album. |
| Aplikasi | SONORA 1.0 (1), `com.sonora`. Jetpack Compose, Room 2.8.4, WorkManager 2.12.0, Media3 1.8.0 |
| Audio | C++17, libFLAC 1.5.0, Oboe 1.11.2, Direct PCM melalui AudioTrack |
| Build | Windows, JDK 17, Gradle 8.13, AGP 8.13.2, Kotlin 2.3.10, SDK 36, NDK 27.2.12479018, CMake 3.22.1 |

Pengujian aplikasi di Redmi memakai varian **debug**. Build rilis dibatasi ke ARM64 sesuai ABI pustaka native. APK rilis lulus pemeriksaan zipalign serta tanda tangan v2 dan v3. Tanda tangan debug di perangkat berbeda, jadi pengujian ini tidak mencakup pemasangan APK rilis di atas data pengguna.

## Tes otomatis

| Suite | Lulus | Gagal | Dilewati |
|---|---:|---:|---:|
| JVM core-audio | 16 | 0 | 0 |
| JVM app | 52 | 0 | 0 |
| [Instrumentasi Android](../app/src/androidTest/java/com/sonora/PlaybackUiTest.kt) | 18 | 0 | 0 |
| **Total** | **86** | **0** | **0** |

Seluruh tes instrumentasi selesai dalam 41,99 detik. Cakupan meliputi drag mini-player, interupsi animasi tab, seek, urutan Queue, tombol Play pada daftar, kontras, logo Hi-Res, pencarian, profil, pemilihan sumber lirik dan cache beberapa provider. Tes mode fokus memastikan ketukan pertama mengembalikan kontrol tanpa mengubah waktu putar. Sebagian kasus memakai data contoh.

Build Gradle dan lint berhasil. Lint aplikasi melaporkan **0 error dan 19 peringatan** pada konfigurasi ARM64, termasuk saran pembaruan dependensi, target SDK, dukungan ChromeOS x86_64, KAPT dan pemeriksaan layanan MediaSession yang diekspor.

Dua program native berikut dijalankan terpisah melalui ADB dari build RelWithDebInfo untuk ARM64. Jumlah pemeriksaan internal tidak ditambahkan ke angka 86.

- [sonora_native_tests](../core-audio/src/main/cpp/native_tests.cpp) lulus. Satu juta sampel mengalir berurutan melalui ring buffer, termasuk pengujian batas indeks, 1.000 reset, format PCM dan kebijakan fallback.
- [sonora_core_tests](../core-audio/src/main/cpp/core_runtime_tests.cpp) lulus dengan 2.960.822 pemeriksaan saat dijalankan. Tiga FLAC uji berdurasi 30 detik memakai format 16/44,1, 24/48 dan 24/96. Uji mencakup 100 seek dengan target interval 30 ms saat konsumen membaca ring, 50 siklus buka/siapkan berikutnya/tutup bergantian, perbandingan PCM referensi, transisi tanpa jeda, file kosong, terpotong, rusak dan pipa macet. Jumlah deskriptor dan thread kembali ke keadaan awal. Konsumen di tes ini mensimulasikan keluaran, sehingga hasilnya tidak mengukur latensi fisik DAC.

## Perbandingan engine di Redmi

Kedua mode memakai proses SONORA yang sama di latar belakang, layar menyala, kabel USB tersambung, headset kabel aktif. Masukan berupa FLAC stereo 24-bit/96 kHz berdurasi 30 detik dengan amplitudo rendah. Setiap putaran membuka ulang file, menunggu pemanasan sekitar 4 detik, mengukur proses sekitar 8,2 detik dan membaca PSS. Urutan A–B–B–A–A–B mengurangi pengaruh urutan pengujian. A memakai Auto dengan libFLAC dan Sinc64, B memakai Force Media3. Posisi putar bertambah di semua jendela pengukuran.

| Mode | CPU median, ekuivalen satu inti | Rentang CPU | Median PSS | Rentang PSS |
|---|---:|---:|---:|---:|
| A · libFLAC → Sinc64 → Direct PCM 48 kHz | 35,90% | 23,71–38,23% | 152,3 MiB | 150,7–164,5 MiB |
| B · Media3 ExoPlayer | 28,76% | 27,72–29,31% | 163,3 MiB | 153,4–172,3 MiB |

Dalam pengamatan singkat ini, median CPU proses lebih rendah dengan Media3. Median PSS lebih rendah pada jalur native. Kedua rentang bertumpang tindih. Waktu CPU mencakup proses aplikasi, termasuk konversi 96 → 48 kHz di jalur native. Pekerjaan di layanan codec dan mixer sistem berada di luar proses. Tiga sampel per mode belum memadai untuk menyimpulkan efisiensi daya, performa decoder secara terpisah atau kualitas suara.

<details>
<summary>Data enam putaran dan cara menghitung</summary>

| Urutan | Detik | Tick CPU | PSS (KiB) |
|---|---:|---:|---:|
| A1 | 8,141 | 193 | 168398 |
| B1 | 8,188 | 240 | 176447 |
| B2 | 8,188 | 227 | 167202 |
| A2 | 8,218 | 295 | 155914 |
| A3 | 8,187 | 313 | 154309 |
| B3 | 8,172 | 235 | 157040 |

CPU = 100 × Δ(utime + stime) / (CLK_TCK × detik), diambil dari /proc/PID/stat melalui run-as pada build debug. Perangkat melaporkan 100 tick/detik. Durasi berasal dari jam monotonic di host dan termasuk latensi ADB. PSS berasal dari TOTAL PSS pada dumpsys meminfo, dibagi 1.024 untuk MiB. Angka CPU menggunakan durasi sebelum pembulatan. Sampel UI aktif tidak dicampur dengan uji latar belakang.

</details>

## Audio dan stabilitas

- [Signal Path di speaker](screenshots/sonora-v1-signal-redmi.png) memperlihatkan FLAC stereo 24-bit/96 kHz, 3.481 kbps. Klien Direct PCM menerima 24-bit packed pada 48 kHz dengan gain 0 dB. Laju fisik DAC tidak dilaporkan. Penghitung XRuns, kekurangan data dan galat dekode menunjukkan nol pada saat pemotretan.
- Di headset kabel, ketiga putaran native memakai AudioTrack 48 kHz dan melaporkan nol underrun serta kekurangan data saat diperiksa. Penghitung ring native tidak tersedia pada Media3. Pada lagu 96 kHz dengan lirik, seek ke 180.753 ms menghasilkan posisi awal 17.352.288 frame. Saat dijeda di 211.433 ms, penghitung underrun, kekurangan data dan galat dekode tetap nol.
- Pada pengujian terdahulu, [AudioFlinger](redmi-audio-validation.md) menempatkan sesi 96 kHz di mixer 48 kHz. [Profil direct_pcm](hal-direct-pcm-inspection.md) di kebijakan audio tidak membuktikan jalur tersebut diberikan kepada aplikasi. Bukti saat ini belum menunjukkan bypass pada jack 3,5 mm, DAC USB atau DAP.
- Dalam satu pengamatan aplikasi di latar belakang, posisi MediaSession bertambah dari 111.320 menjadi 141.360 ms. Wake lock audio aktif. Layar tetap menyala, sehingga hasil ini belum mengukur baterai atau aktivitas Compose saat layar terkunci.

## Waktu buka dan kelancaran UI

Dua peluncuran dingin versi baru melalui `am start -W` mencatat TotalTime 1.822 dan 1.827 ms, dibanding 2.083 ms pada satu pengukuran awal. Ini waktu peluncuran Activity. Library tampil dari katalog tersimpan. Tidak terlihat pekerjaan pemindaian SONORA saat diperiksa. Pemindaian awal otomatis [memerlukan katalog kosong dan folder tersimpan](library-and-gapless-engine.md).

Setelah pemanasan, reset `dumpsys gfxinfo com.sonora` untuk setiap skenario. Uji tab melewati Home → Library → Albums → Search → Home tiga kali. Uji album berisi lima pasang gulir naik dan turun, masing-masing 400 ms. Pengamatan mode fokus memakai bagian akhir lagu yang sama selama sekitar 13 detik setelah kontrol menghilang.

| Skenario debug | Frame tersendat / total | Jank lama | Frame p50 / p90 / p95 / p99 (ms) | GPU p95 | PSS |
|---|---:|---:|---:|---:|---:|
| Tab awal | 0 / 1848 | 48,16% | 13 / 22 / 29 / 48 | 10 ms | 243,0 MiB |
| Tab setelah revisi | 0 / 1770 | 53,22% | 11 / 19 / 26 / 53 | 6 ms | 247,3 MiB |
| Grid album awal | 0 / 1820 | 17,25% | 12 / 15 / 16 / 18 | 10 ms | 277,7 MiB |
| Grid album setelah revisi | 0 / 1986 | 24,87% | 10 / 12 / 13 / 16 | 7 ms | 283,6 MiB |
| Lirik awal | 107 / 536 (19,96%) | 87,31% | 25 / 38 / 46 / 61 | 21 ms | — |
| Lirik setelah revisi | 25 / 322 (7,76%) | 77,64% | 17 / 44 / 48 / 57 | 25 ms | 248,1 MiB |

Angka jank Android modern dan legacy memakai definisi berbeda. Nol pada penghitung modern tidak menjamin semua frame selesai dalam 8,33 ms. **Target p95 ≤ 8 ms belum tercapai.** Di lirik, proporsi frame tersendat menurun sementara p95 naik dari 46 ke 48 ms. Suhu, proses latar, jumlah frame yang dirender, rute audio dan kondisi perangkat tidak dikunci. Data ini merupakan sampel pada satu ponsel, bukan prediksi untuk seluruh perangkat atau build rilis.

## Mengulang pemeriksaan

Dari akar proyek, jalankan dengan JDK 17. Gunakan `gradlew.bat` di Windows.

~~~sh
./gradlew :core-audio:assembleDebug :core-audio:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
adb shell am instrument -w com.sonora.test/androidx.test.runner.AndroidJUnitRunner
adb shell am start -W com.sonora/.MainActivity
adb shell dumpsys gfxinfo com.sonora reset
# Ulangi satu skenario UI sebelum mengambil hasil.
adb shell dumpsys gfxinfo com.sonora
adb shell dumpsys meminfo com.sonora
~~~

Instrumentasi memerlukan APK debug dan APK tes terpasang pada perangkat pengujian. Gunakan [prosedur perbandingan engine](engine-comparison.md) untuk menguji pemutar lain dengan konfigurasi yang setara.
