# SONORA · Roadmap UI Android

[Blueprint UI](sonora-blueprint.md) menetapkan perilaku tiap layar dan batas integrasinya dengan pemutar lokal. Tabel ini mencatat implementasi sejak 13 Desember 2026. Hasil pengujian perangkat dicatat per fase di bawah.

## Roadmap per phase

| Phase | Fokus | Status |
|---|---|---|
| 1 | Liquid Glass dan backdrop renderer | Selesai |
| 2 | Floating navigation dan mini-player | Selesai |
| 3A | Gesture player, spring dan kecepatan lepas | Selesai |
| 3B | Transisi cover mini-player ke Now Playing dan kembali | Selesai |
| 4A | Layout Now Playing dan tipografi | Selesai |
| 4B | Latar dinamis, palet dan gradasi artwork | Selesai |
| 5 | Seekbar elastis dan volume | Selesai |
| 6 | Queue, drag reorder dan kontrol yang bisa dilipat | Selesai |
| 7A | Stagger, blur, glow dan steady wrap lirik | Selesai |
| 7B | Lirik per kata, Romaji dan provider | Selesai |
| 8A | Home | Selesai |
| 8B | Library, Albums dan Search | Selesai |
| 9 | Detail album dan playlist | Selesai |
| 10A | Visualisasi Signal Path | Selesai |
| 10B | Replay, Profile dan Settings | Selesai |
| 11 | Performa, baterai, GPU dan stabilitas audio | Selesai |
| 12A | Seleksi tab, arah gerak dan interupsi animasi | Selesai |
| 12B | Tarik player dari dock, cover dan kecepatan lepas | Selesai |
| 12C | Play yang menetap saat digulir, Queue dan fokus lirik | Selesai |
| 12D | Pengukuran di Redmi | [Hasil dan target yang masih terbuka](qa-and-performance-report.md) |

## Versi 1.0 di Redmi

Pada album dengan FLAC minimal 24-bit dan 96 kHz, penanda Hi-Res muncul di sampul. Album yang juga berisi lagu dengan kualitas lain mendapat tanda MIX. Dalam sesi pengujian, filter menemukan 14 album. Signal Path menampilkan rute keluaran secara terpisah.

Saat lirik sinkron diputar, kontrol bergeser turun setelah lima detik tanpa sentuhan. Ketukan pertama mengembalikan kontrol dan mempertahankan posisi lagu. Gulir manual menghentikan pelacakan otomatis dan memperjelas teks. Pilih Follow untuk kembali ke baris aktif. Lihat [mode fokus dengan Romaji](screenshots/sonora-v1-lyrics-redmi.png).

## Implementasi per komponen

Lokasi komponen relatif terhadap [direktori UI SONORA](../app/src/main/java/com/sonora/ui/).

| Urutan | Area | Tujuan dan status |
|---|---|---|
| 1 | Liquid Glass | `components/LiquidGlass.kt` dan `components/backdrop/` menangkap konten di bawah dock. Blur mulai API 31, lensa mulai API 33, tint gelap untuk versi lama. |
| 2 | Navigasi | `GlassPillMotion.kt` dan `GlassSelectionPill.kt` untuk spring, deformasi, drag, haptic dan lensa aktif. `SonoraAppScaffold.kt` mempertahankan Home, Library, Albums, Search. |
| 2 | Mini-player | `MiniPlayerGestures.kt` dan GlassNowPlaying dengan animasi tekan, judul memudar saat terpotong dan indikator buffering. Geser kiri atau kanan untuk satu perpindahan lagu, tarik ke atas untuk membuka player. |
| 3 | Transisi player | `PlayerSheetMotion.kt` menyatukan tarikan dari mini-player, kecepatan lepas dan spring. Cover bergerak dari posisi thumbnail yang terukur ke ukuran penuh dan kembali. |
| 4A | Now Playing | Judul 20 sp dan artis 18 sp dengan marquee bergiliran, transisi teks, favorit lokal dan menu. Tinggi cover mengikuti ruang kontrol. Badge teknis dan Signal Path memakai diagnostik SONORA. |
| 4B | Warna artwork | `ArtworkPalette.kt` dan `PlayerBackdrop.kt`. Sampel warna dari cover lokal, transisi latar 550 ms, gradasi transparansi dan warna netral saat tint mati. |
| 5 | Seekbar dan volume | `PlayerSliders.kt` dipakai di player, Queue dan Lyrics. Spring Compose mengikuti posisi engine. Karet di kedua ujung hanya mengubah tampilan. Seek dan volume media Android dikirim saat dilepas. |
| 6 | Queue | QueueCanvas memakai indeks sesi untuk lagu duplikat, menggulir di tepi dan mengirim satu perintah saat dilepas. Perubahan antrean membatalkan drag lama. |
| 7A | Lirik | Stagger, glow, blur dan titik jeda. `SyncedLine.kt` menjaga posisi kata dengan tata letak tetap dan skala layer. Jeda panjang LRC biasa masih perkiraan. |
| 7B | Waktu kata dan Romaji | Sorotan mengikuti waktu kata dari Enhanced LRC, LyricsPlus atau TTML. LRC tanpa waktu kata memakai sorotan per baris. Romaji dan pilihan provider memakai cache Room. |
| 8A | Home | Rak Top Picks berhenti di awal kartu, memprioritaskan rilisan bernama dengan cover, serta memilih trek Hi-Res sesuai metadata. Recents empat baris, cover 44 dp, indikator putar dan menu tekan lama. Show all membuka tab Albums. |
| 8B | Library | Tautan 54 dp, ikon emas, hitungan lokal, statistik Room dan rak playlist horizontal. Liked Music disusul playlist yang disematkan, playlist lain dan New playlist. |
| 8B | Albums dan CUE | Grid dua kolom. `ShelfCards.kt` berbagi kartu album dengan Home. Warna badge format diambil dari artwork dan digelapkan untuk cover monokrom. |
| 8B | Search | Filter All, Songs, Albums, Artists dan Playlists. All menampilkan tiga pintasan per kelompok dan hasil lagu. Judul kelompok membuka semua hasilnya. Pencarian genre mengikuti query lagu Room. |
| 9 | Album dan playlist | `library/CollectionDetailScreen.kt` memakai palet artwork dengan sticky Play dan collage SONORA. |
| 10A | Signal Path | `nowplaying/SignalPathSheet.kt` menampilkan tiga tahap dan badge dari diagnostik SONORA. Stream 96 kHz sendiri tidak membuktikan bypass mixer. |
| 10B | Replay | `replay/ReplayScreen.kt`. Pemilih tahun emas, statistik dan ekspor PNG lokal. Palet ekspor dinamis masih terbuka. |
| 10B | Profil dan Settings | `profile/ProfilePopoverSheet.kt` dan `settings/SettingsScreen.kt` menggunakan permukaan SONORA dengan rim dan sudut membulat. |
| 11 | Pengujian | Periksa hasil di bawah sebelum menganggap gerakan dan penggunaan memori memenuhi target. |

## Batas integrasi

Compose meneruskan perintah melalui `PlayerViewModel` dan sesi SONORA. Aksi UI menggunakan ID trek lokal. Koleksi, riwayat, playlist dan lirik tersimpan di Room. Pemutaran tetap menggunakan `EngineCoordinator`, `SonoraSessionPlayer` dan `PlaybackService`.

## Phase 6 sampai 8B di Redmi 2312DRA50G

- Pada 13 Desember 2026, build debug aplikasi dan APK tes berhasil. Semua 49 tes unit aplikasi lulus. Lint aplikasi mencatat 0 error dan 18 peringatan. Kedua APK terpasang lewat pembaruan di tempat. Pengukuran cold start sekali setelah tes menghasilkan 1.568 ms.
- Seluruh 14 tes instrumentasi lulus dalam 30,324 detik. Cakupan termasuk indeks Queue dan satu perintah saat lepas, lirik sinkron dan scroll manual, cache waktu kata, serta membuka album keempat dan playlist dari filter Search. Tes memakai data contoh. Pengambilan lirik dari server dan persentase frame lambat belum diukur dalam sesi ini.
- [Home](screenshots/sonora-phase8-home-redmi.png) menampilkan spiral dan spotlight 24-bit/96 kHz. Library menampilkan 219 lagu, 159 album, 101 artis, 1 folder dan 0 album CUE. Koleksi ini belum bisa dipakai untuk menilai tampilan album CUE berisi lagu.
- [Albums](screenshots/sonora-phase8-albums-redmi.png) memperlihatkan badge 16-bit dan 24-bit. [Posisi grid](screenshots/sonora-phase8-scroll-redmi.png) tetap sama setelah pindah ke Library lalu kembali. [Search](screenshots/sonora-phase8-search-redmi.png) menemukan album dan lagu GHOST. Filter Albums dan teks pencarian bertahan setelah berpindah tab. Filter Playlists menampilkan keadaan kosong untuk pencarian yang sama.

## Phase 4A, 4B dan 5 di Redmi 2312DRA50G

- Build debug aplikasi dan APK tes berhasil. Seluruh 45 tes unit aplikasi lulus. Lint aplikasi mencatat 0 error dan 18 peringatan pada konfigurasi, dependensi dan manifest. APK terpasang dengan pembaruan di tempat. Seluruh 10 tes perangkat lulus dalam 23,995 detik. Cold start aplikasi sesudah pengujian memerlukan 1.683 ms dalam satu pengukuran.
- [Now Playing](screenshots/sonora-phase4-player-redmi.png) menampilkan GHOST, FLAC 24-bit 96,0 kHz, 3101 kbps, stereo. Perangkat melaporkan Wired Headset dan Platform Mixer. Lapisan dasar opak mencegah teks Home terlihat saat palet berganti. Cover putih memakai latar netral. Tes perangkat juga memeriksa rasio kontras teks badge pada palet sian.
- [Seekbar saat ditarik](screenshots/sonora-phase5-seek-redmi.png) menebal dan menampilkan pratinjau posisi. Tes drag melampaui ujung lagu memeriksa satu perintah seek saat dilepas. Saat uji manual seek dari 0:12 ke 2:09, MediaSession melaporkan 129.744 ms dalam keadaan jeda. Pada tarikan berikutnya posisi 1:01 tetap sama setelah membuka dan menutup Queue.
- Slider volume mengubah STREAM_MUSIC dari 106 ke 81, lalu kembali ke nilai awal 106 dari 150. Uji ini memakai headset kabel. Pengukuran GPU dan stabilitas jangka panjang dijadwalkan di phase 11.

## Phase 3A dan 3B di Redmi 2312DRA50G

Build debug sebelumnya berhasil. Delapan dari delapan tes perangkat lulus dalam 21,434 detik, termasuk tarikan sebagian, pembalikan arah, geometri cover dan pemulihan posisi lagu. Pengujian gerak menggunakan data contoh.

## Phase 2 selesai di Redmi 2312DRA50G

Tahap 2 mengikuti bagian 7 [blueprint UI](sonora-blueprint.md). Dock berisi mini-player 54 dp dan navigasi 58 dp dengan jarak 6 dp. Konten di bawahnya tetap terlihat. Lensa seleksi memakai lapisan kaca dan ikon selama gerakan di API 33+. Layar daftar membaca tinggi dock yang terukur termasuk area navigasi sistem, status scan dan mini-player. Progres mini-player membaca posisi langsung dari state playback yang mengikuti lifecycle.

- Build debug aplikasi, APK tes, tes unit dan lint berhasil. Sebanyak 44 dari 44 tes unit lulus. Lint mencatat 0 error dan 18 peringatan.
- Setelah kedua APK diperbarui, dua eksekusi berturut-turut lulus 7 dari 7 tes perangkat dalam 20,978 dan 16,148 detik. Tes scaffold memakai data contoh, memeriksa empat tab, tombol transport, tarikan pendek, ekspansi dan posisi 0:17 sesudah buka ulang. Cold start sesudah tes masing-masing 1.579 ms dan 1.770 ms.
- Cek manual dengan GHOST, FLAC 24-bit 96 kHz, memperlihatkan [dock di atas artwork terang dan gelap](screenshots/sonora-phase2-dock-redmi.png). Geser Home ke Albums, tarik mini-player ke atas lalu tarik cover ke bawah mengembalikan posisi scroll Albums. Layar menampilkan Wired Headset dan Platform Mixer.
- Tahap 3 mencakup PlayerSheetMotion dan transisi cover. Profiling GPU terkontrol tetap di tahap 11. Android sebelum API 33 belum diuji langsung.

## Verifikasi awal sebelum Phase 2

Jalankan `.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug` dari root SONORA. Untuk Redmi, instal kedua APK dengan `adb install -r` dan gunakan `adb shell am instrument -w com.sonora.test/androidx.test.runner.AndroidJUnitRunner`. Jaga data pengguna saat memperbarui APK.

- Build terakhir berhasil. Semua 44 tes unit app lulus, tanpa gagal atau dilewati. Lint app melaporkan 0 error dan 18 peringatan.
- Redmi 2312DRA50G menerima APK aplikasi dan APK tes. Enam tes perangkat lulus dalam 13,561 detik. Cakupan meliputi swipe dan tarik mini-player, drag turun pada cover, Signal Path, daftar provider, edit profil dan cache lirik Jepang. Pengukuran cold start tunggal setelah tes menghasilkan 1.511 ms.
- Inspeksi visual pada Redmi memperlihatkan logo Home, efek kaca di atas cover, Library dan Now Playing pada FLAC 24-bit 96 kHz. Output saat itu Phone Speaker melalui Platform Mixer. Setelah revisi terakhir, kontrol atas terlihat pada tampilan 24-bit 48 kHz dengan Wired Headset. Belum ada pengukuran bypass HAL di sesi ini.
- Sampel sesi debug sebelum perbaikan terakhir mencatat 105 dari 1.382 frame janky (7,60%), p95 73 ms dan satu sampel PSS 289.793 KiB. Aktivitas sesi bercampur. Ulangi dengan reset gfxinfo dan skenario scroll yang sama untuk mengukur target di bawah 1%.
- Periksa drag mini-player hingga layar penuh, drag turun dari cover, tab geser, queue ketika lagu berganti, lirik Jepang dan ekspor Replay. Pisahkan hasil tes otomatis dari pengecekan visual.
