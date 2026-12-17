# SONORA - Laporan Audit Kode

**Tanggal:** 17 Desember 2026
**Versi yang diaudit:** 1.2.3 (versionCode 7), termasuk perubahan WIP yang belum di-commit
**Cakupan:** seluruh source Kotlin (`app/`), core audio Kotlin (`core-audio/`), native C++
(`core-audio/src/main/cpp`), manifest, dan konfigurasi build. Vendor libFLAC/Oboe tidak diaudit.

Metode: lima reviewer paralel per area, lalu setiap temuan tingkat tinggi/menengah
diverifikasi ulang secara manual ke kode aslinya. Temuan rendah datang dari review
dan sebagian diverifikasi spot-check.

Legenda tingkat: **Tinggi** = crash/ANR/data-loss/bug yang terlihat user, **Menengah** =
bug nyata dengan dampak terbatas atau risiko keamanan, **Rendah** = hardening/robustness.

---

## Ringkasan

Codebase ini jauh lebih bersih dari rata-rata:

- tidak ada SQL injection (semua DAO berparameter),
- tidak ada secret ter-commit (keystore, `local.properties`, `*.jks` gitignored),
- tidak ada buffer overflow / use-after-free / double-free di kode C++ milik sendiri,
- kredensial dienkripsi AndroidKeyStore, backup penuh dikecualikan,
- tidak ada auto-install APK.

Masalah nyata terkonsentrasi di **PCM bridge engine** (kerja blocking di main thread,
race thread decode), **beberapa kebocoran/race**, dan **struktur UI player yang terlalu gemuk**.

---

## 1. Prioritas Tinggi

### H1. Kerja audio blocking berjalan di main thread -> ANR
`MediaCodecPcmEngine.play()/pause()/refreshRoute()` (`core-audio/src/main/java/com/sonora/core/audio/MediaCodecPcmEngine.kt:390-415, 483-514`)
dipanggil dari `EngineCoordinator` di scope `Dispatchers.Main.immediate`
(`app/src/main/java/com/sonora/playback/PlaybackService.kt:28` -> `EngineCoordinator.kt:451, 468, 534`).
Di dalamnya ada pembukaan AudioTrack/AAudio, `synchronized` besar, busy-wait
`Thread.sleep(1)` sampai 3 detik (`DirectPcmAudioOutput.kt:16-22`), dan `join()` thread decode.
Di device lambat ini bisa membekukan UI berdetik-detik. Engine FLAC native sudah benar
(pakai command queue + IO scope); bridge tidak.

### H2. Hasil `join()` timeout diabaikan -> resource di-release saat thread decode masih hidup
`MediaCodecPcmEngine.kt:240` (`join(5_000)`) dan `:582` (`join(2_000)`): setelah timeout,
`codec`/`extractor` langsung di-release. Thread lama bisa masih blocked di `readSampleData()`
(HTTP read timeout 30 detik) dan memakai objek yang sudah di-release -> crash native/UB.
Perbaikan: join tanpa timeout setelah data source ditutup, atau batalkan seek/release bila
thread belum mati.

### H3. Now Playing recompose 10x/detik
`app/src/main/java/com/sonora/ui/nowplaying/NowPlayingScreen.kt:164` membaca `positionMs()`
langsung di composition. State posisi di-update tiap 100 ms -> seluruh layar (1115 baris,
~35 state, `AnimatedContent`, pager) dijalankan ulang terus-menerus.
Perbaikan: baca posisi di dalam `LaunchedEffect` lewat `snapshotFlow`.

### H4. Surface video terikat ke ExoPlayer yang sudah di-release
`NowPlayingScreen.kt:137-152, 421-423, 608-616, 688-694`: `AndroidView` dibuat tanpa blok
`update`, jadi saat track berganti (ExoPlayer baru dibuat, yang lama di-release)
`PlayerView`/`TextureView` masih memegang player lama -> video background mati/hitam
sampai layar dibuka ulang.

### H5. Route change saat playing dengan AAudio berakhir di state Error
`MediaCodecPcmEngine.refreshRoute()` (`:483-514`) menutup stream lalu memanggil
`startOutput()` -> `configureOutput` -> `resume(true)`. Di native, `configure()` menutup
stream tanpa pause core, lalu `resume()` menolak karena state masih `Playing`
(`core-audio/src/main/cpp/decoder_core.h:227-229`, `engine.cpp:74-78, 136-146, 212-217`).
Hasilnya `-1` -> `OutputRejected` -> error, padahal device baru saja pindah output
(colok/lepas headset).

### H6. Exception dari coroutine fire-and-forget bisa mematikan proses
`EngineCoordinator.kt:451, 468, 534` memakai `scope.launch { mutex.withLock { ... } }`
tanpa try/catch dan tanpa `CoroutineExceptionHandler`. `MediaCodecPcmEngine.pause()` bisa
melempar `IllegalStateException` dari `pauseFeeder()` (`DirectPcmAudioOutput.kt:20`), dan
`refreshRoute()` bisa melempar dari `startOutput()`/seek. Exception di `launch` tanpa
handler = crash aplikasi.

### H7. Buffering YouTube Music tak berujung
Ekstraksi URL stream YTM tidak punya deadline: `EngineCoordinator.openTrack` menunggu
`YtmStreamResolver.extract()` (dan sempat mencoba dua kali berturut-turut), sementara
`SonoraSessionPlayer` memetakan `opening=true` ke `STATE_BUFFERING` (`SessionPlaybackState.kt:9`),
jadi spinner terus berputar selama extractor retry client demi client. Ekstraksi video
background memakai `extractLock` yang sama dan tidak dibatalkan saat lagu berganti,
sehingga lagu berikutnya ikut menunggu. Logcat device 17 Des 2026:
`EJS request kind=sig failed`, `QuickJsException`, `audio format cipher deobfuscation
produced no url`, `usableAudio=0`; tiap pass 5-13 detik dan berulang >30 detik.
(`EngineCoordinator.kt:196-222`, `YtmStreamResolver.kt:124`)

### H8. Slider dan lirik YTM membeku (PCM bridge)
Di mode PCM ingress dengan output Direct PCM, playback head AudioTrack tidak pernah
diteruskan ke native: `MediaCodecPcmEngine.refreshLocked()` tidak memanggil
`direct.refreshDiagnostics()` (engine FLAC native memanggilnya), sehingga `actual` /
`positionMs` tetap 0 walau audio berbunyi - slider tidak bergerak dan lirik tersinkron
tidak mengikuti. Selain itu `DecoderCore.canSeek()` mengembalikan `InvalidState` di mode
PCM (`activeSource` null), jadi session tidak mengekspos perintah seek sama sekali
(slider tidak bisa digeser). Terakhir, Material3 Slider hanya memulai drag dari thumb,
sedangkan SONORA menggambar thumb kosong (`thumb = {}`), jadi track praktis tidak bisa
di-scrub.
(`MediaCodecPcmEngine.kt`, `DirectPcmAudioOutput.kt:61-64`, `decoder_core.h:259`,
`PlayerSliders.kt`)

---

## 2. Keamanan

| # | Tingkat | Temuan | Lokasi |
|---|---------|--------|--------|
| S1 | Menengah | `PlaybackService` di-export; `onConnect` memakai `AcceptedResultBuilder(session)` (deprecated) yang membiarkan command player default (termasuk `SET_MEDIA_ITEM`) untuk controller tak terpercaya. Trust check hanya membatasi custom command. | `PlaybackService.kt:57-63`, manifest |
| S2 | Menengah | Satu instance `InnerTube` dipakai bersama; `cookie`, `visitorData`, `locale` ditimpa per panggilan sebelum `extract()` yang suspend. Ekstraksi video (paralel) bisa mengacaukan sesi ekstraksi audio -> respon akun/visitor salah, 401, PoToken salah. | `YtmStreamResolver.kt:118, 215-220` + `EngineCoordinator.kt:207` |
| S3 | Menengah | Body HTTP addon dibaca tanpa batas ukuran (`response.body?.string()`) -> server addon jahat/broken bisa meng-OOM-kan app. | `AddonClient.kt:182-186` |
| S4 | Menengah | `RangeHttpMediaDataSource`: lock dipegang selama connect/header read (timeout 15-30 dtk), jadi `close()`/teardown bisa terblokir lama; `instanceFollowRedirects = true` juga meneruskan header auth ke target redirect. | `RangeHttpMediaDataSource.kt:84-162` |
| S5 | Rendah-Menengah | `requestKey` (berisi identifier) diinterpolasi tanpa escape ke JS yang berjalan di WebView dengan `@JavascriptInterface`. | `PoTokenWebView.kt:242, 250-263` |
| S6 | Rendah | `botguardResponse` diinterpolasi ke body JSON tanpa escape -> JSON rusak / inisialisasi gagal saat format Google berubah. | `PoTokenWebView.kt:192-196` |
| S7 | Rendah | URL stream dari addon diterima apa adanya tanpa validasi scheme; Media3 mendukung `file://`, `content://`, `data:` -> addon jahat bisa membuat app membaca file lokal / memprobe endpoint lokal. | `AddonStreamResolver.kt:166-178` |
| S8 | Rendah | Cookie akun Google dipasang ulang ke cookie jar WebView tanpa atribut `HttpOnly`/`SameSite` -> JS di halaman login bisa membaca sesi penuh. | `YtmBrowserSession.kt:37-53` |
| S9 | Rendah | Secret HMAC Musixmatch di-hardcode di source. | `LyricsSources.kt:361` |
| S10 | Rendah | Supply chain: artifact Spotify diambil dari `raw.githubusercontent.com` (Ivy, tanpa checksum) dan `jitpack.io` dibuka global. | `settings.gradle.kts:5-14` |
| S11 | Rendah | `webViewBadImpl` adalah shared mutable state tanpa `@Volatile`/lock -> update bisa tidak terlihat; WebView rusak terus dicoba. | `PoToken.kt:48, 56, 72` |

**Catatan positif (terverifikasi):** keystore/jks/local.properties gitignored, tidak ada
secret di git history, `allowBackup=false` + extraction rules mengecualikan semua data,
sesi YTM/addon dienkripsi AES-GCM AndroidKeyStore di `noBackupFilesDir`, Qobuz via
EncryptedSharedPreferences, Spotify PKCE S256 + validasi `state`, ID token Google
diverifikasi penuh (signature, iss, aud, nonce, exp), `UpdateChecker` hanya membuka halaman
release (tidak pernah mengunduh/menginstal APK), dan tidak ada token yang di-log.

---

## 3. Bug & Glitch Fungsional

### Tinggi/Menengah

- **Header stream hilang di fallback Media3.** `Media3FallbackEngine` membuat
  `DefaultHttpDataSource.Factory().setDefaultRequestProperties(streamRequestProperties)`
  saat konstruksi, yang menyalin map ke `RequestProperties`; `setStreamHeaders()` setelahnya
  hanya mengubah map asli, jadi URL YTM/addon di jalur fallback di-fetch tanpa identitas
  client yang minting-nya. (`Media3FallbackEngine.kt:74-91`)
  **Sudah diperbaiki:** factory disimpan sebagai field dan `setStreamHeaders()` memanggil
  `setDefaultRequestProperties()` pada factory yang sama; data source membaca snapshot-nya
  saat `open()`.
- **`onRefused` tidak pernah dipanggil.** Saat googlevideo menolak URL (403/410), client
  yang gagal tidak di-exclude untuk track itu dan `cipherService.refreshAfterStreamRejection()`
  tidak jalan, jadi percobaan berikutnya bisa memakai client yang sama.
  (`YtmStreamResolver.kt:282`)
  **Sudah diperbaiki:** `RangeHttpMediaDataSource` melaporkan 401/403/410 lewat listener
  `MediaCodecPcmEngine`, yang memanggil `YtmStreamResolver.onRefused()`; `EngineCoordinator`
  juga memanggil `forget()` saat open gagal.
- **Scan library bisa mati diam-diam.** `FlacScanWorker` adalah `CoroutineWorker` biasa
  tanpa `setForeground`; WorkManager menghentikannya setelah +/- 10 menit. Full rescan
  library besar tidak pernah selesai, `removeMissing` tidak jalan, tidak ada retry.
  (`FlacScanWorker.kt:14-38`)
- **Duplikasi track MediaStore <-> SAF.** File yang sama di-index dua kali
  (id `content://media/...` vs document URI) setelah user menambahkan folder yang sama
  via SAF. (`FlacLibraryScanner.kt:47-54`, `MediaStoreRepository.kt:18-22`)
- **Shuffle off tidak mengembalikan urutan.** Saat shuffle diaktifkan list `items` diacak
  permanen; mematikannya hanya set flag. Queue, repeat wrap, dan "up next" tetap dalam
  urutan acak. (`SonoraSessionPlayer.kt:274-289`)
- **Leak MediaExtractor/MediaCodec saat open gagal.** Field baru di-assign setelah
  `openPcm`/`startDecodeThread` sukses; exception sebelum itu membuat `releaseLocked()`
  tidak menemukan apa pun untuk di-release. (`MediaCodecPcmEngine.kt:113-157`)
- **Plot equalizer hilang saat drag.** `produceState` menulis `value=null` setiap kali `eq`
  berubah -> `response?.let { Plot(...) }` melepas `pointerInput` yang sedang memegang
  gesture drag. Ditambah `Equalizer.prepare()` memindai 16.385 titik setiap event drag.
  (`SquigEqualizerSheet.kt:60-63, 149-151`; `Equalizer.kt:63`)
- **Race reset ring saat seek.** `pcmSeek` memanggil `ring.resetQuiescent()` padahal
  producer bisa sedang di tengah `push` (kontrak ring sendiri: reset hanya saat kedua sisi
  quiescent) -> sampai ratusan ms audio lama bisa terputar ulang dan counter `decoded`
  melenceng. (`decoder_core.h:200-205`, `core_primitives.h:7, 20-38`)
- **Latent null deref di mode PCM.** Setelah `openPcm()`, `activeSource` null tetapi
  `canSeek()` bisa mengembalikan Ok (seekable=true, total>0) dan `seek()` langsung
  `activeSource->decoder` -> crash bila `nativeSeekToFrame` dipanggil dari mode PCM.
  (`decoder_core.h:176-182, 231-238`)
- **Store terenkripsi korup = crash atau kehilangan data.** `readPlain()` melakukan
  `GCMParameterSpec(128, bytes, 0, 12)` di luar `runCatching` (file <12 byte -> exception);
  kegagalan autentikasi diam-diam jadi daftar kosong, lalu save berikutnya menimpa file yang
  sebenarnya masih bisa dipulihkan. (`YtmAuthStore.kt:77-85`, `AddonStore.kt:49-57`)

### Rendah

- Video background YTM bisa gagal dengan `ERROR_CODE_IO_BAD_HTTP_STATUS` (403) walau
  audionya normal; header video dikirim, jadi kemungkinan URL video kedaluwarsa/ditolak
  client. Audio tidak terpengaruh karena ekstraksi video terpisah. (logcat 17 Des 2026)
  **Tidak relevan lagi:** fitur video background dihapus 17 Des 2026.
- `LyricLine.sungOffset` bisa menghasilkan NaN bila dua word-mark bertimestamp sama
  (pembagi 0). (`SidecarParsers.kt:10`)
- WebView login YTM tidak pernah `destroy()` (AndroidView tanpa `onRelease`).
  (`YtmLoginScreen.kt:78-116`)
- `rowStreamUrls` di-key hanya `track.id` dan tidak pernah dipangkas -> tabrakan
  antar-addon dan kebocoran memori. (`AddonStreamResolver.kt:79, 121, 181-184`)
- `QobuzApiClient` memakai `json["sample"]?.asBoolean`, `.asInt`, `.asDouble` ->
  `JsonNull`/field hilang melempar exception (error `STREAM_ERROR` tidak informatif).
  (`QobuzApiClient.kt:77-80`)
- `PlaybackService` kehilangan event history terakhir saat service dihancurkan (channel
  ditutup setelah `scope.cancel`). (`PlaybackService.kt:118-134, 240-252`)
- Callback Direct-PCM basi bisa menandai output baru sebagai Error (token tidak dicek di
  callback). (`MediaCodecPcmEngine.kt:383-388`)
- `planCache` dibaca tanpa sinkronisasi sementara engine lain menulis di bawah lock.
  (`NativeFlacPlaybackEngine.kt:39, 213, 245`)
- Polling sesi `invalidateState()` tiap 100 ms selamanya, bahkan saat idle.
  (`SonoraSessionPlayer.kt:75-98`)
- `DriveFolder.list` tidak menutup stream response. (`DriveFolder.kt:43-54`)
- Future custom command favorite bisa menggantung bila scope dibatalkan sebelum body jalan.
  (`PlaybackService.kt:70-74`)
- `runCatching` menelan `CancellationException` di beberapa flow ViewModel -> kerja jaringan
  berlanjut setelah cancel. (`PlayerViewModel.kt:180, 237, 241, 244, 252, 273-274`)
- Seek PCM yang gagal meninggalkan decoder berhenti + feeder parkir tanpa pemulihan.
  (`MediaCodecPcmEngine.kt:419-455`)
- `processing()` mengabaikan `dry`/`bypass` -> fast path integer melewati A/B dry gain saat
  EQ flat. (`dsp_engine_64.h:76-79, 106-113`)
- Koefisien feed-forward tak dibatasi -> bisa Inf/NaN lalu `static_cast<int32_t>(NaN)` (UB).
  (`dsp_engine_64.h:58-61, 97-104`)
- State biquad tidak di-flush saat senyap -> denormal, potensi spike di callback.
  (`dsp_engine_64.h:13-18`)
- Kontinuan PoToken bocor saat cancellation; `popAllPoTokenContinuations()` mengiterasi
  `synchronizedMap` tanpa lock -> kemungkinan `ConcurrentModificationException`.
  (`PoTokenWebView.kt:246-247, 301-305`)
- Index tabel `tracks.folder` tidak ada -> full scan setiap operasi folder/scan.
  (`LibraryDatabase.kt:7, 67`)
- Timestamp `modified` mencampur detik (MediaStore) dan milidetik (SAF).
  (`MediaStoreRepository.kt:22` vs `FlacLibraryScanner.kt:115`)
- Spotify fetcher membaca body tanpa cap ukuran dan tanpa cek response code.
  (`SpotifyPublicPlaylistParser.kt:130-140`)
- Handler akun (Remove/select/Use/Sign out all) memanggil store dalam `scope.launch` tanpa
  `runCatching` -> crash pada kegagalan keystore/IO. (`YtmAccountSettings.kt:114-131, 188-203`)
- Auto-detect lirik mencoba 13 provider berurutan tanpa deadline total.
  (`OfflineLyrics.kt:39-48`)
- `resolve(row)` memuat ulang seluruh library per baris playlist import.
  (`PlaylistImports.kt:65-67`)
- Hitung track per folder dilakukan di dalam composition. (`SettingsScreen.kt:145`)
- `collectAsState` (bukan `...WithLifecycle`) di `ImportedPlaylists`.
  (`ImportedPlaylists.kt:47, 53-58`)
- SearchField tanpa label aksesibilitas (TalkBack membaca 3 kontrol tanpa nama).
  (`SearchField.kt:70-120`)
- `LibraryInsights.albumCover()` dan `PipelineReport` memakai `first()` pada list yang bisa
  kosong (latent). (`LibraryInsights.kt:37`, `PipelineReport.kt:21`)
- Pager state Recents di dalam item `LazyColumn` -> reset saat item di-scroll keluar.
  (`HomeScreen.kt:209-228`)
- `groupBy` seluruh library dijalankan di lambda lazy content setiap recompose.
  (`LibraryBrowseScreen.kt:137-141`)
- `key(query)` membangun ulang `LazyColumn` hasil pencarian setiap ketikan.
  (`LibraryBrowseScreen.kt:166`)

---

## 4. Struktur / "Spaghetti"

- **`NowPlayingScreen.kt` (1115 baris)** - satu composable `NowPlayingScreen` ~560 baris
  dengan ~35 `remember` state. Hero artwork diimplementasikan 3x (curved/poster/default) +
  varian docked; matematika mini-cover->hero diduplikasi; `PlayerProgress` dipanggil di 4
  tempat, `HardwareVolume` 3; string "Playing from ..." copy-paste. `QueueCanvas`
  (~340 baris) melayani dua layar sekaligus lewat parameter `lyrics: List<LyricLine>?` dan
  berbagi satu `LazyListState` untuk dua daftar berbeda.
  *Saran: pecah jadi `PlayerHero`, `PlayerPanel`, `PlayerDock`, dan pisahkan halaman lyrics
  dari queue.*
- **`EngineCoordinator.kt` (618 baris)** - mencampur minting URL, routing engine, state
  machine fallback (3 blok retry hampir identik di `:326-378`), restore checkpoint, dan
  audio-device tracking dalam satu class.
- **`PlaybackService.kt`** - berisi debugging command QA (`SONORA_LAB`, `:191-238`)
  langsung di service produksi; sebaiknya dipindah ke kelas debug (`@VisibleForTesting` /
  source set debug).
- **`LyricsSources.kt` (36 KB)** - semua provider lirik dalam satu file; lebih mudah
  dirawat bila satu provider satu file dengan interface bersama.
- **`HttpFlacInputSource.kt`** - ring buffer SPSC ditulis tangan; logikanya cukup hati-hati
  (tidak ada data race yang terkonfirmasi), tapi kompleksitasnya tinggi dan sebaiknya
  diberi stress test konkurensi.

---

## 5. Yang Sudah Baik (jangan di-rusak)

- Kredensial dienkripsi at-rest, tidak ada secret ter-commit, backup dikecualikan penuh.
- Room: tanpa `fallbackToDestructiveMigration`, tanpa query main-thread, migrasi 1->9
  lengkap dan cocok dengan schema; semua query berparameter.
- OAuth/deep-link: PKCE + validasi state, ID token Google diverifikasi lengkap.
- Native C++: tidak ditemukan overflow/OOB/UAF/double-free; validasi JNI (direct buffer,
  panjang array, local ref di loop) rapi; callback audio bebas lock/alokasi/JNI.
- Parser dibatasi: LRC <=1 MB, baris <=16 KB, CUE dan sidecar diberi limit; FLAC metadata
  divalidasi.
- UpdateChecker tidak pernah menginstal APK; build script memverifikasi SHA-256 APK yang
  terpasang.
- Ada test unit maupun instrumentasi yang cukup luas.

---

## 6. Urutan Perbaikan yang Disarankan

1. Pindahkan `MediaCodecPcmEngine` play/pause/refreshRoute ke IO scope/command queue
   sendiri + jangan `join()` dari main thread (H1, H2, H6).
2. Batasi command untuk controller tak terpercaya di `onConnect` (S1).
3. Perbaiki lifecycle video player/AndroidView di Now Playing dan baca posisi via
   `snapshotFlow` (H3, H4).
4. Pause core sebelum `configureOutput` saat playing, atau toleran `resume()` pada state
   Playing (H5).
5. Tambahkan cap ukuran body addon, validasi scheme URL addon, dan mutex untuk ekstraksi
   YTM (S2, S3, S7).
6. Ubah scan library ke foreground/expedited worker atau chunk resumable (data M1).
7. Bereskan race reset ring saat seek dan null-deref `canSeek()` mode PCM
   (`decoder_core.h`).

---

## 7. Status Perbaikan

Diperbarui 17 Desember 2026.

### Sudah diperbaiki

- **H1** - `MediaCodecPcmEngine.play()/pause()/refreshRoute()` kini berjalan serial di
  command lane pada IO scope engine sendiri (dengan guard token per generasi), bukan di
  main looper. `pauseForRouteChange()` juga dipindah ke IO.
- **H2** - `releaseLocked()`/`restartDecodeAt()` hanya merilis codec/extractor setelah
  thread decode benar-benar berhenti; bila `join()` timeout, resource diserahkan ke
  reaper thread yang menunggu thread zombie keluar.
- **H6** - `EngineCoordinator` memakai `launchGuarded` (exception di-log dan disurfacekan)
  untuk semua pekerjaan playback fire-and-forget; `MediaCodecPcmEngine.pause()` tidak
  lagi melempar, callback Direct PCM diberi guard token + `runCatching`, ekstraksi video
  background diamankan.
- **H7** - InnerTubeX dinaikkan dari v0.7.0 ke v0.13.2 (v0.14.0 tidak dipakai: metadata
  Kotlin 2.5.0 tidak bisa dibaca compiler proyek 2.3.20, batas baca 2.4.0). Ekstraksi YTM
  dibatasi `withTimeout(25 dtk)` tanpa percobaan kedua, dan URL hasil mint di-probe dengan
  ranged GET 2 byte sebelum dibuka engine. Bila probe mengembalikan 401/403/410, client itu
  di-exclude dan URL di-mint ulang (maks 3 percobaan) alih-alih diserahkan ke player.
  Ekstraksi video background dihapus seluruhnya dari `EngineCoordinator`,
  `YtmStreamResolver` dan UI (detail di bagian tersendiri). Uji di device Redmi:
  `probe=206`, `open engine=PCM_BRIDGE success=true`, AudioTrack berjalan >40 detik.
- **H3** - posisi playback di Now Playing dibaca lewat `snapshotFlow` di dalam
  `LaunchedEffect`, bukan di composition.
- **H4** - `AndroidView` video diberi blok `update`, dan `TrackVideoSurface` me-rebind
  texture view saat ExoPlayer diganti (`rememberUpdatedState` + `DisposableEffect`).
- **S1** - `PlaybackService.onConnect` membatasi player command untuk controller tak
  terpercaya (transport + read saja; tanpa ganti queue / set media item).
- **S2** - ekstraksi YouTube Music diserialkan dengan `Mutex` karena satu instance
  `InnerTube` dipakai bersama.
- **S3** - body response addon dibaca dengan batas keras 4 MiB.
- **S7** - URL stream dari addon divalidasi: hanya `http`/`https` yang diteruskan ke player.
- **S5** - `requestKey` di-escape dengan `JSONObject.quote` sebelum masuk ke source JS.
- **S6** - body `GenerateIT` dibangun dengan `JSONArray` (bukan konkatenasi string).
- **S11** - `webViewBadImpl` sekarang `@Volatile`.
- **M3 (YTM)** - pembacaan AndroidKeyStore/`activeSession()` di `refreshYtmHome`/`refreshYtmExplore`
  dipindah ke dalam coroutine IO, tidak lagi di main thread.
- **M2 (playback)** - `MediaExtractor`/`MediaCodec` di-assign ke field sebelum operasi yang
  bisa gagal, jadi `releaseLocked()` benar-benar merilisnya saat open gagal.
- **Native #2** - `pcmSeek` menunggu producer ack (`producers` counter) sebelum
  `ring.resetQuiescent()`, sehingga reset tidak menimpa `writeIndex` di tengah `push`.
- **Native #3** - `Engine::configure` mem-pause core dulu bila stream lama ditutup saat
  masih Playing, sehingga `resume()` setelah configure tidak gagal `InvalidState`.
- **Native #4** - `canSeek()` mengembalikan `InvalidState` bila `activeSource` null
  (mode PCM), menutup null-deref di `seek()`.
- **Native #5** - cast output ke int32 dijaga `std::isfinite` (NaN/Inf tidak lagi UB).
- **Native #6** - `processing()` memperhitungkan `dry`/`bypass`, jadi fast path integer
  tidak melewati mix dry saat EQ flat.
- **Native #1** - `writePcm` kini membedakan abort karena seek/close (`-2`) dari kegagalan
  nyata (`-1`); caller tidak lagi bisa mem-poison generasi baru karena membaca abort
  sebagai error.
- **M3 (UI)** - `SearchField` diberi label aksesibilitas (field, tombol submit, tombol clear).

### Lockscreen (17 Des 2026)

- Toggle "Show when the screen wakes" di Settings -> APPEARANCE (plus tile
  Quick Settings "SONORA Lockscreen"): membuka player lockscreen saat layar
  menyala dalam kondisi terkunci, dengan prompt izin "display over other apps".
- Overlay menutup dirinya setelah unlock asli (fingerprint/pattern).
- Layout DISC disamakan dengan referensi (`docs/reference`): piringan polos
  berwarna artwork gelap (bukan vinyl hitam), arc progress tipis, artwork
  bulat dengan label artist/album menimpa, heading inline aksen, rail tinggi
  dengan ikon aksen.
- COVER: jam dibuat ringkas supaya cover mendapat ruang lebih besar.

### Drive di Library/Albums (17 Des 2026)

- File yang di-list dari folder Drive langsung di-index ke tabel tracks,
  jadi muncul di Library/Albums/Artists segera setelah import (judul =
  nama file, artist/album = "Google Drive").
- Track Drive yang diputar langsung didaftarkan (tanpa menunggu ambang
  15 detik history) dan diperkaya metadata/cover-nya bila stream punya.

### Google Drive streaming (17 Des 2026)

- `DriveFolder` sekarang mem-parse tiga bentuk halaman: embedded list view, blob
  `_DRIVE_ivd` (JSON ter-escape), dan pasangan `"<id>","<nama>"` lama; hanya file audio
  yang diambil, pembacaan halaman dibatasi 4 MiB, hasil di-cache 5 menit, dan error
  membedakan "kosong / tidak publik" dari kegagalan jaringan.
- `DriveStream` (baru) me-resolve URL stream yang benar: mengikuti form halaman konfirmasi
  Drive, memvalidasi `Content-Type`, cache 20 menit, dan `forget()` saat player melaporkan
  URL mati. `EngineCoordinator` memakai resolver ini untuk `drive://` (bukan lagi
  `DriveLink.downloadUrl` mentah).
- Listing folder rekursif ke subfolder (BFS, maksimal 64 folder / kedalaman 4).
- Saat file Drive diputar, `DriveStream.metadata()` membaca title/artist/album/durasi dan
  cover tertanam lewat `MediaMetadataRetriever`; cover disimpan sekali di cache dan
  dipakai sebagai artwork queue (thumbnail muncul di mini player, Now Playing, dan
  notifikasi).
- Test: embedded view, `_DRIVE_ivd`, form konfirmasi, dan pemisahan folder-vs-file
  ditambahkan ke `DriveLinkTest`.

Verifikasi: unit test app lulus; build release belum bisa dipasang (file dex sedang
dikunci proses build lain, dan install di device menunggu konfirmasi MIUI).

### Batch lanjutan (17 Des 2026)

Diperbaiki dan ter-compile (unit test app lulus; build native final menunggu modul
native selesai diedit sesi lain):

- **M1 (data)** - `FlacScanWorker` dipromosikan ke foreground service (`getForegroundInfo`
  + `setForeground`, permission `FOREGROUND_SERVICE_DATA_SYNC`), jadi scan panjang tidak
  dibunuh WorkManager di menit ke-10. Bila promosi tidak diizinkan OS, scan tetap jalan
  dengan budget lama.
- **M2 (data)** - MediaStore tidak lagi meng-index file yang sudah tercakup folder SAF
  (dicek volume + relative path), sehingga satu file tidak muncul dua kali.
- **L1 (data)** - index `tracks.folder` + migrasi Room 9->10.
- **L9 (data)** - `DATE_MODIFIED` MediaStore dinormalisasi ke milidetik.
- **L2 (data)** - halaman playlist Spotify dibaca dengan cap 4 MiB + cek response code.
- **M5 (playback)** - urutan queue asli dipulihkan saat shuffle dimatikan (bila queue
  belum berubah sejak diacak), posisi item yang sedang diputar dipertahankan.
- **L2 (playback)** - history listening di-drain dulu sebelum service scope dibatalkan.
- **L5 (playback)** - polling 100 ms hanya meng-invalidate state bila ada perubahan nyata.
- **L7 (playback)** - future custom command tidak bisa menggantung saat scope dibatalkan.
- **L3 (ytm)** - kontinuan PoToken dibersihkan saat cancellation; iterasi
  `synchronizedMap` dikunci.

Masih terbuka: cleanup struktural besar (`NowPlayingScreen`, `EngineCoordinator`),
S8/S9/S10 (risiko diterima), dan peringatan ukuran PoToken dari dependency eksternal.

Tidak diubah (sengaja): S8 (menambah `HttpOnly` bisa mematahkan halaman login Google),
S9 (key Musixmatch publik hasil scrape, fallback masih berguna), S10 (pin checksum
repository Ivy butuh perubahan infrastruktur dependency).

### Video background dihapus (17 Des 2026)

Fitur video background (ekstraksi kedua per track, ExoPlayer bisu, TextureView/PlayerView
di Now Playing) dihapus dari UI, `EngineCoordinator` dan `YtmStreamResolver`. Alasannya:
ekstraksi video bersaing dengan ekstraksi audio (satu `InnerTube` bersama), menambah mint
PoToken dan beban CPU, dan tidak pernah kritis untuk playback. Dengan ini H3/H4 (video
player lifecycle) juga hilang sebagai kelas masalah.

### HTTP 403 pada stream YTM (17 Des 2026)

Saat diuji di Redmi 2312DRA50G, sesekali URL googlevideo yang baru di-mint ditolak
`HTTP 403` saat dibuka (`RangeHttpDataSource: Range request at 0 failed: HTTP 403`),
disertai peringatan PoToken berukuran di luar rentang wajar (88 byte; kode
mengharapkan 110-128). Peringatan PoToken berasal dari integrasi BotGuard/cipher di
dependency InnerTubeX dan JS Google.

Penanganan di SONORA sekarang:

- URL di-probe (ranged GET 2 byte dengan header yang sama seperti playback) sebelum
  diserahkan ke engine. 401/403/410 -> client di-exclude, URL dihapus dari cache, dan
  di-mint ulang (maks 3 percobaan); bila masih ditolak hasilnya error jelas, bukan
  buffering.
- `RangeHttpMediaDataSource` gagal cepat: tidak ada lagi fallback ke HTTP source
  bawaan MediaExtractor yang menahan ~32 detik pada URL 403.
- Header stream kini benar-benar dikirim di fallback Media3.
- `forget(videoId)` dipanggil saat open gagal, jadi URL yang barusan gagal tidak
  pernah dipakai ulang dari cache.

Hasil uji ulang: 7 track YTM berbeda berhasil (`probe=206`,
`open engine=PCM_BRIDGE success=true`) dan AudioTrack berjalan normal; kasus 403
tidak berhasil direproduksi pada pengujian ini.

### Slider, posisi dan stutter YTM (17 Des 2026)

- **Posisi beku** - `MediaCodecPcmEngine.refreshLocked()` kini memanggil
  `direct?.refreshDiagnostics()` sebelum snapshot (seperti engine FLAC native), jadi
  playback head AudioTrack diteruskan ke native dan `positionMs` benar-benar maju.
  Bukti log: `poll state=Playing pos=2880ms ...` lalu `pos=5920ms` (sebelumnya 0 terus).
- **Seek tidak tersedia** - `DecoderCore.canSeek()` mengizinkan mode PCM lewat flag
  `pcmMode` sambil tetap menolak `seek()` FLAC saat `activeSource` null. Session kini
  mengekspos aksi seek (`actions` bertambah 4352 = SEEK_TO + SEEK_TO_MEDIA_ITEM).
- **Slider tak bisa digeser** - `ElasticSlider` kini memetakan gesture tap/drag di
  seluruh track ke nilai slider (bukan hanya di thumb yang tidak digambar), lalu
  memanggil `onFinish` saat dilepas.
- **Live-seek badai** - untuk track streamed (`ytm:`/`addon:`) seek hanya dilakukan saat
  slider dilepas; sebelumnya tiap 500 ms seek me-restart extractor/decoder dari awal.
- **Resume sebelum buffer** - setelah seek output tetap di-gate sampai target ter-decode
  dan ring terisi >=300 ms (fallback 60 dtk). Sebelumnya output langsung di-resume
  sehingga `ring starved` ribuan kali; sekarang `starv=0` sepanjang seek 3,2 menit.
- **Ring PCM** - kapasitas ~2 detik (dari 0,5 detik) + prefill 700 ms saat open.
- **Diagnostik** - log `poll ...`, `ring starved`, `xruns`, dan cache `reuse stream`.
- **Read-ahead cache** - `RangeHttpMediaDataSource` menyimpan jendela 256 KB per koneksi,
  jadi banyak read kecil MediaExtractor (header WebM, lompatan SeekHead/Cues) tidak
  membuka koneksi HTTP baru tiap kali. Terukur: `data-source` 6850 ms -> 2611 ms.
- **Loading diukur di device** - open YTM lewat PCM bridge 13,8 dtk: dispose 0 ms,
  extract 6,0-7,5 dtk, engine-open 7,0 dtk (data-source 6,85 dtk, codec 67 ms,
  prefill 87 ms), play 0,2-0,3 dtk. Setelah read-ahead: engine-open 2,8 dtk, total
  10,3 dtk. Biaya terbesar yang tersisa adalah ekstraksi URL di InnerTubeX saat
  client terpilih butuh cipher solve.
- **Routing YTM** - hasil uji: open lewat PCM bridge butuh 3-12 detik (setup extractor,
  codec, negosiasi output, prefill) sedangkan Media3 0,7 detik; seek WebM/Opus di bridge
  harus mendekode dari awal (~50 detik untuk lompatan 3 menit) sedangkan seek Media3
  langsung. Karena itu YTM kini diputar lewat Media3; PCM bridge tetap dipakai untuk
  addon non-FLAC. Perbaikan posisi/seek/stutter di atas tetap berlaku untuk jalur bridge.

Verifikasi: `:core-audio:testDebugUnitTest` + `:app:testDebugUnitTest` lulus
(45 + 151 test, 0 gagal); build release terpasang di device. Uji seek YTM di device:
posisi maju normal dan seek 3,2 menit pulih tanpa underrun.

### Uji perangkat (17 Des 2026)

- Build release bertanda tangan keystore proyek dipasang in-place di
  Redmi 2312DRA50G (`garnet`) via wireless ADB - data user aman.
- App diluncurkan dan memutar satu track YouTube Music (Opus) sampai posisi
  berjalan normal: tidak ada crash, ANR, atau `FATAL EXCEPTION` di logcat.
- Catatan dari device (belum tentu dari perubahan ini): log
  `RenderInspector: QueueBuffer time out` berulang dan RSS app naik tajam
  saat Now Playing aktif - kandidat investigasi performa berikutnya.
- Native test suite dijalankan langsung di device: `sonora_native_tests`
  PASS (ring SPSC, packing PCM, EQ, clamp seek) dan `sonora_core_tests`
  PASS 5.932.788 assertion (seek FLAC nyata, PCM bridge seek/resume,
  recovery input rusak/terpotong, stabilitas FD/thread).

### M6. Seek / reopen me-mint ulang stream YTM, mahal dan bisa gagal total
**Gejala:** saat lagu di-slide, playback berhenti lalu buffering lama.
**Bukti (log device):** setiap seek/reopen memanggil ekstraksi ulang; satu
ekstraksi memakan 2-15 detik (EJS cipher solve) dan bisa berakhir
`usableAudio=0` / `resultCount=0`, ditambah peringatan PoToken berulang
(`[obtainPoToken] Token size 88 bytes may be outside expected range (110-128)`).
Tanpa URL baru, playback tidak bisa dilanjutkan.
**Perbaikan:** `YtmStreamResolver` kini menyimpan stream yang baru di-mint
dan menggunakannya kembali sampai 10 menit (key: videoId + audio/video +
tier kualitas); cache dihapus saat URL ditolak (`onRefused`) atau sesi
berganti. Seek dalam rentang itu tidak lagi mengekstrak ulang.
**Sisa:** ekstraksi pertama per track/sesi tetap lambat karena cipher solving
ada di dependency InnerTubeX (di luar kode SONORA); peringatan ukuran
PoToken berasal dari JS Google sendiri.
**Tindak lanjut:** cache reuse di atas sempat menahan URL yang sudah mati
selama 10 menit (semua retry memakai URL yang sama sampai cache kedaluwarsa -
gejala "nunggu 10 menit baru bisa muter"). Sekarang `YtmStreamResolver.forget()`
dipanggil setiap kali playback YTM gagal (open gagal, bridge gagal, engine
Error), jadi URL yang gagal langsung dibuang dan retry selalu mint segar.

### Belum dikerjakan

Sisa temuan di atas (S4-S11, M1-M5 data/playback, L1-L10, temuan native C++, dan
pembersihan struktur) masih terbuka. Peringatan ukuran PoToken (88 byte) tetap
berasal dari integrasi BotGuard/JS di dependency InnerTubeX dan belum diperbaiki.
