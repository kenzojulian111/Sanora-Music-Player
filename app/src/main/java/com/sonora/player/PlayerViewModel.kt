package com.sonora.player

import androidx.core.content.edit

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.sonora.data.*
import com.sonora.data.history.*
import com.sonora.qobuz.QobuzApiClient
import com.sonora.qobuz.QobuzAuthState
import com.sonora.ytm.*
import com.sonora.playback.*
import com.sonora.core.audio.OutputBackend
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject

private const val SIMILAR_QUEUE_TARGET = 25

data class LibraryState(val downloads: List<DownloadRecord> = emptyList(),val history: List<PlayHistoryEntity> = emptyList(),val favorites: Set<String> = emptySet(),val playlists: List<PlaylistEntity> = emptyList(),val playlistTracks: List<PlaylistTrackEntity> = emptyList(),val tracks: List<Track> = emptyList(),val folders: List<ScannedFolderEntity> = emptyList(),val loading: Boolean=false,val scanMessage: String="",val error: String?=null)
data class ReplayState(val range: ReplayRange = ReplayRange.Yearly, val summary: ReplaySummary = ReplaySummary())
data class YtmSearchUiState(val loading: Boolean=false,val songs: List<YtmSong> = emptyList(),val error: String?=null)
data class YtmHomeUiState(val sections: List<com.sonora.ytm.YtmHomeSection> = emptyList(),val loading: Boolean=false,val error: String?=null,val accountKey: String?=null)
data class YtmBrowseUiState(val accountKey: String?=null,val browseId: String?=null,val title: String="",val songs: List<YtmSong> = emptyList(),val loading: Boolean=false,val error: String?=null)
data class YtmLibraryUiState(val liked: List<YtmSong> = emptyList(),val playlists: List<com.sonora.ytm.YtmShelfItem> = emptyList(),val loading: Boolean=false,
 val accountKey: String?=null,val cachedPlaylists: List<YtmPlaylistCache> = emptyList(),val likedCount: Int?=null,val error: String?=null)
data class YtmExploreUiState(val sections: List<com.sonora.ytm.YtmMoodSection> = emptyList(),val loading: Boolean=false)
data class AddonSearchUiState(val loading: Boolean=false,val songs: List<com.sonora.addon.AddonSong> = emptyList(),val error: String?=null)
data class DriveSearchUiState(val driveId: String?=null,val folderId: String?=null,val folderFiles: List<com.sonora.playback.DriveFile> = emptyList(),val folderLoading: Boolean=false,val folderError: String?=null)
data class UpdateInfo(val tag: String,val url: String)

class PlayerViewModel(application: Application): AndroidViewModel(application) {
 private val scanner=FlacLibraryScanner(application)
 private val dao=LibraryDatabase.get(application).library()
 private val connection=PlaybackConnection(application)
 suspend fun observeProgress(lifecycle: androidx.lifecycle.Lifecycle)=connection.observeProgress(lifecycle)
 private val mutableLibrary=MutableStateFlow(LibraryState())
 val library=mutableLibrary.asStateFlow()
 val searchQuery=MutableStateFlow("")
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 val searchResults=searchQuery.flatMapLatest {query ->
  if(query.isBlank()) flowOf(emptyList()) else dao.search(query.trim()).map {rows -> rows.map {it.track()}}
 }.stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
 fun search(query: String) {searchQuery.value=query}
 private val ytmStore=YtmAuthStore(getApplication())
 private val ytmClient=YtmInnerTubeClient(ytmStore)
 private val ytmPlaylists=YtmPlaylistRepository(LibraryDatabase.get(application).cache(),ytmStore,ytmClient)
 // The same search box drives catalogue search: debounced, cancellable, and
 // a pasted watch link resolves to that one track first.
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 val ytmSearch=searchQuery.debounce(400).flatMapLatest {query ->
  val q=query.trim()
  if(q.isBlank()) flowOf(YtmSearchUiState()) else flow {
   emit(YtmSearchUiState(loading=true))
   try {
    val directId=Regex("https://(?:(?:music[.]|www[.])?youtube[.]com/watch[?]v=|youtu[.]be/)([a-zA-Z0-9_-]{11})(?:[?&].*)?").matchEntire(q)?.groupValues?.get(1)
    val songs=mutableListOf<com.sonora.ytm.YtmSong>()
    if(directId!=null) runCatching {YtmParser.parseWatchQueue(ytmClient.next(directId))}.getOrDefault(emptyList()).firstOrNull()?.let {songs+=it}
    if(directId==null) {
     songs+=YtmParser.songsDeep(ytmClient.search(q))
     // The ALL response is one mixed page (top results, videos, albums...);
     // the dedicated Songs filter returns a much longer song shelf. Merge
     // both, ALL order first, deduped when emitted below.
     try { songs+=YtmParser.songsDeep(ytmClient.search(q,com.sonora.ytm.YtmSearchFilter.SONG)) }
     catch(e: CancellationException) {throw e}
     catch(_: Exception) { /* keep the ALL results */ }
     try { songs+=YtmParser.songsDeep(ytmClient.search(q,com.sonora.ytm.YtmSearchFilter.VIDEO)) }
     catch(e: CancellationException) {throw e}
     catch(_: Exception) { /* keep songs from ALL + SONG */ }
    }
    emit(YtmSearchUiState(songs=songs.distinctBy {it.videoId}))
   } catch(e: CancellationException) {throw e}
   catch(e: Exception) {emit(YtmSearchUiState(error="YouTube Music search unavailable. Check your connection."))}
  }
 }.flowOn(Dispatchers.IO).stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),YtmSearchUiState())
 // Addon catalogues (FLAC/AAC from user-configured addon servers), searched
 // alongside YouTube Music on the same debounced query.
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 val addonSearch=searchQuery.debounce(500).flatMapLatest {query ->
  val q=query.trim()
  if(q.isBlank()) flowOf(AddonSearchUiState()) else flow {
   emit(AddonSearchUiState(loading=true))
   try {
    emit(AddonSearchUiState(songs=com.sonora.addon.AddonStreamResolver.searchAll(getApplication(),q)))
   } catch(e: CancellationException) {throw e}
   catch(e: Exception) {emit(AddonSearchUiState(error="Addon search unavailable."))}
  }
 }.flowOn(Dispatchers.IO).stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),AddonSearchUiState())
 // A pasted Google Drive shared-file link surfaces as one playable row;
 // a folder link lists its audio files (best effort, no API key).
 val driveSearch=searchQuery.debounce(300).flatMapLatest {query ->
  val text=query.trim()
  val folder=com.sonora.playback.DriveLink.parseFolderId(text)
  if(folder!=null) flow {
   emit(DriveSearchUiState(folderId=folder,folderLoading=true))
   try {
    val files=com.sonora.playback.DriveFolder.list(folder)
    indexDriveFiles(files)
    // A Drive file's cover is only extracted when it plays; reuse the cached
    // library artwork so already-played files show it in the listing.
    val cached=if(files.isEmpty()) emptyMap() else dao.tracksByIds(files.map {"drive://${it.id}"}).associateBy {it.id}
    emit(DriveSearchUiState(folderId=folder,folderFiles=files.map { f ->
     val artwork=cached["drive://${f.id}"]?.artworkUri
     if(artwork!=null) f.copy(artworkUri=artwork) else f
    }))
   } catch(e: CancellationException) {throw e}
   catch(_: Exception) {emit(DriveSearchUiState(folderId=folder,folderError="Couldn't list this folder. Check the link sharing."))}
  } else flowOf(DriveSearchUiState(driveId=com.sonora.playback.DriveLink.parseId(text)))
 }.flowOn(Dispatchers.IO).stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),DriveSearchUiState())
 /** Adds Drive files to the library so Albums/Artists/Library show them. */
 private suspend fun indexDriveFiles(files: List<com.sonora.playback.DriveFile>) {
  val rows=files.mapNotNull { file ->
   val id="drive://${file.id}"
   if(dao.trackById(id)!=null) null
   else TrackEntity.from(Track(id,id,file.name.substringBeforeLast('.'),"Google Drive","Google Drive",
    0,null,null,folder="Google Drive"))
  }
  if(rows.isNotEmpty()) dao.put(rows)
  android.util.Log.i("SonoraDrive","drive index files=${files.size} added=${rows.size}")
 }
 // In-app update notice: checked at most daily against the public GitHub
 // latest release. Updating in place keeps data and sign-ins untouched.
 val updateAvailable=MutableStateFlow<UpdateInfo?>(null)
 private val updatePrefs by lazy { getApplication<android.app.Application>().getSharedPreferences("app_update",android.content.Context.MODE_PRIVATE) }
 fun checkForUpdate(force: Boolean=false) {
  viewModelScope.launch(Dispatchers.IO) {
   val now=System.currentTimeMillis()
   if(!force && now-updatePrefs.getLong("lastCheckAt",0L) < 24*60*60*1000L) return@launch
   updatePrefs.edit().putLong("lastCheckAt",now).apply()
   val latest=com.sonora.data.UpdateChecker.fetchLatest() ?: return@launch
   if(com.sonora.data.UpdateChecker.isNewer(latest.tag,com.sonora.BuildConfig.VERSION_NAME) && latest.tag!=updatePrefs.getString("dismissedTag","")) {
    updateAvailable.value=UpdateInfo(latest.tag,latest.url)
   }
  }
 }
 fun dismissUpdate() {
  updateAvailable.value?.let { updatePrefs.edit().putString("dismissedTag",it.tag).apply() }
  updateAvailable.value=null
 }
 private val mutableYtmHome=MutableStateFlow(YtmHomeUiState())
 val ytmHome=mutableYtmHome.asStateFlow()
 private var ytmHomeLoadedAt=0L
 private var ytmHomeJob: Job? = null
 fun refreshYtmHome(force: Boolean=false) {
  ytmHomeJob?.cancel()
  ytmHomeJob=viewModelScope.launch(Dispatchers.IO) {
   val key=ytmPlaylists.accountKey()
   ensureActive()
   if (key == null) {mutableYtmHome.value=YtmHomeUiState();return@launch}
   val now=System.currentTimeMillis()
   val previous=mutableYtmHome.value.takeIf { it.accountKey==key } ?: YtmHomeUiState(accountKey=key)
   if(!force && previous.sections.isNotEmpty() && now-ytmHomeLoadedAt<10*60*1000) return@launch
   mutableYtmHome.value=previous.copy(loading=true,error=null)
   runCatching {YtmParser.homeSections(ytmClient.browse("FEmusic_home"))}
    .onSuccess {ensureActive();mutableYtmHome.value=YtmHomeUiState(sections=it,accountKey=key);ytmHomeLoadedAt=System.currentTimeMillis()}
    .onFailure {ensureActive();mutableYtmHome.value=previous.copy(loading=false,error="YouTube Music home unavailable.")}
  }
 }
 private val ytmBrowseRevision=MutableStateFlow(0L)
 private val ytmBrowseTarget=MutableStateFlow<Pair<String,String?>?>(null)
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 val ytmBrowse=combine(ytmBrowseTarget,YtmAuthStore.changes,ytmBrowseRevision) { target,_,_ -> target }.flatMapLatest {target ->
  if(target==null) flowOf(YtmBrowseUiState()) else flow {
   val (id,params)=target
   val key=ytmPlaylists.accountKey()
   val cached=if(key!=null && id.startsWith("VL")) ytmPlaylists.cachedSongs(key,id) else emptyList()
   val title=if(key!=null) LibraryDatabase.get(getApplication()).cache().playlist(key,id)?.title.orEmpty() else ""
   emit(YtmBrowseUiState(accountKey=key,browseId=id,title=title,songs=cached,loading=true))
   try {
    if(key!=null && id.startsWith("VL")) {
     val songs=ytmPlaylists.loadSongs(key,id)
     val saved=LibraryDatabase.get(getApplication()).cache().playlist(key,id)
     if(ytmPlaylists.accountKey()==key) emit(YtmBrowseUiState(accountKey=key,browseId=id,title=saved?.title.orEmpty(),songs=songs))
    } else {
     val response=ytmClient.browse(id,params)
     val songs=YtmParser.parsePlaylistPage(response).songs.ifEmpty {YtmParser.songsDeep(response)}
     emit(YtmBrowseUiState(accountKey=key,browseId=id,title=YtmParser.browseTitle(response),songs=songs))
    }
   } catch(e: CancellationException) {throw e}
   catch(_: Exception) {emit(YtmBrowseUiState(accountKey=key,browseId=id,title=title,songs=cached,error="Could not refresh YTM. Showing cached tracks; check your connection or sign in again."))}
  }
 }.flowOn(Dispatchers.IO).stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),YtmBrowseUiState())
 fun loadYtmBrowse(browseId: String, params: String?=null) {ytmBrowseTarget.value=browseId to params;ytmBrowseRevision.value++}
 private val mutableYtmExplore=MutableStateFlow(YtmExploreUiState())
 val ytmExplore=mutableYtmExplore.asStateFlow()
 private var ytmExploreKey: String?=null
 fun refreshYtmExplore() {
  viewModelScope.launch(Dispatchers.IO) {
   // Keystore + encrypted-file read: never on the caller's (main) thread.
   val key=ytmStore.activeSession()?.let {"${it.accountId}:${it.activeProfileId}"}
   if(mutableYtmExplore.value.sections.isNotEmpty() && key==ytmExploreKey) return@launch
   // Explore browsing works signed-out too (the moods catalogue is public);
   // the key only separates caches per account.
   mutableYtmExplore.update {it.copy(loading=true)}
   runCatching {YtmParser.parseMoodAndGenres(ytmClient.browse("FEmusic_moods_and_genres"))}
    .onSuccess {sections ->
     // Tile artwork: the first shelf item's cover inside each mood category
     // (first section only, fetched in parallel; genres stay colour tiles).
     val enriched=sections.mapIndexed {index,section ->
      if(index!=0) section else section.copy(items=coroutineScope {
       section.items.map {item -> async(Dispatchers.IO) {
        val artwork=runCatching {
         YtmParser.homeSections(ytmClient.browse(item.browseId,item.params))
          .flatMap {it.items}.firstOrNull {it.artworkUrl!=null}?.artworkUrl
        }.getOrNull()
        item.copy(artworkUrl=artwork)
       }}.awaitAll()
      })
     }
     mutableYtmExplore.value=YtmExploreUiState(sections=enriched);ytmExploreKey=key
    }
    .onFailure {if(it is CancellationException) throw it; mutableYtmExplore.value=YtmExploreUiState()}
  }
 }
 fun enqueueTrack(track: Track, next: Boolean) {connection.enqueue(track,next)}
 fun enqueueTracks(tracks: List<Track>) {connection.enqueueAll(tracks)}

 /**
  * Fills the queue with songs like the one now playing: same genre (and
  * artist/album neighbours) from the local library first, the YouTube Music
  * radio for streamed tracks, then addon/Qobuz catalogue searches as
  * supplements. Duplicates against the current queue are skipped.
  */
 fun fillQueueWithSimilar() {
  viewModelScope.launch(Dispatchers.IO) {
   val state = playback.value
   val currentId = state.currentId ?: return@launch
   val current = state.queue.firstOrNull { it.id == currentId }
    ?: library.value.tracks.firstOrNull { it.id == currentId } ?: return@launch
   val queuedIds = state.queue.map { it.id }.toSet()
   val candidates = linkedMapOf<String, Track>()
   fun offer(track: Track) {
    if (track.id != currentId && track.id !in queuedIds) candidates.putIfAbsent(track.id, track)
   }
   fun offerLocalByGenreAndArtist() {
    val genre = current.genre.trim()
    if (genre.isNotBlank()) {
     library.value.tracks
      .filter { it.genre.equals(genre, ignoreCase = true) }
      .sortedBy { if (it.artist.equals(current.artist, ignoreCase = true)) 0 else 1 }
      .forEach(::offer)
    }
    library.value.tracks.filter {
     it.artist.equals(current.artist, ignoreCase = true) ||
      (current.album.isNotBlank() && it.album.equals(current.album, ignoreCase = true))
    }.forEach(::offer)
   }
   suspend fun offerYtmRadio() {
    val seedId = current.id.removePrefix("ytm:").takeIf { Regex("""[A-Za-z0-9_-]{11}""").matches(it) }
     ?: current.uri.substringAfterLast('/').takeIf { Regex("""[A-Za-z0-9_-]{11}""").matches(it) }
     ?: YtmParser.songsDeep(ytmClient.search("${current.title} ${current.artist}"))
      .firstOrNull { it.title.equals(current.title, ignoreCase = true) }?.videoId
    if (seedId != null) {
     YtmParser.parseWatchQueue(ytmClient.next(seedId)).forEach { offer(it.toTrack()) }
    }
   }
   try {
    if (current.id.startsWith("ytm:")) {
     runCatching { offerYtmRadio() }
     offerLocalByGenreAndArtist()
    } else {
     offerLocalByGenreAndArtist()
     if (candidates.size < SIMILAR_QUEUE_TARGET) runCatching { offerYtmRadio() }
    }
    if (candidates.size < SIMILAR_QUEUE_TARGET) {
     runCatching {
      com.sonora.addon.AddonStreamResolver.searchAll(
       getApplication(),
       listOf(current.genre.trim(), current.artist).filter { it.isNotBlank() }.joinToString(" "),
      ).forEach { offer(it.toTrack()) }
     }
    }
    if (candidates.size < SIMILAR_QUEUE_TARGET) {
     runCatching {
      val qobuz = QobuzApiClient.get(getApplication())
      if (qobuz.account.state.value == QobuzAuthState.ACTIVE) {
       qobuz.search(current.genre.ifBlank { current.artist }, false).forEach(::offer)
      }
     }
    }
   } catch (cancelled: CancellationException) {
    throw cancelled
   }
   val batch = candidates.values.take(SIMILAR_QUEUE_TARGET).toList()
   if (batch.isNotEmpty()) withContext(Dispatchers.Main) { enqueueTracks(batch) }
  }
 }
 private val mutableYtmLibrary=MutableStateFlow(YtmLibraryUiState())
 val ytmLibrary=mutableYtmLibrary.asStateFlow()
 private var ytmLibraryJob: Job? = null
 private val libraryRefresh = LibraryRefreshGate()
 fun refreshYtmLibrary(force: Boolean = false) {
  val revision = YtmAuthStore.changes.value
  if (!libraryRefresh.begin(revision, android.os.SystemClock.elapsedRealtime(), ytmLibraryJob?.isActive == true, force)) return
  ytmLibraryJob?.cancel()
  ytmLibraryJob = viewModelScope.launch(Dispatchers.IO) {
   val key = ytmPlaylists.accountKey()
   ensureActive()
   if(key == null) { mutableYtmLibrary.value=YtmLibraryUiState(); return@launch }
   // Clear the old identity before reading this identity's cache or network.
   if(mutableYtmLibrary.value.accountKey != key) mutableYtmLibrary.value=YtmLibraryUiState(accountKey=key)
   fun publish(rows: List<YtmPlaylistCache>, liked: List<YtmSong>, loading: Boolean, error: String? = null) {
    if(YtmAuthStore.changes.value != revision || ytmPlaylists.accountKey() != key) return
    val visible=rows.filter { it.browseId != "VLLM" }
    mutableYtmLibrary.value=YtmLibraryUiState(liked=liked,
     playlists=visible.map {YtmShelfItem(it.title,it.subtitle,it.thumbnail,browseId=it.browseId)},
     cachedPlaylists=visible, likedCount=rows.find {it.browseId=="VLLM"}?.trackCount,
     accountKey=key, loading=loading,error=error)
   }
   var rows=ytmPlaylists.cached(key)
   var liked=ytmPlaylists.cachedSongs(key,"VLLM")
   publish(rows,liked,true)
   var problem: String?=null
   try { rows=ytmPlaylists.refresh(key) }
   catch(e: CancellationException) {throw e}
   catch(_: Exception) {problem="YTM refresh unavailable. Showing cached playlists; check your connection or sign in again."}
   publish(rows,liked,true,problem)
   try {
    liked=ytmPlaylists.loadSongs(key,"VLLM")
    rows=ytmPlaylists.cached(key)
   } catch(e: CancellationException) {throw e}
   catch(_: Exception) {if(problem==null) problem="Liked Music could not refresh. Showing saved data."}
   publish(rows,liked,false,problem)
  }
 }

 val playback=connection.state
 // The report sheet reads the live frame counter directly. Neither clock belongs
 // in the state collected by MainActivity, even when the decoder detail is empty.
 val diagnostics=PlaybackRuntime.diagnostics.map { it.copy(detail = "", progress = null) }.distinctUntilChanged()
 private val replayRange=MutableStateFlow(ReplayRange.Yearly)
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 val replay=replayRange.flatMapLatest { range ->
  LibraryDatabase.get(application).history().observeWindow(range.since(),range.until())
   .combine(library.map { it.tracks }.distinctUntilChanged()) { events, tracks ->
    ReplayState(range, ReplayAnalytics.calculate(events, tracks))
   }
 }.flowOn(Dispatchers.Default).stateIn(viewModelScope,SharingStarted.WhileSubscribed(),ReplayState())
 val replayYears=LibraryDatabase.get(application).history().observe(0).map {events ->
  (events.map {java.time.Instant.ofEpochMilli(it.playedAtEpochMs).atZone(java.time.ZoneId.systemDefault()).year}+java.time.Year.now().value).distinct().sortedDescending()
 }.flowOn(Dispatchers.Default).stateIn(viewModelScope,SharingStarted.WhileSubscribed(),listOf(java.time.Year.now().value))
 val fallback=PlaybackRuntime.fallback.asStateFlow()
 private val preferenceStore=application.getSharedPreferences("sonora_playback_settings",Context.MODE_PRIVATE)
 private val mutableSettings=MutableStateFlow(loadSettings())
 val settings=mutableSettings.asStateFlow()
 private val mutableBackupStatus=MutableStateFlow("")
 val backupStatus=mutableBackupStatus.asStateFlow()
 private var mediaPermission=false
 init {
  val restored=mutableSettings.value
  PlaybackRuntime.gaplessPreopen.value=restored.gaplessPreopen
  PlaybackRuntime.pauseOnNoisy.value=restored.pauseOnHeadsetDisconnect
  PlaybackRuntime.offlineShuffleMode.value=restored.offlineShuffleMode
  PlaybackRuntime.fallback.value=restored.forceMedia3Fallback
  viewModelScope.launch {
   getApplication<Application>().offlineShuffleModeFlow().collect { stored ->
    val mode = stored?.let(::parseOfflineShuffleMode) ?: mutableSettings.value.offlineShuffleMode
    if (stored == null) getApplication<Application>().writeOfflineShuffleMode(mode)
    if (mutableSettings.value.offlineShuffleMode != mode) mutableSettings.update { it.copy(offlineShuffleMode = mode) }
    PlaybackRuntime.offlineShuffleMode.value = mode
   }
  }
  viewModelScope.launch {
   val aliases = mutableMapOf<String, Set<String>>()
   val registry = LibraryDatabase.get(application).cache().observeDownloads().distinctUntilChanged().map { records ->
    aliases.keys.retainAll(records.mapTo(hashSetOf()) { it.uri })
    val byUri = buildMap {
     for (record in records) {
      val paths = aliases.getOrPut(record.uri) { downloadUriAliases(application, record.uri) }
      for (path in paths) put(path, record)
     }
    }
    records to byUri
   }
   dao.observeTracks().combine(registry) { rows, (records, byUri) ->
    val local = rows.sortedBy { row -> if(byUri[row.uri]?.trackId==row.id) 0 else 1 }.map { row ->
        val record = byUri[row.uri]
        if(record == null) row.track().copy(isDownloaded=false)
        else row.track().copy(id=record.trackId,uri=record.uri,isDownloaded=true)
    }.distinctBy { it.uri to it.startFrame }
    val indexed = local.mapTo(hashSetOf()) { it.uri }
    val tracks = local + records.filterNot { it.uri in indexed }.map { it.track() }
    tracks to records
   }.flowOn(Dispatchers.IO).collect { (tracks, records) -> mutableLibrary.update { it.copy(tracks=tracks, downloads=records) } }
  }
  // Saved Drive folders re-join the library after a restart, so imported files
  // stay in Albums/Artists without reopening the link (best effort, bounded).
  viewModelScope.launch(Dispatchers.IO) {
   runCatching {com.sonora.playback.DriveSources.all(getApplication())}.getOrDefault(emptyList())
    .take(3).forEach { folder ->
     runCatching {indexDriveFiles(com.sonora.playback.DriveFolder.list(folder))}
      .onFailure {android.util.Log.w("SonoraDrive","drive re-index failed for $folder",it)}
    }
  }
  viewModelScope.launch {dao.observeFolders().collect {rows -> mutableLibrary.value=mutableLibrary.value.copy(folders=rows)}}
  viewModelScope.launch {dao.observeHistory().collect {rows -> mutableLibrary.update {it.copy(history=rows)}}}
  viewModelScope.launch {dao.observeFavorites().collect {rows -> mutableLibrary.update {it.copy(favorites=rows.toSet())}}}
  viewModelScope.launch {dao.observePlaylists().collect {rows -> mutableLibrary.update {it.copy(playlists=rows)}}}
  viewModelScope.launch {dao.observePlaylistTracks().collect {rows -> mutableLibrary.update {it.copy(playlistTracks=rows)}}}
  viewModelScope.launch {
   WorkManager.getInstance(application).getWorkInfosForUniqueWorkFlow(FlacScanWorker.UNIQUE_WORK_NAME).collectLatest { infos ->
    val active=infos.lastOrNull {it.state in setOf(WorkInfo.State.ENQUEUED,WorkInfo.State.BLOCKED,WorkInfo.State.RUNNING)}
    val latest=active ?: infos.lastOrNull()
    val message=latest?.progress?.getString(FlacScanWorker.KEY_PROGRESS).orEmpty()
    val error=if(latest?.state==WorkInfo.State.FAILED) latest.outputData.getString(FlacScanWorker.KEY_ERROR) ?: "Local library scan failed" else null
    mutableLibrary.update {it.copy(loading=active!=null,scanMessage=message,error=error ?: if(active!=null || latest?.state==WorkInfo.State.SUCCEEDED) null else it.error)}
   }
  }
  scheduleInitialScanIfNeeded()
  checkForUpdate()
  // StateFlow emits once on startup and again on every account change.
  // Home and Explore fetch their feeds only when the tab becomes visible.
  viewModelScope.launch {YtmAuthStore.changes.collectLatest {refreshYtmLibrary()}}
 }
 private fun scheduleInitialScanIfNeeded() {
  viewModelScope.launch(Dispatchers.IO) {
   if (InitialLibraryScanPolicy.shouldRunInitialScan(dao.getTrackCount(), dao.getFolderCount())) {
    FlacScanScheduler.enqueue(
     getApplication(), includeMediaStore=false, forceFull=false, policy=androidx.work.ExistingWorkPolicy.KEEP,
    )
   }
  }
 }
 fun refresh(allowed: Boolean=mediaPermission,forceFull: Boolean=false) {
  mediaPermission=allowed
  mutableLibrary.update {it.copy(loading=true,error=null)}
  FlacScanScheduler.enqueue(getApplication(),allowed,forceFull)
 }
 fun fullRescan()=refresh(mediaPermission,forceFull=true)
 fun addFolder(uri: Uri) {viewModelScope.launch {try {
  scanner.addFolder(uri)
  mutableLibrary.update {it.copy(loading=true,error=null)}
  FlacScanScheduler.enqueue(
   getApplication(), includeMediaStore=mediaPermission, forceFull=false,
   policy=androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE,
  )
 } catch(e: Exception) {mutableLibrary.update {it.copy(error=e.message)}}}}
 fun permissionGranted() {mediaPermission=true}
 fun permissionLost() {mediaPermission=false}
 fun play(id: String)=connection.play(library.value.tracks,id)
 fun playGroup(tracks: List<Track>,shuffle: Boolean=false) {
  tracks.firstOrNull()?.let { connection.play(tracks, it.id, shuffle) }
 }
 fun playSelection(tracks: List<Track>,id: String)=connection.play(tracks,id)
 fun enqueue(id: String,next: Boolean) {library.value.tracks.find {it.id==id}?.let {connection.enqueue(it,next)}}
 fun removeFolder(uri: String) {viewModelScope.launch {runCatching {scanner.removeFolder(uri)}.onFailure {e -> mutableLibrary.update {it.copy(error=e.message)}}}}
 fun pinPlaylist(id: String) {library.value.playlists.find {it.id==id}?.let {p -> viewModelScope.launch {dao.putPlaylist(p.copy(pinned=!p.pinned))}}}
 fun replayRange(range: ReplayRange) {replayRange.value=range}
 fun favorite(id: String) {viewModelScope.launch {dao.toggleFavorite(id)}}
 fun createPlaylist(name: String) {if(name.isNotBlank()) viewModelScope.launch {dao.putPlaylist(PlaylistEntity(java.util.UUID.randomUUID().toString(),name.trim()))}}
 fun addToPlaylist(playlist: String,id: String) {viewModelScope.launch {dao.putPlaylistTrack(PlaylistTrackEntity(playlist,id,library.value.playlistTracks.count {it.playlistId==playlist}))}}
 fun toggle()=connection.toggle()
 fun seek(position: Long)=connection.seek(position)
 fun next()=connection.next()
 fun previous()=connection.previous()
 fun repeat()=connection.repeat()
 fun shuffle()=connection.shuffle()
 fun selectBackend(backend: OutputBackend) {
  viewModelScope.launch { PlaybackRuntime.selectBackend(getApplication(), backend) }
 }
 fun selectFallback(enabled: Boolean)=updateSettings(mutableSettings.value.copy(forceMedia3Fallback=enabled))
 fun updateSettings(value: SonoraSettings) {
  mutableSettings.value=value
  preferenceStore.edit {
   putBoolean("forceMedia3Fallback",value.forceMedia3Fallback)
   .putBoolean("gaplessPreopen",value.gaplessPreopen)
   .putBoolean("pauseOnHeadsetDisconnect",value.pauseOnHeadsetDisconnect)
   .putBoolean("showReplayGainInfo",value.showReplayGainInfo)
   .putString("playerTheme",value.playerTheme.name)
   .putBoolean("reducedEffects",value.reducedEffects)
   .putBoolean("dynamicArtworkTint",value.dynamicArtworkTint)
   .putBoolean("pureAmoled",value.pureAmoled)
   .putBoolean("showTechnicalSpecs",value.showTechnicalSpecs)
   .putBoolean("vinylLockscreen",value.vinylLockscreen)
   .putFloat("animationSpeed",value.animationSpeed)
   .putString("renderProfile",value.renderProfile)
   .putString("offlineShuffleMode",value.offlineShuffleMode.name)
  }
  PlaybackRuntime.gaplessPreopen.value=value.gaplessPreopen
  PlaybackRuntime.pauseOnNoisy.value=value.pauseOnHeadsetDisconnect
  PlaybackRuntime.offlineShuffleMode.value=value.offlineShuffleMode
  viewModelScope.launch { getApplication<Application>().writeOfflineShuffleMode(value.offlineShuffleMode) }
  PlaybackRuntime.selectFallback(value.forceMedia3Fallback)
 }
 private fun loadSettings()=SonoraSettings(
  forceMedia3Fallback=preferenceStore.getBoolean("forceMedia3Fallback",false),
  gaplessPreopen=preferenceStore.getBoolean("gaplessPreopen",true),
  pauseOnHeadsetDisconnect=preferenceStore.getBoolean("pauseOnHeadsetDisconnect",true),
  showReplayGainInfo=preferenceStore.getBoolean("showReplayGainInfo",false),
  playerTheme=preferenceStore.getString("playerTheme",null).let { saved ->
   if (saved.equals("Reel", ignoreCase = true)) PlayerTheme.Cassette
   else PlayerTheme.entries.find { it.name.equals(saved, ignoreCase = true) } ?: PlayerTheme.Vinyl
  },
  reducedEffects=preferenceStore.getBoolean("reducedEffects",false),
  dynamicArtworkTint=preferenceStore.getBoolean("dynamicArtworkTint",true),
  pureAmoled=preferenceStore.getBoolean("pureAmoled",false),
  showTechnicalSpecs=preferenceStore.getBoolean("showTechnicalSpecs",true),
  vinylLockscreen=preferenceStore.getBoolean("vinylLockscreen",true),
  animationSpeed=preferenceStore.getFloat("animationSpeed",1f).takeIf { it in listOf(0.5f,0.75f,1f,1.25f,1.5f,2f) } ?: 1f,
  renderProfile=preferenceStore.getString("renderProfile",null)?.takeIf { it in listOf("Ultra","Balanced","Performance") } ?: "Balanced",
  offlineShuffleMode=parseOfflineShuffleMode(preferenceStore.getString("offlineShuffleMode",OfflineShuffleMode.RANDOM.name)),
 )
 fun exportBackup(uri: Uri) {viewModelScope.launch {
  runCatching {withContext(Dispatchers.IO) {
   val database=LibraryDatabase.get(getApplication());val dao=database.library()
   val history=dao.allHistory();val playlists=dao.allPlaylists();val entries=dao.allPlaylistTracks();val favorites=dao.allFavorites()
   val events=database.history().allEvents()
   val root=JSONObject().put("format","sonora-local-backup").put("version",1).put("createdAt",System.currentTimeMillis())
   root.put("history",JSONArray().apply {history.forEach {put(JSONObject().put("trackId",it.trackId).put("playCount",it.playCount).put("totalListenedMs",it.totalListenedMs).put("lastPlayedAt",it.lastPlayedAt))}})
   root.put("playlists",JSONArray().apply {playlists.forEach {put(JSONObject().put("id",it.id).put("name",it.name).put("pinned",it.pinned).put("coverUrl",it.coverUrl).put("origin",it.origin))}})
   root.put("playlistTracks",JSONArray().apply {entries.forEach {put(JSONObject().put("playlistId",it.playlistId).put("trackId",it.trackId).put("position",it.position))}})
   root.put("favorites",JSONArray().apply {favorites.forEach {put(JSONObject().put("trackId",it))}})
   root.put("playbackEvents",JSONArray().apply {events.forEach {put(JSONObject().put("eventId",it.eventId).put("trackId",it.trackId).put("playedAtEpochMs",it.playedAtEpochMs).put("listenedDurationMs",it.listenedDurationMs).put("hourOfDay",it.hourOfDay).put("dateKey",it.dateKey))}})
   getApplication<Application>().contentResolver.openOutputStream(uri,"wt")?.use {it.write(root.toString(2).toByteArray(Charsets.UTF_8))} ?: error("Could not open the selected backup file")
  }}.onSuccess {mutableBackupStatus.value="Backup saved on this device."}.onFailure {mutableBackupStatus.value=it.message ?: "Could not export backup."}
 }}
 fun importBackup(uri: Uri) {viewModelScope.launch {
  runCatching {withContext(Dispatchers.IO) {
   val text=getApplication<Application>().contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {it.readText()} ?: error("Could not read the selected backup file")
   val root=JSONObject(text);require(root.optString("format")=="sonora-local-backup" && root.optInt("version")==1) {"This file is not a supported SONORA backup."}
   fun array(key: String)=root.optJSONArray(key) ?: JSONArray()
   val history=buildList {val rows=array("history");for(i in 0 until rows.length()) rows.optJSONObject(i)?.let {add(PlayHistoryEntity(it.getString("trackId"),it.optLong("playCount"),it.optLong("totalListenedMs"),it.optLong("lastPlayedAt")))}}
   val playlists=buildList {val rows=array("playlists");for(i in 0 until rows.length()) rows.optJSONObject(i)?.let {add(PlaylistEntity(it.getString("id"),it.getString("name"),it.optBoolean("pinned"),it.optString("coverUrl").takeIf {v -> v.isNotBlank() && v!="null"},it.optString("origin").takeIf {v -> v.isNotBlank() && v!="null"}))}}
   val entries=buildList {val rows=array("playlistTracks");for(i in 0 until rows.length()) rows.optJSONObject(i)?.let {add(PlaylistTrackEntity(it.getString("playlistId"),it.getString("trackId"),it.optInt("position")))}}
   val favorites=buildList {val rows=array("favorites");for(i in 0 until rows.length()) rows.optJSONObject(i)?.optString("trackId")?.takeIf {it.isNotBlank()}?.let {add(FavoriteEntity(it))}}
   val events=buildList {val rows=array("playbackEvents");for(i in 0 until rows.length()) rows.optJSONObject(i)?.let {add(com.sonora.data.history.PlaybackHistoryEntity(it.getString("eventId"),it.getString("trackId"),it.getLong("playedAtEpochMs"),it.getLong("listenedDurationMs"),it.optInt("hourOfDay"),it.optString("dateKey")))}}
   val database=LibraryDatabase.get(getApplication());database.withTransaction {database.library().putHistory(history);playlists.forEach {database.library().putPlaylist(it)};database.library().putPlaylistTracks(entries);database.library().addFavorites(favorites);database.history().putAll(events)}
   playlists.size to events.size
  }}.onSuccess {(playlistCount,eventCount) -> mutableBackupStatus.value="Restored $playlistCount playlists and $eventCount listening sessions. Local audio files were left in place."}.onFailure {mutableBackupStatus.value=it.message ?: "Could not restore backup."}
 }}
 fun selectQueue(index: Int)=connection.selectQueue(index)
 fun moveQueueItem(fromIndex: Int,toIndex: Int)=connection.moveQueueItem(fromIndex,toIndex)
 override fun onCleared() {connection.close();super.onCleared()}
}

private fun parseOfflineShuffleMode(value: String?): OfflineShuffleMode = when (value?.uppercase()) {
 "BY_GENRE", "BYGENRE" -> OfflineShuffleMode.BY_GENRE
 else -> OfflineShuffleMode.RANDOM
}
