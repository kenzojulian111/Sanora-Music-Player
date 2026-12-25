# Direct USB UAC · Tinjauan U9–U15

**25 Desember 2026 · Build QA arm64 · Validasi perangkat keras masih terbuka**

**LEPAS IEM sebelum tes pertama dan setiap kali mengganti DAC atau menguji volume.** Kecilkan juga volume media Android sebelum beralih rute. Jika nilai aktual berbeda dari target, hentikan pengujian. Jangan menaikkan volume untuk mengejar indikator PCM exact.

[Log dan hasil build](../UAC_TEST_LOG.md) · [Audit sumber](UAC_U1_AUDIT.md) · [Kriteria engineering](UAC_ENGINEERING_REVIEW.md) · [Pemberitahuan pihak ketiga](../THIRD_PARTY_NOTICES.md)

## Batas validasi

AB13X 001F:0B21 yang diuji pada revisi lebih awal hanya menawarkan UAC 1.0 Adaptive, 48 kHz, S16LE stereo pada IF 1 alt 1, EP 0x03. Clock 48 kHz dan Full-Speed dikonfirmasi pada U3/U4. Pada interval 1 ms, 48 frame stereo memakai 192 byte. Kapasitas 384 byte tidak memberikan izin untuk memainkan 96 kHz. Sumber 48 kHz/24-bit kehilangan presisi pada endpoint ini. Sumber 44,1 kHz dan 96 kHz ditolak saat Direct USB ON. Tidak ada SRC atau percobaan kedua melalui mixer untuk format tersebut. Mematikan Direct USB mengizinkan rute Android yang memiliki kebijakan rate sendiri.

UAC2 dan UAC3 terbatas pada diagnostik. Jalur musik UAC1 menuntut descriptor yang cocok, kecepatan terukur, kontrol rate endpoint, klaim, alt, SET_CUR, GET_CUR, inisialisasi ISO dan bukti transfer. Izin saja tidak mengaktifkan status Active. Pada AB13X, Android memegang satu UsbDeviceConnection dan mengelola klaim AS serta AC bila dibutuhkan. Native meminjam FD untuk usbfs. IF 2 mikrofon dan IF 3 HID tetap di sistem. Saat selesai, hentikan kontrol, hentikan dan tangani URB yang tersisa, pulihkan alt 0 bila masih terpasang, release, periksa binding driver dan tutup koneksi satu kali. Pegangan yang belum dilepas menghalangi pembukaan sink kedua.

## U9 · Posisi dan pergantian lagu

- ID sesi USB mengisolasi pembukaan ulang. Generasi decoder membedakan perpindahan lagu dan seek. Waktu diagnostik memakai jam monoton. Penghitung 64-bit mengikuti PCM sumber, dengan origin sesi baru sesudah seek atau pembukaan ulang.
- **Decoded** mencakup data yang sudah didekode di depan posisi putar. **Submitted** menghitung frame sumber dalam transfer yang berhasil dikirim ke kernel. **Completed** hanya mencatat slot selesai sukses. **Discarded** mencatat slot yang dibuang secara konservatif, termasuk seluruh slot saat completion parsial gagal. Angka ini tidak mengukur secara persis berapa sampel yang terdengar hilang.
- **Queued source PCM** = submitted − completed − discarded. Saat pengisi mengirim hening, 16 URB bisa aktif dengan 0 ms musik. Kapasitas nominal antrean adalah 16 × 8 ms. Posisi lagu mengikuti timeline completion yang telah diproses, relatif terhadap awal lagu. Completion sukses sesudah celah dapat melewati slot gagal. Lookahead, padding, waktu tunggu dan hening tambahan tidak mempercepat seekbar. Latensi internal DAC tidak diketahui.
- Preopen bersifat opsional untuk FLAC lokal dari file atau MediaStore dengan MIME/nama yang dikenali, rate, kanal dan jumlah bit sama, serta ReplayGain mati atau terkunci. Masing-masing pembacaan metadata dan pembukaan descriptor spekulatif oleh provider diberi anggaran 100 ms. Jika persiapan terlambat, sumber jaringan, format berbeda atau gain per lagu diperlukan, buka berurutan. Perubahan rate memerlukan clock baru. Tidak ada janji gapless lintas rate.
- Saat Retry setelah timeout persis di batas track, snapshot akhir menyatukan generasi, sumber dan frame aktual sebelum release. Koordinator memeriksa generasi sebelum memilih URI meskipun callback transisi belum tiba. Saat drain EOF habis waktu, lagu berakhir tanpa mengakui ekor yang dibuang sebagai frame sukses. Pemulihan posisi setelah pembuangan lookahead memerlukan sumber yang bisa di-seek.

## U10 · Clock dan antrean

AB13X tidak memiliki feedback IN. Tidak ada transfer IN tambahan pada jalur Adaptive atau Synchronous. Untuk Async, endpoint ISO IN harus tertaut eksplisit lewat bSynchAddress pada alt AS yang sama, memiliki arah, usage, interval, ukuran dan speed yang didukung, serta bebas konflik dengan interface lain. Profil diterima terbatas pada FS 3 byte 10.14 atau HS 4 byte 16.16 yang lolos pemeriksaan. Tidak ada feedback implisit dari mic.

Empat slot IN praalokasi memakai worker dan FD yang sama dengan OUT. IN tidak memajukan playhead, watchdog OUT, atau hitungan drain volume. Tolak status rusak, panjang keliru dan deviasi di atas 1.000 ppm. Setelah 64 laporan valid, pelacakan memakai filter eksponensial 1%. Laporan kosong tidak dianggap pembaruan jam. Kehilangan validitas mengembalikan penjadwalan nominal hingga sinkron lagi. Catat loss, invalid, recovery dan errno. Paket mengikuti frame utuh tanpa interpolasi PCM. Kapasitas endpoint memperhitungkan carry pecahan, batas feedback, interval dan transaksi high-bandwidth. Profil yang tidak cukup ditolak sebelum start.

Parameter uji ada di `usb_tone_queue.h`, `kMusicSlots` dan `kMusicUrbMs`. Antrean 128 ms memberi toleransi jeda penjadwalan dengan tambahan waktu respons stop dan volume. Watchdog progres 300 ms, batas drain Stop 350 ms dan batas tambahan reap IN saat penutupan 100 ms. Setelah tunggu 750 ms di sisi kontrol, close meminta abort drain dan menunggu maksimal 500 ms lagi. Saat worker masih memiliki FD, sistem melaporkan timeout dan mempertahankan kepemilikan. Stop timeout tidak mengunci pengguna dalam status unplug. Pengembalian prioritas ke nice −19 bergantung pada hasil syscall.

## U11 · Fokus dan daya

PlaybackService memegang sesi. Callback fokus dari permintaan lama diabaikan. Saat Direct USB kehilangan fokus, termasuk permintaan duck, putar kembali dengan Play manual. Kehilangan izin dan perpindahan ke perangkat lain juga memerlukan Play. Detach mengikuti preferensi pause saat disconnect yang default aktif. Pada OFF, tunggu pelepasan USB dan konfirmasi rute Android. Bila rute tidak pasti, jeda. Menunggu izin/probe dilaporkan sebagai output belum siap ke Media3.

WakeLock hanya diminta saat bermain dengan timeout 30 menit, diperpanjang tiap 25 menit. Saat berhenti, pertahankan sebentar bila masih drain, maksimal dua detik. Lepaskan saat job selesai. Kebijakan daya HyperOS, interupsi nyata, tombol layar mati, penghentian proses dan pemulihan layanan masih memerlukan pengamatan langsung.

## U12 · Bukti sampel dan volume

1. **Startup aman** memakai target −35 dB dan ramp 20 ms setiap sesi. FU bersifat opt-in per pemasangan. Hanya gunakan kontrol yang dinyatakan descriptor dan dikonfirmasi readback. Pada AB13X targetnya FU 2 master, IF 0, CN 0. SW unity hanya diperbolehkan bila diminta pengguna secara sadar atau bila hardware sudah terverifikasi memberi atenuasi yang sesuai. Pelepasan tidak menulis maksimum. Periksa perilaku driver yang mengambil alih secara terpisah.
2. **DSP** menerima PCM I32 interleaved, memproses sampel bernormalisasi dengan presisi ganda, memeriksa nilai hingga, membatasi hasil dan menerapkan trim/ramp sebelum packing. Pengujian clipping dan EQ berlaku pada data uji. Perangkat dapat menambah pemrosesan lagi.
3. **PCM exact** merujuk pada sampel FLAC yang didekode ke ring I32 hingga byte paket **hasil render sebelum submit**. Jalur integer mensyaratkan stereo dengan rate sama, presisi keluaran cukup, bypass pemrosesan dan trim SW unity stabil. Tidak ada promosi gain otomatis saat mengaktifkan mode ini. Paket yang menyentuh ramp, mute, kekurangan data, pengurangan presisi atau pemetaan kanal tidak mendapat klaim tersebut. Indikator hanya mencakup paket terakhir. FU yang terverifikasi lewat kontrol belum membuktikan transparansi digital perangkat.
4. Vektor uji membandingkan PCM asli sebelum encoding dengan payload stereo hasil decode dan packing untuk 16→16/2, 16→24/3, 24→24/3, 24→24/4 dan 32→32/4 (bit valid/byte per kanal). Setiap kasus memeriksa 2.880 frame di luar transisi. Kesesuaian sampel dengan pelebaran wadah berarti padding sesuai ekspektasi, bukan kesamaan panjang file. Tidak ada pengukuran pin digital atau sinyal analog.

## U13 · Membaca laporan dan mengukur beban

**VERIFIED** untuk hasil kontrol atau observasi transport, **REPORTED** untuk nilai descriptor, API dan kebijakan, **ESTIMATED** untuk hasil kalkulasi, **UNAVAILABLE** untuk hal yang tidak terbaca. Simpan Overview dan Copy Report dari Raw selama playback dan setelah close. Cocokkan ID sesi, sumber, hasil GET_CUR, format endpoint, completion OUT dan waktu snapshot dengan UID/PID QA di `adb shell dumpsys media.audio_flinger`. Jika tidak ada track yang cocok, kesimpulan hanya berlaku pada waktu snapshot. Jangan gunakan hasil tersebut untuk menyimpulkan integritas fisik keluaran.

Untuk profil CPU dan PSS, mulai playback secara manual sesudah memeriksa keamanan. Pakai file, posisi, DSP, gain, layar dan waktu pemanasan setara. Jalankan satu perintah per rute setelah memeriksa rute aktual. Skrip hanya mengambil sampel proses selama dua menit. Label rute diberikan penguji. Bandingkan kedua hasil sesudah mencocokkan Raw awal dan akhir. Ulang bila PID berubah atau data tidak tersedia.

~~~powershell
.\scripts\profile-usb.ps1 -SelfTest
.\scripts\profile-usb.ps1 -Route DirectUsb -Adb $adb
# Matikan Direct USB, pilih Oboe, verifikasi engine lalu mulai file yang sama.
.\scripts\profile-usb.ps1 -Route Oboe -Adb $adb
~~~

## U14 · Matriks DAC dan kabel

Tabel produksi kosong. Setiap aturan memerlukan alasan berbukti dan tes. Identitas mencakup VID, PID, bcdDevice, UAC, speed, IF, alt, EP dan SHA-256 descriptor biner. Tidak menyimpan serial. Preferensi alt harus tetap lolos pemeriksaan rate, format dan bandwidth. Penundaan sesudah SET_CUR dibatasi 100 ms di tahap setup. Aturan juga dapat menonaktifkan FU atau mempersempit format feedback yang didukung. Perangkat yang tidak cocok mendapat kebijakan standar.

Ulangi daftar berikut untuk AB13X, DAC kedua dan kabel OTG pembanding. Ubah satu variabel per run. Catat tanggal, revisi aplikasi, konfigurasi dan kabel, durasi, hasil, error serta laporan sebelum dan sesudah.

- [ ] **LEPAS IEM.** U2–U3, tolak lalu berikan izin, simpan descriptor, periksa speed, clock, topologi, driver, 20 siklus open/close, FD USB dan IF yang dilepas. Jangan gunakan profil nada AB13X pada perangkat lain.
- [ ] U4–U6, pada profil yang didukung cek start/stop dan cabut saat nada. Pada DAC kedua uji setiap rate/format yang dilaporkan dengan bahan yang sesuai dan lakukan 30 pergantian rate. Catat kasus tanpa dukungan alat tes secara terpisah.
- [ ] U7–U8, simpan report saat musik 48 kHz, pindah app berat, OFF/ON, periksa driver, FD, mute, volume, tombol HP/kabel dan penekanan 1/2/3 kali sesuai [checklist U8](../UAC_TEST_LOG.md). Verifikasi penolakan rate yang tidak didukung dan Retry tanpa replug bila timeout aktual terjadi.
- [ ] U9–U10, seek dan next cepat, pergantian di batas lagu, playlist beda rate, bandingkan posisi dengan lirik. Uji 30–60 menit pada DAC dengan feedback eksplisit. Catat drift, status clock, XRun, kesalahan URB dan gangguan yang terdengar.
- [ ] U11, layar mati 15 menit, Battery Saver, alarm, telepon, foreground, izin hilang, cabut dan pasang ulang serta rekreasi proses. Periksa pelepasan WakeLock, tidak ada auto-resume yang mengejutkan, tidak ada dua sink aktif bersamaan.

## U15 · Syarat sebelum rilis dan proposal integrasi

- [ ] Uji musik beberapa jam dengan pause/resume, rotasi, seek, pergantian lagu dan replug. Gunakan playlist multi-rate hanya pada DAC yang mendukungnya. Ulangi uji kontrol dan reattach. Bandingkan FD USB, eventfd, timerfd, jumlah thread, alokasi native, PSS dan WakeLock sesudah pemanasan serta sesudah tiap siklus. Catat tren dan telusuri kenaikan berulang.
- [ ] Periksa regresi speaker, analog, Bluetooth, video dan tanpa DAC. Uji Oboe dan Direct PCM dengan Direct USB OFF. Jangan lanjut otomatis bila driver atau rute belum kembali.
- [ ] Tinjau `LICENSE`, `NOTICE`, empat header dan [UPSTREAM.md](../core-audio/third_party/MagosVox-libuac/UPSTREAM.md) beserta sumber yang didistribusikan. Hash sumber dan build QA ada di [log](../UAC_TEST_LOG.md). Daftar [checksum runtime QA](UAC_QA_RUNTIME.sha256) mencakup artefak eksternal debug. Plugin build, SDK, alat penandatanganan dan paket release perlu diperiksa terpisah. Bandingkan build bersih dengan calon tag sebelum menerbitkan. Belum ada tag rilis atau bukti kesamaan byte dua APK release.

**Proposal sesudah verifikasi fisik** — tempatkan pilihan Direct USB dalam selector resmi di atas koordinator yang ada. Simpan preferensi Android terakhir sebagai rute ketika USB dimatikan. Auto boleh memilih USB hanya sesudah izin, descriptor, clock, kepemilikan dan transfer awal lolos. Pertahankan kontrak satu pemilik output dan generasi per sesi. Simpan posisi sebelum fade, drain dan release, lalu buka sink pengganti setelah kepemilikan lama berakhir. Gunakan kebijakan jeda saat rute diragukan. Tampilkan alasan penolakan format serta bukti per tahap. Lakukan integrasi selector dan pekerjaan UI umum secara terpisah setelah matriks di atas terpenuhi.
