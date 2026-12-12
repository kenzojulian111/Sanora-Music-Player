package com.sonora.player

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sonora.data.*
import com.sonora.playback.*
import com.sonora.core.audio.OutputBackend
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class LibraryState(val history: List<PlayHistoryEntity> = emptyList(),val favorites: Set<String> = emptySet(),val playlists: List<PlaylistEntity> = emptyList(),val playlistTracks: List<PlaylistTrackEntity> = emptyList(),val tracks: List<Track> = emptyList(),val folders: List<ScannedFolderEntity> = emptyList(),val loading: Boolean=false,val scanMessage: String="",val error: String?=null)
class PlayerViewModel(application: Application): AndroidViewModel(application) {
 private val scanner=FlacLibraryScanner(application)
 private val dao=LibraryDatabase.get(application).library()
 private val connection=PlaybackConnection(application,viewModelScope)
 private val mutableLibrary=MutableStateFlow(LibraryState())
 val library=mutableLibrary.asStateFlow()
 val playback=connection.state
 val diagnostics=PlaybackRuntime.diagnostics.asStateFlow()
 val replayRange=MutableStateFlow(com.sonora.data.history.ReplayRange.Lifetime)
 @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
 val replayEvents=replayRange.flatMapLatest {LibraryDatabase.get(application).history().observe(it.since())}.stateIn(viewModelScope,SharingStarted.WhileSubscribed(5000),emptyList())
 val backend=PlaybackRuntime.backend.asStateFlow()
 private var scanJob: Job?=null
 private var mediaPermission=false
 init {
  viewModelScope.launch {dao.observeTracks().collect {rows -> mutableLibrary.value=mutableLibrary.value.copy(tracks=rows.map {it.track()})}}
  viewModelScope.launch {dao.observeFolders().collect {rows -> mutableLibrary.value=mutableLibrary.value.copy(folders=rows)}}
  viewModelScope.launch {dao.observeHistory().collect {rows -> mutableLibrary.update {it.copy(history=rows)}}}
  viewModelScope.launch {dao.observeFavorites().collect {rows -> mutableLibrary.update {it.copy(favorites=rows.toSet())}}}
  viewModelScope.launch {dao.observePlaylists().collect {rows -> mutableLibrary.update {it.copy(playlists=rows)}}}
  viewModelScope.launch {dao.observePlaylistTracks().collect {rows -> mutableLibrary.update {it.copy(playlistTracks=rows)}}}
  refresh(false)
 }
 fun refresh(allowed: Boolean=mediaPermission) {
  mediaPermission=allowed
  if(scanJob?.isActive==true) return
  scanJob=viewModelScope.launch {
   mutableLibrary.value=mutableLibrary.value.copy(loading=true,error=null)
   try {scanner.scan(allowed) {message -> mutableLibrary.update {it.copy(scanMessage=message)}}}
   catch(e: CancellationException) {throw e}
   catch(e: Exception) {mutableLibrary.update {it.copy(error=e.message ?: "Unable to scan library")}}
   finally {mutableLibrary.update {it.copy(loading=false,scanMessage="")}}
  }
 }
 fun addFolder(uri: Uri) {viewModelScope.launch {try {scanner.addFolder(uri);refresh()} catch(e: Exception) {mutableLibrary.update {it.copy(error=e.message)}}}}
 fun permissionLost() {mediaPermission=false}
 fun play(id: String)=connection.play(library.value.tracks,id)
 fun playGroup(tracks: List<Track>,shuffle: Boolean=false) {if(tracks.isNotEmpty()) connection.play(if(shuffle) tracks.shuffled() else tracks,tracks.let {if(shuffle) it.random().id else it.first().id})}
 fun replayRange(range: com.sonora.data.history.ReplayRange) {replayRange.value=range}
 fun favorite(id: String) {viewModelScope.launch {if(id in library.value.favorites) dao.removeFavorite(id) else dao.addFavorite(FavoriteEntity(id))}}
 fun createPlaylist(name: String) {if(name.isNotBlank()) viewModelScope.launch {dao.putPlaylist(PlaylistEntity(java.util.UUID.randomUUID().toString(),name.trim()))}}
 fun addToPlaylist(playlist: String,id: String) {viewModelScope.launch {dao.putPlaylistTrack(PlaylistTrackEntity(playlist,id,library.value.playlistTracks.count {it.playlistId==playlist}))}}
 fun toggle()=connection.toggle()
 fun seek(position: Long)=connection.seek(position)
 fun next()=connection.next()
 fun previous()=connection.previous()
 fun repeat()=connection.repeat()
 fun shuffle()=connection.shuffle()
 fun selectBackend(backend: OutputBackend)=PlaybackRuntime.selectBackend(backend)
 fun selectQueue(index: Int)=connection.selectQueue(index)
 override fun onCleared() {connection.close();super.onCleared()}
}
