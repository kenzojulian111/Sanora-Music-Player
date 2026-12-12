# Redmi: validasi Exclusive dan jalur output 96 kHz

12 Desember 2026 (timestamp perangkat). Lingkup: pengujian ulang FLAC 24/96 dengan Force Shared OFF dan inspeksi stream/mixer/HAL. Application shell dan pipeline audio tidak diubah.

## A. Hasil terverifikasi

ADB `18c5350e`: status `device`, model `2312DRA50G`, Redmi Note 13 Pro 5G, Android 16/API 36, build `OS3.0.303.0.WNRIDXM`. Instalasi APK diagnostik melalui `adb install -r`: **Success**. Activity/service berjalan, tidak ditemukan crash dalam log pengujian. Pengguna mengonfirmasi suara terdengar ("terdengar kok"); ini pemeriksaan pendengaran, bukan pengukuran fidelity.

Fixture proyek `tools/fixtures/test-24-96000.flac`: nada sintetis stereo, 30 detik/2.880.000 frame. Percobaan pertama ENOENT karena fixture belum ada di filesDir aplikasi; setelah disalin melalui run-as, pemutaran berhasil. Ini kegagalan lokasi file awal, bukan decoder/output.

Launcher memakai `--ez shared false`; log native membuktikan request Exclusive. [Dump UI](device-logs/exclusive-96-ui.xml) juga menunjukkan checkbox `checked="false"`. Hasil tidak diasumsikan hanya dari tampilan checkbox.

| Lapisan | Requested / sumber | Aktual |
| --- | --- | --- |
| Source STREAMINFO | FLAC 24-bit/96.000 Hz/stereo | 24-bit/96.000 Hz/2 kanal |
| Decoder PCM / ring | Signed I32, bit sumber rata kiri, interleaved stereo | I32, unity gain, tanpa DSP/SRC aplikasi |
| Stream Oboe/AAudio | Exclusive, 96.000 Hz, I32, stereo, LowLatency | **Shared, 96.000 Hz, I32, stereo, performance None** |
| Hardware getter AAudio | Tidak dipaksakan ulang | **48.000 Hz, I24, 2 kanal** |
| Mixer AudioFlinger aktif | Bukan request aplikasi | **48.000 Hz, PCM_FLOAT, stereo** |
| Batas output framework ke HAL | Bukan pengukuran DAC | **48.000 Hz, PCM_24_BIT_PACKED, stereo** |
| Endpoint fisik / clock DAC | Tidak diukur | **Belum diketahui secara independen** |

I24 adalah container packed 24-bit yang dilaporkan platform, bukan bukti seluruh precision sumber tetap utuh setelah mixing, gain, dan efek vendor.

Run awal memakai wired headset ID `2068` (h2w), session `18745`, track `1948`. Run dengan tambahan hardware getter memakai speaker ID `3`; rute berubah di antara run. Keduanya memberi Shared/96 kHz/I32 dan menggunakan output mixer 13/48 kHz. Tidak dianggap satu rute yang tetap.

Run akhir speaker: PID `11037`, UID `10398`, session `18785`, track `1951`, port `2086`. Track SONORA 96 kHz/I32 aktif terletak pada thread `AudioOut_D`, I/O handle `13`, tipe MIXER, sample rate 48 kHz. Bukti: [AudioFlinger akhir](device-logs/exclusive-96-final-audioflinger.txt). Korelasi wired headset: [policy awal](device-logs/exclusive-96-policy.txt), [AudioFlinger awal](device-logs/exclusive-96-audioflinger.txt).

Run lengkap 30 detik: Started selama playback, XRuns stream 0, starvation callback 0, decodeError 0, disconnected 0. Akhir file menghasilkan eof=1, state Stopped, service melaporkan endpoint dilepas dan `AAudioStream_close` mengembalikan 0. Activity tetap hidup. Lihat [log akhir](device-logs/exclusive-96-final-logcat.txt). Counter global FastMixer mencakup sejarah sistem, bukan XRuns stream SONORA.

## B. Request yang tidak dipenuhi

- **Exclusive tidak diberikan pada konfigurasi dan rute yang diuji.** Open mengembalikan AAUDIO_OK, tetapi actual sharing Shared. Pesan fallback: `Endpoint returned Shared despite Exclusive request`; exclusive error: `none`.
- Ini downgrade pada successful open, bukan kegagalan open yang memicu explicit retry Shared oleh aplikasi. Cabang retry setelah open error belum diverifikasi oleh run ini.
- Performance LowLatency tidak diberikan; actual None.
- 96 kHz dipertahankan pada stream client, tetapi tidak pada batas keluaran framework/HAL yang dilaporkan.

## C. Belum diuji / belum dapat disimpulkan

Clock DAC, precision efektif analog, loopback bit comparison, kualitas filter resampler, clipping/noise/distorsi, dan pemrosesan internal HAL/DSP vendor setelah batas yang dilaporkan belum diukur. Tidak ada klaim bit-perfect, bypass AudioFlinger, atau output fisik 96 kHz.

Hasil 96 kHz/I32 tidak membuktikan Exclusive mustahil pada semua rate/format/rute. Matriks 16/44,1, 24/48, transisi rate, focus interruption, background endurance dan disconnect/recovery tidak diuji ulang dalam lingkup investigasi ini. Pause/resume belum tersedia dalam prototype.

## D. Batasan HAL dan interpretasi diagnostik

Primary output hint 48 kHz dan AudioDeviceInfo rates `[48000]` menggambarkan informasi route/profile. Stream client Shared dapat menerima rate lain dan kemudian dicampur framework pada rate output. Karena itu 96 kHz client dan 48 kHz output tidak bertentangan.

Hardware getter AAudio merupakan laporan platform, bukan alat ukur endpoint fisik; 0/Unspecified berarti unavailable. Mixer tidak tersedia lengkap melalui API publik aplikasi biasa. Diagnosis memakai korelasi track aktif dari dumpsys media.audio_flinger dan media.audio_policy.

[Dumpsys AAudio akhir](device-logs/exclusive-96-final-aaudio.txt) tidak menunjukkan endpoint MMAP Exclusive/Shared, sedangkan track terlihat pada AudioFlinger. Ini konsisten dengan jalur AAudio melalui AudioTrack/mixer, bukan bypass. Alasan internal vendor untuk tidak memberikan Exclusive tidak diekspos oleh successful open; tidak ada kode error yang dapat diklaim.

## E. Exclusive pada perangkat

**Tidak diberikan** untuk request AAudio Exclusive/LowLatency dengan I32/96 kHz pada wired headset dan speaker yang diuji. Actual diverifikasi setelah open. Properti MMAP, setting keamanan, route, dan efek perangkat tidak diubah otomatis.

## F. Retensi sample rate sumber

Source 96.000 Hz = requested stream 96.000 Hz = actual stream 96.000 Hz. Mixer dan laporan hardware/HAL 48.000 Hz. Retensi rate hanya terbukti sampai antarmuka stream client.

## G. Konversi downstream

Track I32/96 kHz aktif berada di mixer Float/48 kHz dengan keluaran HAL packed I24/48 kHz. Ini bukti konfigurasi kuat **resampling 96 -> 48 kHz pada jalur framework/mixer**, beserta konversi format downstream. Input/output konfigurasi efek session SONORA juga 48 kHz Float. Tidak berarti DAC berjalan 96 kHz. Filter yang dipakai dan tambahan resampling di dalam HAL tidak diukur.

Dump menunjukkan efek vendor enabled, termasuk MiSound dan Volume listener for Music. Efek ini tidak diubah; besarnya perubahan sinyal oleh efek vendor belum diukur. Tidak ditambahkan EQ, DSP, normalisasi, SRC manual atau perubahan gain ke SONORA.

## Perubahan dan build

- `prototype/src/main/cpp/engine.cpp`: requested rate/kanal ditampilkan eksplisit; ditambahkan getHardwareSampleRate/getHardwareChannelCount/getHardwareFormat serta label batas inspeksi mixer. Semua pembacaan di jalur diagnostik, bukan callback realtime.
- Laporan ini dan bukti lokal `docs/device-logs/`. Application shell dan dependency tidak diubah: Oboe 1.11.2, libFLAC 1.5.0, NDK r27c, CMake 3.22.1.
- Native library direbuild CMake dan APK dipaketkan ulang; label hardware baru terverifikasi setelah instalasi. Build incremental pertama masih memakai binary lama; run itu tidak digunakan untuk mengklaim getter hardware.
- `gradlew.bat assembleDebug :prototype:lintDebug --console=plain`: **BUILD SUCCESSFUL in 20s**, 89 actionable tasks, 3 executed/86 up-to-date, termasuk kedua application module. Lint prototype: **0 errors, 7 warnings** yang sudah ada. Build awal juga mencatat warning versi SDK XML tools. [Log build akhir](device-logs/final-build.txt).
- APK: `prototype/build/outputs/apk/debug/prototype-debug.apk`, 13.343.178 byte; SHA256 `32C089915FD61D4083F9D50CD5E07F35F59E66F2D63C40635A662960E11C78C4`.

Rekomendasi: pertahankan pemisahan source/client/platform hardware; tampilkan Shared dan downstream 48 kHz transparan. Jangan menambah SRC/DSP untuk menyamarkan perbedaan. Lakukan loopback dan matriks rute/format terkontrol sebelum klaim fidelity lebih lanjut. Pengujian berhenti di sini; engine belum diintegrasikan ke UI utama. Laporan native-prototype-validation.md sebelumnya adalah riwayat build awal; laporan ini memperbarui status instalasi dan subset pengujian perangkat tersebut.
