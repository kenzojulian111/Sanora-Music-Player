package com.sonora.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonora.core.audio.*
import com.sonora.ui.nowplaying.NowPlayingScreen
import com.sonora.ui.library.LibraryHome
import com.sonora.data.*
import com.sonora.player.LibraryState
import com.sonora.playback.PlaybackState

@Composable
fun PlayerScreen(library: LibraryState, playback: PlaybackState, signal: AudioSignalPathDiagnostics,
 backend: OutputBackend, hasPermission: Boolean, onPermission: ()->Unit,onSettings: ()->Unit,
 onRefresh: ()->Unit,onAddFolder: ()->Unit,onPlay: (String)->Unit,onPlayGroup: (List<Track>,Boolean)->Unit,
 onToggle: ()->Unit,onSeek: (Long)->Unit,onNext: ()->Unit,onPrevious: ()->Unit,onQueueSelect: (Int)->Unit,
 onFavorite: (String)->Unit,onCreatePlaylist: (String)->Unit,onAddToPlaylist: (String,String)->Unit,
 onRepeat: ()->Unit,onShuffle: ()->Unit,onBackend: (OutputBackend)->Unit,onTheme: ()->Unit) {
 var home by rememberSaveable {mutableStateOf(true)}
 var special by rememberSaveable {mutableStateOf<String?>(null)}
 var createPlaylist by remember {mutableStateOf(false)}
 var more by remember {mutableStateOf(false)}
 var history by remember {mutableStateOf(false)}
 var profile by remember {mutableStateOf(false)}
 var tab by rememberSaveable {mutableIntStateOf(0)}
 var group by rememberSaveable {mutableStateOf<String?>(null)}
 var query by rememberSaveable {mutableStateOf("")}
 var nowPlaying by rememberSaveable {mutableStateOf(false)}
 val track=library.tracks.find {it.id==playback.currentId}
 val groups=remember(library.tracks,tab) {library.tracks.groupBy {when(tab) {1->it.album;2->it.artist;3->it.folder;else->""}}}
 val groupName=if(tab==3) library.folders.find {it.uri==group}?.name ?: group else group
 val baseTracks=when {
  special=="liked" -> library.tracks.filter {it.id in library.favorites}
  special=="cue" -> library.tracks.filter {it.endFrame!=null}
  special?.startsWith("playlist:")==true -> {val ids=library.playlistTracks.filter {it.playlistId==special!!.removePrefix("playlist:")}.map {it.trackId}.toSet();library.tracks.filter {it.id in ids}}
  group!=null -> groups[group].orEmpty()
  else -> library.tracks
 }
 val tracks=baseTracks.filter {query.isBlank() || (it.title+it.artist+it.album).contains(query,true)}
 BackHandler(!home || group!=null || special!=null) {group=null;special=null;home=true}
 Surface(Modifier.fillMaxSize(),color=MaterialTheme.colorScheme.background) {
  Column(Modifier.fillMaxSize().safeDrawingPadding()) {
   if(!home) Row(Modifier.fillMaxWidth().padding(start=24.dp,end=12.dp,top=12.dp),verticalAlignment=Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
     Text("S O N O R A",style=MaterialTheme.typography.titleMedium)
     Text("THE LOCAL LISTENING ROOM",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.secondary)
    }
    SymbolButton(Symbol.Sun,"Switch light or dark theme",onTheme)
    SymbolButton(Symbol.Refresh,"Rescan library",onRefresh,!library.loading)
   }
   if(!home && group==null) {
    Column(Modifier.padding(horizontal=24.dp,vertical=20.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
     Text(special?.let {if(it=="liked") "Liked Music" else if(it=="cue") "CUE albums" else library.playlists.find {p -> "playlist:${p.id}"==it}?.name ?: "Collection"} ?: "Library",style=MaterialTheme.typography.headlineLarge)
     Text("${library.tracks.size} tracks ? On your device",color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodyMedium)
     Spacer(Modifier.height(4.dp))
     OutlinedTextField(query,{query=it},singleLine=true,modifier=Modifier.fillMaxWidth(),placeholder={Text("Search your library")},shape=RoundedCornerShape(16.dp))
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal=24.dp),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
     if(special==null) listOf("Tracks","Albums","Artists","Folders").forEachIndexed { i,label ->
      FilterChip(tab==i,{tab=i;group=null},label={Text(label)})
     }
    }
   } else if(!home) Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically) {
    SymbolButton(Symbol.Back,"Back to library",{group=null})
    Text(groupName ?: "Collection",style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
   }
   if(library.loading) {LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal=24.dp));Text(library.scanMessage,Modifier.padding(horizontal=24.dp,vertical=6.dp),style=MaterialTheme.typography.labelSmall)}
   library.error?.let {Text(it,Modifier.padding(horizontal=24.dp),color=MaterialTheme.colorScheme.error)}
   if(!hasPermission && library.tracks.isEmpty()) {
    Text("Choose a music folder, or allow device audio access.",Modifier.padding(horizontal=24.dp,vertical=8.dp),style=MaterialTheme.typography.bodyMedium)
    Row(Modifier.padding(horizontal=16.dp)) {TextButton(onPermission) {Text("Allow audio access")};TextButton(onSettings) {Text("App settings")}}
   }
   if(!home && (tab==3 || library.tracks.isEmpty())) {
    OutlinedButton(onAddFolder,Modifier.padding(horizontal=24.dp,vertical=8.dp)) {Glyph(Symbol.Plus);Spacer(Modifier.width(8.dp));Text("Add FLAC folder")}
   }
   Box(Modifier.weight(1f)) {
    if(home) LibraryHome(library,onSection={section -> home=false;special=if(section==4) "cue" else null;tab=if(section==4) 0 else section;group=null},onLiked={home=false;special="liked";tab=0},onPlaylist={id ->home=false;special="playlist:$id";tab=0},onCreate={createPlaylist=true},onHistory={history=true},onProfile={profile=true})
    else if(group!=null || tab==0) {
     LazyColumn(contentPadding=PaddingValues(start=24.dp,end=24.dp,bottom=20.dp),verticalArrangement=Arrangement.spacedBy(2.dp)) {
      if(group!=null) item {
       Column(Modifier.fillMaxWidth().padding(vertical=16.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(14.dp)) {
        CoverArt(tracks.firstOrNull(),Modifier.widthIn(max=260.dp).fillMaxWidth().aspectRatio(1f))
        Text(groupName ?: "Collection",style=MaterialTheme.typography.headlineMedium)
        Text("${tracks.size} tracks",color=MaterialTheme.colorScheme.onSurfaceVariant)
        tracks.map {it.formatLabel()}.distinct().take(3).forEach {FormatBadge(it)}
        Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
         Button({onPlayGroup(tracks,false)},enabled=tracks.isNotEmpty()) {Glyph(Symbol.Play);Spacer(Modifier.width(6.dp));Text("Play")}
         OutlinedButton({onPlayGroup(tracks,true)},enabled=tracks.isNotEmpty()) {Glyph(Symbol.Shuffle);Spacer(Modifier.width(6.dp));Text("Shuffle")}
        }
       }
      }
      items(tracks,key={it.id}) { t -> TrackRow(t,t.id==playback.currentId,{if(group!=null || special!=null) onPlayGroup(tracks.dropWhile {it.id!=t.id},false) else onPlay(t.id)}) }
      if(tracks.isEmpty() && !library.loading) item {EmptyCollection()}
     }
    } else if(tab==1) {
     val entries=groups.entries.filter {(it.key+it.value.firstOrNull()?.artist).contains(query,true)}.toList()
     LazyVerticalGrid(GridCells.Adaptive(144.dp),contentPadding=PaddingValues(24.dp),horizontalArrangement=Arrangement.spacedBy(16.dp),verticalArrangement=Arrangement.spacedBy(24.dp)) {
      gridItems(entries,key={it.key}) { entry ->
       Column(Modifier.clickable {group=entry.key},verticalArrangement=Arrangement.spacedBy(8.dp)) {
        CoverArt(entry.value.firstOrNull(),Modifier.fillMaxWidth().aspectRatio(1f))
        Text(entry.key,style=MaterialTheme.typography.titleMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
        Text("${entry.value.first().artist} ? ${entry.value.size} tracks",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
       }
      }
     }
    } else {
     LazyColumn(contentPadding=PaddingValues(24.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
      items(groups.entries.filter {it.key.contains(query,true)}.toList(),key={it.key}) {entry ->
       val title=if(tab==3) library.folders.find {it.uri==entry.key}?.name ?: entry.key else entry.key
       Row(Modifier.fillMaxWidth().clipShape().clickable {group=entry.key}.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
        if(tab==3) Glyph(Symbol.Folder,Modifier.size(36.dp)) else CoverArt(entry.value.firstOrNull(),Modifier.size(56.dp))
        Column(Modifier.weight(1f)) {Text(title,style=MaterialTheme.typography.titleMedium);Text("${entry.value.size} tracks",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
       }
      }
      if(groups.isEmpty()) item {EmptyCollection()}
     }
    }
   }
   playback.error?.let {Text(it,Modifier.padding(horizontal=24.dp,vertical=8.dp),color=MaterialTheme.colorScheme.error,style=MaterialTheme.typography.bodySmall)}
   if(playback.currentId!=null) MiniPlayerBar(playback,track,{nowPlaying=true},onToggle,onNext)
   GlassSurface(Modifier.fillMaxWidth().padding(start=16.dp,end=16.dp,bottom=8.dp)) {
    Row(Modifier.fillMaxWidth().padding(vertical=5.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
     listOf(Triple(Symbol.Library,"Library",0),Triple(Symbol.Library,"Albums",1),Triple(Symbol.Folder,"Folders",3),Triple(Symbol.Search,"Search",5)).forEach { (icon,label,target) ->
      val selected=if(target==0) home else !home && target==tab
      Column(Modifier.clickable {special=null;group=null;home=target==0;tab=if(target==5) 0 else target}.padding(horizontal=12.dp,vertical=7.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)) {
       CompositionLocalProvider(LocalContentColor provides if(selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant) {Glyph(icon);Text(label,style=MaterialTheme.typography.labelSmall)}
      }
     }
    }
   }
  }
 }
 if(nowPlaying) Dialog(onDismissRequest={nowPlaying=false},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
  NowPlayingScreen(playback,track,signal,backend,playback.currentId in library.favorites,{playback.currentId?.let(onFavorite)},{more=true},{nowPlaying=false},onToggle,onSeek,onNext,onPrevious,onRepeat,onShuffle,onBackend,onQueueSelect)
 }
 if(createPlaylist) {
  var name by remember {mutableStateOf("")}
  AlertDialog(onDismissRequest={createPlaylist=false},title={Text("New local playlist")},text={OutlinedTextField(name,{name=it},label={Text("Name")},singleLine=true)},confirmButton={TextButton({onCreatePlaylist(name);createPlaylist=false},enabled=name.isNotBlank()) {Text("Create")}},dismissButton={TextButton({createPlaylist=false}) {Text("Cancel")}})
 }
 if(more) AlertDialog(onDismissRequest={more=false},title={Text("Add to playlist")},text={Column {if(library.playlists.isEmpty()) Text("Create a playlist in your Library first.");library.playlists.forEach {playlist -> TextButton({playback.currentId?.let {onAddToPlaylist(playlist.id,it)};more=false}) {Text(playlist.name)}}}},confirmButton={TextButton({more=false}) {Text("Done")}})
 if(history) AlertDialog(onDismissRequest={history=false},title={Text("Listening history")},text={Column(Modifier.verticalScroll(rememberScrollState())) {library.history.sortedByDescending {it.lastPlayedAt}.take(30).forEach {entry -> Text(library.tracks.find {it.id==entry.trackId}?.title ?: "Unavailable track",style=MaterialTheme.typography.titleMedium);Text("${entry.playCount} plays ? ${entry.totalListenedMs/60000} min",style=MaterialTheme.typography.bodySmall);Spacer(Modifier.height(12.dp))};if(library.history.isEmpty()) Text("Your listening history will appear here.")}},confirmButton={TextButton({history=false}) {Text("Done")}})
 if(profile) AlertDialog(onDismissRequest={profile=false},title={Text("Your local library")},text={Column {Text("${library.tracks.size} tracks ? ${library.folders.size} music folders");Text("Stored on this device. No account required.");TextButton(onTheme) {Text("Switch light / dark")}}},confirmButton={TextButton({profile=false}) {Text("Done")}})
}
private fun Modifier.clipShape()=this.background(androidx.compose.ui.graphics.Color.Transparent,RoundedCornerShape(16.dp))
@Composable private fun EmptyCollection() {
 Column(Modifier.fillMaxWidth().padding(vertical=40.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
  Text("A place for your music",style=MaterialTheme.typography.titleLarge)
  Text("Add a folder of local audio to begin. Your collection stays on this device.",color=MaterialTheme.colorScheme.onSurfaceVariant)
 }
}
@Composable private fun TrackRow(track: Track,active: Boolean,onPlay: ()->Unit) {
 Row(Modifier.fillMaxWidth().clickable(onClick=onPlay).padding(vertical=10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
  CoverArt(track,Modifier.size(54.dp))
  Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
   Text(track.title,style=MaterialTheme.typography.titleMedium,color=if(active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,maxLines=1,overflow=TextOverflow.Ellipsis)
   Text(track.artist,style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant,maxLines=1,overflow=TextOverflow.Ellipsis)
   Text((if(track.endFrame!=null) "CUE ? " else "")+track.formatLabel(),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.secondary)
  }
  Text(time(track.durationMs),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
 }
}
@Composable fun MiniPlayerBar(playback: PlaybackState,track: Track?,onOpen: ()->Unit,onToggle: ()->Unit,onNext: ()->Unit) {
 Surface(Modifier.padding(start=12.dp,end=12.dp,bottom=8.dp).fillMaxWidth(),shape=RoundedCornerShape(24.dp),color=MaterialTheme.colorScheme.surfaceContainer,border=BorderStroke(1.dp,MaterialTheme.colorScheme.onSurface.copy(alpha=.10f)),tonalElevation=0.dp) {
  Column {
   Row(Modifier.fillMaxWidth().clickable(onClick=onOpen).padding(10.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
    CoverArt(track,Modifier.size(48.dp))
    Column(Modifier.weight(1f)) {Text(playback.title,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleMedium);Text(playback.artist,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    SymbolButton(if(playback.playing) Symbol.Pause else Symbol.Play,if(playback.playing) "Pause" else "Play",onToggle)
    SymbolButton(Symbol.Next,"Next track",onNext)
   }
   LinearProgressIndicator(progress={if(playback.durationMs>0) (playback.positionMs.toFloat()/playback.durationMs).coerceIn(0f,1f) else 0f},modifier=Modifier.fillMaxWidth().height(2.dp),trackColor=MaterialTheme.colorScheme.surfaceVariant)
  }
 }
}

