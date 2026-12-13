# Blueprint UI SONORA

SONORA memakai Jetpack Compose, Kotlin dan mesin audio C++. Seluruh lagu berasal dari koleksi lokal. Home, Library, Albums dan Search membaca katalog yang sama. Buka [roadmap](frontend-roadmap.md) untuk melihat status implementasi, hasil tes perangkat dan tangkapan layar.

## 1. Perilaku layar

| Layar | Perilaku yang dituju |
|---|---|
| Home | Top Picks memilih rilisan lokal, Recents menyajikan empat baris per halaman dan kartu mood memulai antrean dari koleksi. |
| Library | Tampilkan statistik Room, sumber lokal, playlist dan akses cepat ke riwayat. |
| Albums | Grid dua kolom dengan artwork dan label format. Bedakan album Hi-Res penuh dari album dengan kualitas campuran. |
| Album dan playlist | Gunakan gradasi warna artwork. Saat daftar bergulir, tombol Play tetap terlihat di antara kontrol atas. |
| Search | Kelompokkan hasil Room berdasarkan lagu, album, artis dan playlist. Filter membuka seluruh hasil kelompok terkait. |
| Now Playing | Cover memenuhi bagian atas. Metadata, seekbar, volume dan Signal Path mengikuti sesi aktif. |
| Queue | Tampilkan antrean di dalam player, izinkan drag dan gulir di tepi daftar, lipat kontrol saat pengguna menggulir. |
| Lyrics | Sorot baris atau kata sesuai waktu. Tampilkan Romaji, pilihan provider dan lirik tersimpan saat offline. |
| Replay | Hitung statistik tahunan dan sepanjang waktu dari riwayat pengguna. Sediakan pratinjau, simpan dan bagikan PNG. |
| Profile dan Settings | Gunakan profil lokal, kontrol audio, pengelola folder SAF dan pencadangan lokal. |

## 2. Desain dan navigasi

Gunakan latar hitam, teks putih, aksen emas dan huruf sans-serif. Gunakan angka tabular untuk waktu, statistik dan spesifikasi audio. Pertahankan warna [logo SONORA](../branding/sonora.svg) di Home dan ikon launcher. Uji kontras teks di atas sampel artwork terang, gelap dan monokrom.

Dock menggabungkan mini-player dan navigasi empat tab. Tangkap konten yang bergulir di bawahnya, sesuaikan kontras, lalu terapkan blur, refraksi, sorotan tepi dan bayangan. Lapisan hitam dengan opasitas 72% di belakang seluruh dock pernah menghalangi transparansi. Saat menguji rendering, periksa tulisan di atas artwork terang dan pastikan tekstur konten tetap terlihat.

| Parameter desain awal | Nilai |
|---|---|
| Radius blur kaca biasa dan buram | 8 dp dan 16 dp |
| Tinggi dan kekuatan lensa | 0,5 dan 0,5 |
| Ukuran maksimum lensa | 48 dp |
| Opasitas permukaan | 40% |
| Skala resolusi kaca biasa dan buram | 33% dan 25% |

Sesuaikan efek dengan dukungan perangkat. Gunakan lensa mulai API 33, blur mulai API 31 dan permukaan gelap pada versi lebih lama. Jaga ikon dan label tetap tajam di setiap versi.

## 3. Gerakan dan interaksi

Geser mini-player secara horizontal untuk berpindah satu lagu. Tarik ke atas untuk membuka player dan ke bawah untuk menutupnya. Spring meneruskan kecepatan terakhir saat jari dilepas. Saat arah gerakan dibalik, mulai dari posisi yang terlihat. Pertahankan titik awal dan akhir cover berdasarkan posisi thumbnail dan ruang kontrol yang terukur.

Gunakan spring untuk mengikuti progres mesin dan memberi efek elastis di ujung slider. Kirim posisi seek atau volume setelah jari dilepas. Saat menyeret lagu di Queue, perbarui urutan lokal selama drag. Validasi urutan sesi terbaru saat dilepas dan batalkan perpindahan jika antrean berubah.

Untuk lirik, pertahankan tata letak kata saat penekanan berubah. Gunakan satu animasi berbasis waktu untuk menggeser baris, lalu beri jeda kecil pada baris berikutnya. Durasi gerak mengikuti jarak waktu antarbaris, antara 150 dan 580 ms. Jeda bertambah 3,8% dari durasi untuk setiap baris berikutnya hingga lima baris. Setelah lima detik pemutaran tanpa sentuhan, geser kontrol ke bawah. Ketukan pertama mengembalikan kontrol tanpa memindahkan posisi lagu. Beri fokus pada baris aktif dan lunakkan baris lain. Saat pengguna menggulir, utamakan keterbacaan dan hentikan gulir otomatis sampai pengguna memilih untuk kembali. Tampilkan titik jeda untuk bagian instrumental dan simpan hasil Romaji per lagu dan provider.

## 4. Signal Path

Pisahkan evaluasi kualitas dari tampilan. Ambil codec, kedalaman bit, sample rate, kanal dan bitrate dari file. Tampilkan decoder, gain, backend keluaran dan format stream yang benar-benar dibuka. Untuk tahap terakhir gunakan rute fisik, sample rate yang dilaporkan, jenis mixer, XRuns dan starvations.

Contoh perbedaan antara stream aplikasi dan keluaran Android berikut hanya ilustrasi.

| Tahap | Contoh nilai |
|---|---|
| Source File | FLAC · 24-bit · 96 kHz · 3042 kbps · Stereo |
| Audio Engine & Stream | libFLAC 1.5.0 · Unity Gain 0,0 dB · Direct PCM · 24-bit Packed · 96000 Hz |
| Hardware Output | Wired Headphones · 48000 Hz · Platform Mixer · Android resampling · XRuns 0 · Starvations 0 |

Kesamaan sample rate sumber dan stream aplikasi belum membuktikan bypass mixer. Pisahkan konversi di pemutar dan konversi Android. Tandai informasi yang tidak dilaporkan perangkat.

## 5. Arsitektur

```mermaid
flowchart TD
    UI[Jetpack Compose] --> VM[PlayerViewModel]
    VM --> DB[Room]
    VM --> Lyrics[Lirik lokal dan cache provider]
    VM --> Connection[PlaybackConnection]
    Connection --> Session[PlaybackService dan SonoraSessionPlayer]
    Session --> Engine[EngineCoordinator]
    Engine --> Native[NativeFlacPlaybackEngine]
    Engine --> Media3[Media3]
    Native --> Decoder[DecoderCore dan ring buffer]
    Decoder --> Output[Oboe atau Direct PCM]
    Output --> Device[Android dan perangkat audio]
```

## 6. Batas integrasi

| Komponen | Tanggung jawab |
|---|---|
| `EngineCoordinator` | Menjaga satu mesin playback aktif dan mengelola posisi pemutaran. |
| `NativeFlacPlaybackEngine`, `DecoderCore` | Mendekode FLAC dan mengisi ring buffer. |
| `HardwareAudioProfiler`, `StreamNegotiator` | Mengenali kemampuan perangkat dan memilih format keluaran. |
| `PlaybackService`, `SonoraSessionPlayer` | Menangani pemutaran latar belakang, MediaSession dan notifikasi. |
| `LibraryDatabase`, `FlacLibraryScanner` | Menjaga koleksi, riwayat, playlist dan metadata folder SAF. |
| `JapaneseRomajiConverter`, `CachedLyricsEntity` | Menghasilkan transliterasi offline dan menyimpan lirik. |

Gunakan satu katalog dan satu sesi playback. Akun daring, streaming musik dan pemutar video berada di luar cakupan. Pengambilan lirik tambahan mengikuti pilihan pengguna.

## 7. Urutan dan tingkat kesulitan

| Fase | Pekerjaan | Prioritas |
|---|---|---|
| 1–2 | Kaca, renderer, navigasi dan mini-player | Utama |
| 3A–4B | Gesture, transisi cover, Now Playing dan palet | Utama |
| 5–7B | Slider, Queue, lirik dan Romaji | Tinggi |
| 8A–8B | Home, Library, Albums dan Search | Tinggi |
| 9–10B | Detail, Signal Path, Replay, Profile dan Settings | Sedang |
| 11 | RAM, GPU, waktu frame, baterai dan stabilitas audio | Wajib |
| 12A–12D | Transisi antartab, player, detail, lirik dan verifikasi akhir | Wajib |

Estimasi awal menempatkan pemilihan palet, ukuran cover dan jeda lirik pada tingkat rendah. Navigasi, mini-player, halaman katalog, slider, tampilan diagnostik, tata letak lirik dan Queue berada pada tingkat sedang. Renderer kaca, lensa seleksi, perpindahan player, waktu kata dan evaluasi kualitas audio memerlukan pengujian paling luas. Uji konflik gesture, pengguliran saat pergantian lagu dan penggunaan memori pada perangkat fisik.
