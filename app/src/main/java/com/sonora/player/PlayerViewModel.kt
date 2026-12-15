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
import com.sonora.playback.*
import com.sonora.core.audio.OutputBackend
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject

data class LibraryState(val history: List<PlayHistoryEntity> = emptyList(),val favorites: Set<String> = emptySet(),val playlists: List<PlaylistEntity> = emptyList(),val playlistTracks: List<PlaylistTrackEntity> = emptyList(),val tracks: List<Track> = emptyList(),val folders: List<ScannedFolderEntity> = emptyList(),val loading: Boolean=false,val scanMessage: String="",val error: String?=null)
data class ReplayState(val range: ReplayRange = ReplayRange.Yearly, val summary: ReplaySummary = ReplaySummary())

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
 val playback=connection.state
 // The lab detail includes the playback head on every tick. Only structured fields drive the UI.
 val diagnostics=PlaybackRuntime.diagnostics.map { it.copy(detail = "") }.distinctUntilChanged()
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
 val backend=PlaybackRuntime.backend.asStateFlow()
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
  PlaybackRuntime.backend.value=runCatching {OutputBackend.valueOf(preferenceStore.getString("preferredBackend",OutputBackend.Auto.name)!!)}.getOrDefault(OutputBackend.Auto)
  PlaybackRuntime.fallback.value=restored.forceMedia3Fallback
  viewModelScope.launch {dao.observeTracks().collect {rows -> mutableLibrary.value=mutableLibrary.value.copy(tracks=rows.map {it.track()})}}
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
  val ordered=if(shuffle) tracks.shuffled() else tracks
  ordered.firstOrNull()?.let {connection.play(ordered,it.id)}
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
 fun selectBackend(backend: OutputBackend) {preferenceStore.edit { putString("preferredBackend",backend.name) };PlaybackRuntime.selectBackend(backend)}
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
   .putBoolean("showTechnicalSpecs",value.showTechnicalSpecs)
  }
  PlaybackRuntime.gaplessPreopen.value=value.gaplessPreopen
  PlaybackRuntime.pauseOnNoisy.value=value.pauseOnHeadsetDisconnect
  PlaybackRuntime.selectFallback(value.forceMedia3Fallback)
 }
 private fun loadSettings()=SonoraSettings(
  forceMedia3Fallback=preferenceStore.getBoolean("forceMedia3Fallback",false),
  gaplessPreopen=preferenceStore.getBoolean("gaplessPreopen",true),
  pauseOnHeadsetDisconnect=preferenceStore.getBoolean("pauseOnHeadsetDisconnect",true),
  showReplayGainInfo=preferenceStore.getBoolean("showReplayGainInfo",false),
  playerTheme=PlayerTheme.entries.find { it.name == preferenceStore.getString("playerTheme",null) } ?: PlayerTheme.Default,
  reducedEffects=preferenceStore.getBoolean("reducedEffects",false),
  dynamicArtworkTint=preferenceStore.getBoolean("dynamicArtworkTint",true),
  showTechnicalSpecs=preferenceStore.getBoolean("showTechnicalSpecs",true),
 )
 fun exportBackup(uri: Uri) {viewModelScope.launch {
  runCatching {withContext(Dispatchers.IO) {
   val database=LibraryDatabase.get(getApplication());val dao=database.library()
   val history=dao.allHistory();val playlists=dao.allPlaylists();val entries=dao.allPlaylistTracks();val favorites=dao.allFavorites()
   val events=database.history().allEvents()
   val root=JSONObject().put("format","sonora-local-backup").put("version",1).put("createdAt",System.currentTimeMillis())
   root.put("history",JSONArray().apply {history.forEach {put(JSONObject().put("trackId",it.trackId).put("playCount",it.playCount).put("totalListenedMs",it.totalListenedMs).put("lastPlayedAt",it.lastPlayedAt))}})
   root.put("playlists",JSONArray().apply {playlists.forEach {put(JSONObject().put("id",it.id).put("name",it.name).put("pinned",it.pinned))}})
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
   val playlists=buildList {val rows=array("playlists");for(i in 0 until rows.length()) rows.optJSONObject(i)?.let {add(PlaylistEntity(it.getString("id"),it.getString("name"),it.optBoolean("pinned")))}}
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
