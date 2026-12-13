<p align="center">
  <img src="branding/sonora.svg" alt="Logo SONORA" width="112">
</p>
<h1 align="center">SONORA</h1>
<p align="center">Pemutar FLAC lokal untuk Android dengan lirik sinkron, Romaji, dan rincian jalur audio.</p>
<p align="center">
  <strong><a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/download/v1.0/SONORA-v1.0.apk">Unduh SONORA 1.0 untuk Android · APK</a></strong><br>
  Android 8.0+ · ARM64 · 29,2 MiB · GPL v3
</p>
<p align="center">
  <a href="https://github.com/kenzojulian111/Sanora-Music-Player/releases/tag/v1.0">Catatan rilis dan SHA-256</a> ·
  <a href="docs/qa-and-performance-report.md">Hasil pengujian</a> ·
  <a href="docs/engine-comparison.md">Perbandingan pemutar</a>
</p>

| Home | Now Playing | Fokus lirik | Signal Path |
|:---:|:---:|:---:|:---:|
| ![Pilihan album dan lagu lokal](docs/screenshots/sonora-v1-home-redmi.png) | ![Lagu FLAC 24-bit pada player](docs/screenshots/sonora-v1-player-redmi.png) | ![Lirik Jepang dan Romaji](docs/screenshots/sonora-v1-lyrics-redmi.png) | ![Sumber 96 kHz dan keluaran 48 kHz](docs/screenshots/sonora-v1-signal-redmi.png) |

Tangkapan layar dari Redmi Note 13 Pro 5G. Buka gambar untuk melihat detail. Lihat juga [grid album](docs/screenshots/sonora-phase8-albums-redmi.png) dan [pencarian](docs/screenshots/sonora-phase8-search-redmi.png).

## Mulai mendengarkan

1. Unduh **SONORA-v1.0.apk** melalui tautan di atas. Buka berkas di Android dan ikuti petunjuk pemasangan. Pilih berkas APK jika membuka halaman Releases.
2. Buka **Library → Local folders (SAF)**. Tambahkan folder musik dan izinkan akses. SONORA menyimpan indeks di perangkat untuk pembukaan berikutnya.
3. Pilih lagu dan ketuk pemutar kecil di bawah layar. Ketuk badge di bawah seekbar untuk melihat format sumber, stream aplikasi, dan keluaran yang dilaporkan Android.

Jika sudah memakai build debug dengan tanda tangan berbeda, Android akan menolak pembaruan langsung. Sebelum beralih, ekspor playlist dan riwayat melalui Settings. Menghapus aplikasi menghapus data lokal. Setelah memasang rilis, beri akses folder lagi dan pulihkan cadangan JSON.

## Fitur

- **Koleksi lokal** — cari judul, album, artis dan genre. Buka album CUE, tandai favorit, susun antrean dan lihat statistik tahunan atau sepanjang waktu di Replay.
- **Audio** — libFLAC untuk FLAC, dengan Direct PCM melalui AudioTrack atau AAudio melalui Oboe. Mode Auto menyesuaikan format dengan keluaran yang terdeteksi. Media3 menangani format lain yang didukung. Transisi tanpa jeda memerlukan format yang cocok.
- **Lirik** — baca tag atau berkas .lrc, tampilkan Romaji secara offline dan simpan lirik per sumber. Saat musik diputar, kontrol turun setelah lima detik tanpa sentuhan. Ketuk sekali untuk mengembalikannya tanpa menggeser lagu.
- **Privasi** — pemutaran musik lokal tidak membutuhkan akun. Pencarian lirik daring opsional mengirim metadata pencarian seperti judul dan artis ke layanan yang dipilih. Musik tetap berada di perangkat.

**Logo Hi-Res** menandai FLAC minimal 24-bit dan 96 kHz. Label MIX berarti hanya sebagian lagu dalam album yang memenuhi syarat. Di Redmi yang diuji, sumber 96 kHz diputar melalui klien 48 kHz pada speaker dan headset kabel. Periksa Signal Path untuk melihat konversi yang terjadi pada perangkat Anda.

## Pengujian di Redmi

| Pengukuran | Hasil |
|---|---|
| Redmi 2312DRA50G · Android 16 · HyperOS 3 | 219 lagu, 159 album, 101 artis |
| Tes JVM dan instrumentasi | 86 lulus, 0 gagal, 0 dilewati |
| Dua program uji C++ | Lulus, termasuk 100 seek cepat dan 50 pergantian file |
| Peluncuran dingin · build debug | 1.822 dan 1.827 ms |
| Waktu frame p95 · build debug | 13 ms di grid album, 26 ms saat berpindah tab, 48 ms di lirik |
| Stabilitas audio saat diperiksa | 0 underrun, 0 kekurangan data dan 0 galat dekode pada jalur native |

**Batas versi 1.0** — hanya ARM64. Animasi lirik masih tersendat pada sebagian frame. Driver USB mandiri, keluaran DSD/DoP dan kontrol volume hardware USB belum tersedia. Dukungan bit-perfect bergantung pada perangkat, rute dan kebijakan Android.

[Hasil lengkap dan kondisi pengujian](docs/qa-and-performance-report.md) mencakup pengukuran CPU dan memori libFLAC versus Media3 pada file FLAC yang sama. [Perbandingan dengan UAPP, Neutron dan Poweramp](docs/engine-comparison.md) membahas driver USB, DSP dan batas setiap jalur berdasarkan dokumentasi pengembang. Ketiga aplikasi tersebut belum diukur di perangkat yang sama.

## Membangun dari source

Gunakan JDK 17, Android SDK 36, Build Tools 35.0.0, NDK 27.2.12479018 dan CMake 3.22.1. Atur lokasi SDK melalui ANDROID_HOME atau local.properties. Pada Windows ganti ./gradlew dengan gradlew.bat.

~~~sh
./gradlew :app:assembleDebug :core-audio:testDebugUnitTest :app:testDebugUnitTest :app:lintDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
~~~

Untuk membuat APK rilis sendiri, jalankan `./gradlew :app:assembleRelease` lalu tanda tangani dengan kunci Anda. Kunci rilis resmi disimpan di luar repositori.

| Modul | Fungsi |
|---|---|
| [:app](app) | Compose, Room, SAF dan [MediaSession](docs/app-session-integration.md) |
| [:core-audio](core-audio) | [Decoder dan keluaran audio](docs/core-audio-architecture.md), JNI dan [negosiasi format](docs/universal-audio-architecture.md) |
| [:prototype](prototype) | Aplikasi diagnostik terpisah untuk pengujian native |

[Lirik, pustaka dan gapless](docs/library-and-gapless-engine.md) · [Desain UI](docs/sonora-blueprint.md) · [Tahapan dan pengujian UI](docs/frontend-roadmap.md) · [Logo SVG](branding/sonora.svg)

## Lisensi dan kontribusi

SONORA menggunakan [GNU GPL v3](LICENSE). Lisensi komponen lain tercantum di [Third-party notices](THIRD_PARTY_NOTICES.md). Saat melaporkan masalah, sertakan model perangkat, versi Android, format sumber serta backend aktif. Hindari menyertakan koleksi pribadi atau log perangkat mentah.
