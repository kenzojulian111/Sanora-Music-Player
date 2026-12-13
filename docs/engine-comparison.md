# SONORA, UAPP, Neutron, Poweramp dan Media3

**Apa yang terjadi saat memutar FLAC 24-bit/96 kHz?** Di Redmi Note 13 Pro 5G yang diuji, SONORA membuka berkas dengan libFLAC, lalu mengubah laju sampel menjadi 48 kHz untuk speaker. Pengguna bisa melihat perubahan ini di **Now Playing → Signal Path**. Untuk DAC USB yang perlu dikendalikan langsung oleh aplikasi, UAPP dan Poweramp menyediakan pilihan driver tersendiri.

## Perbandingan jalur audio

Baris SONORA merujuk pada kode versi 1.0. Tautan lainnya mengarah ke dokumentasi pengembang. Fitur setiap aplikasi dapat berubah antarversi dan bergantung pada perangkat.

| Pemutar atau komponen | Cara audio mencapai perangkat | Kelebihan dan batas praktis |
|---|---|---|
| [SONORA v1.0](../core-audio/src/main/java/com/sonora/core/audio/NativeFlacPlaybackEngine.kt) | libFLAC → penyangga PCM → AudioTrack atau AAudio melalui Oboe. Mode Auto memilih format sesuai kemampuan yang dilaporkan Android. | Cocok untuk koleksi FLAC lokal, album CUE, lirik tersimpan dan pemeriksaan jalur audio. Belum ada driver USB mandiri atau keluaran DSD/DoP. |
| [USB Audio Player PRO (UAPP)](https://www.extreamsd.com/index.php/products/usb-audio-player-pro) | Driver USB milik eXtream dapat mengirim audio langsung ke DAC. Driver HiRes internal tersedia untuk perangkat tertentu. | Menarik untuk DAC eksternal dan DSD. Hasil pada jack 3,5 mm bergantung pada dukungan driver internal untuk ponsel tersebut. |
| [Neutron Music Player](https://neutroncode.com/apps/player) | Mesin Neutron HiFi memproses audio dengan presisi 32/64 bit dan mendukung keluaran USB langsung. | Cocok untuk EQ parametrik, crossfeed, DSD dan koleksi di NAS. Efek aktif mengubah sampel dan menambah pekerjaan pemrosesan. |
| [Poweramp](https://powerampapp.com/) | Pilihan keluaran mencakup AAudio, Hi-Res dan USB Exclusive Driver. | Preset EQ per perangkat dan kontrol volume DAC tersedia pada konfigurasi yang mendukungnya. Mode Perfect Bit Perfect melewati EQ, volume digital dan efek. |
| [Media3 ExoPlayer](https://developer.android.com/media/media3/exoplayer/supported-formats) | Komponen pemutaran Android. SONORA memakainya untuk format lain dan bisa memilihnya khusus untuk membandingkan FLAC. | Mendukung banyak format sesuai decoder yang tersedia. Dalam [integrasi SONORA](../core-audio/src/main/java/com/sonora/core/audio/Media3FallbackEngine.kt), posisi frame diperkirakan dari waktu putar dan penghitung penyangga native tidak tersedia. |

**Direct PCM** di SONORA berarti aplikasi menulis PCM ke AudioTrack. Android masih memilih jalur keluaran. Menurut [dokumentasi Android 14](https://source.android.com/docs/core/audio/preferred-mixer-attr), pengaturan mixer `BIT_PERFECT` bersifat opsional dan khusus untuk USB. SONORA [memeriksa preferensi mixer dan perangkat yang aktif](../core-audio/src/main/java/com/sonora/core/audio/DirectPcmAudioOutput.kt). Logo Hi-Res pada album menjelaskan berkas sumber. Untuk membuktikan sampel sampai ke DAC tanpa perubahan, diperlukan pengujian digital terpisah.

## Performa di Redmi

Pada headset kabel yang sama, pengujian FLAC 24-bit/96 kHz di latar belakang menghasilkan angka berikut. Setiap mode dijalankan tiga kali dengan jendela ukur sekitar 8,2 detik.

| Jalur dalam SONORA | Median CPU proses, setara satu inti | Median PSS |
|---|---:|---:|
| libFLAC, Sinc64 dan AudioTrack 48 kHz | 35,90% | 152,3 MiB |
| Media3 ExoPlayer | 28,76% | 163,3 MiB |

Media3 mencatat median CPU aplikasi lebih rendah, sementara jalur native memakai lebih sedikit memori pada median. Rentang pengukuran saling tumpang tindih. Beban layanan codec Android di luar proses tidak dihitung. Lihat [keenam putaran](qa-and-performance-report.md) sebelum menafsirkan hasil.

Hasil berikut berasal dari pengujian SONORA pada Redmi 2312DRA50G, Android 16. Pengamatan prototipe dan aplikasi memakai versi berbeda, sehingga tabel ini menunjukkan **di mana konversi terjadi**.

| Skenario dengan FLAC 24-bit/96 kHz | Laju dari aplikasi | Temuan |
|---|---|---|
| Prototipe AAudio, mode Shared | 96 kHz, I32 | Android melaporkan 48 kHz pada keluaran. Selama 30 detik, penghitung XRun, kekurangan data dan galat dekode tetap nol. |
| Prototipe AudioTrack, PCM 24-bit packed | 96 kHz | AudioFlinger menempatkan sesi pada mixer 48 kHz meskipun Android mengiklankan profil 96 kHz. |
| SONORA 1.0, build debug, speaker | 48 kHz, Direct PCM | SONORA melakukan konversi dengan Sinc64. Saat diperiksa, penghitung underrun, kekurangan data dan galat dekode menunjukkan nol. |

[Filter Sinc64](../core-audio/src/main/cpp/resampler_64.h) memakai perhitungan presisi ganda saat laju masukan dan keluaran berbeda. Pada laju yang sama, SONORA melewati filter tersebut. Presisi perhitungan 64 bit tidak menunjukkan kedalaman bit DAC.

[Laporan pengujian](qa-and-performance-report.md) memuat waktu buka, kelancaran antarmuka dan penggunaan memori. UAPP, Neutron dan Poweramp belum menjalani uji yang sama. Data ini belum cukup untuk menentukan aplikasi tercepat, paling hemat baterai atau paling akurat.

## Cara mengulang perbandingan

1. Pakai satu ponsel, versi sistem dan koleksi yang sama. Uji berkas 16-bit/44,1 kHz dan 24-bit/96 kHz pada speaker, jack dan DAC USB secara terpisah. Catat versi aplikasi, suhu awal dan perangkat keluaran.
2. Nonaktifkan EQ, ReplayGain, crossfade dan efek. Samakan level keluaran. Untuk membandingkan dua mesin dalam SONORA, putar ulang berkas yang sama setelah mengganti **Settings → Engine routing mode** antara **Auto** dan **Force Media3**. Periksa jalur yang aktif di Signal Path.
3. Lakukan satu pemanasan lalu lima pengulangan bergantian per konfigurasi. Catat median dan rentang waktu dari menekan Play sampai suara pertama, waktu CPU selama lima menit pemutaran, memori PSS dan jumlah gangguan audio. Tandai penghitung yang tidak tersedia sebagai *tidak tersedia*.
4. Untuk jalur Android, cocokkan ID sesi aktif dengan `dumpsys media.audio_flinger` dan `dumpsys media.audio_policy`. Untuk driver USB mandiri, periksa indikator laju pada DAC atau rekam keluaran digital. Pisahkan hasil ini dari uji animasi antarmuka.
