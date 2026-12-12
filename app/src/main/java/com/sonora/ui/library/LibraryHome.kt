package com.sonora.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.player.LibraryState
import com.sonora.ui.*

@Composable fun LibraryHome(library: LibraryState,onSection: (Int)->Unit,onLiked: ()->Unit,
 onPlaylist: (String)->Unit,onCreate: ()->Unit,onHistory: ()->Unit,onProfile: ()->Unit) {
 val tracks=library.tracks.associateBy {it.id}
 val top=library.history.maxByOrNull {it.playCount}
 fun topGroup(key: (Track)->String): String {
  return library.history.mapNotNull {h -> tracks[h.trackId]?.let {key(it) to h.playCount}}.groupBy({it.first},{it.second}).mapValues {it.value.sum()}.maxByOrNull {it.value}?.key ?: "Your next discovery"
 }
 val minutes=library.history.sumOf {it.totalListenedMs}/60000
 val plays=library.history.sumOf {it.playCount}
 LazyColumn(contentPadding=PaddingValues(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(26.dp)) {
  item {
   Row(Modifier.fillMaxWidth().padding(start=24.dp,end=16.dp,top=20.dp),verticalAlignment=Alignment.CenterVertically) {
    Text("Library",Modifier.weight(1f),style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold)
    GlassSurface {Row {SymbolButton(Symbol.History,"Listening history",onHistory);SymbolButton(Symbol.Person,"Local library profile",onProfile)}}
   }
  }
  item {
   Column(verticalArrangement=Arrangement.spacedBy(14.dp)) {
    Text("Your listening experience",Modifier.padding(horizontal=24.dp),style=MaterialTheme.typography.titleLarge)
    LazyRow(contentPadding=PaddingValues(horizontal=24.dp),horizontalArrangement=Arrangement.spacedBy(14.dp)) {
     item {StatCard("MINUTES LISTENED","$minutes","$plays local plays",Color(0xFF34202A),onHistory)}
     item {StatCard("TOP SONG",tracks[top?.trackId]?.title ?: "A fresh start",top?.let {"${it.playCount} plays"} ?: "Play something you love",Color(0xFF242334),onHistory)}
     item {StatCard("TOP ARTIST",topGroup {it.artist},"From your listening history",Color(0xFF1D3031),onHistory)}
     item {StatCard("TOP ALBUM",topGroup {it.album},"From your listening history",Color(0xFF322C22),onHistory)}
    }
   }
  }
  item {
   Column(Modifier.padding(horizontal=24.dp)) {
    Text("On your device",style=MaterialTheme.typography.titleLarge)
    Spacer(Modifier.height(12.dp))
    listOf(3 to "Local folders",0 to "All tracks",1 to "Albums",2 to "Artists",4 to "CUE albums").forEach { (section,label) ->
     Row(Modifier.fillMaxWidth().clickable {onSection(section)}.padding(vertical=15.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)) {
      CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {Glyph(if(section==3) Symbol.Folder else if(section==2) Symbol.Person else Symbol.Library)}
      Text(label,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
      val count=when(section) {0->library.tracks.size;1->library.tracks.map {it.album}.distinct().size;2->library.tracks.map {it.artist}.distinct().size;3->library.folders.size;else->library.tracks.filter {it.endFrame!=null}.map {it.album}.distinct().size}
      Text("$count",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
      Text("›",color=MaterialTheme.colorScheme.onSurfaceVariant)
     }
     HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant.copy(alpha=.5f))
    }
   }
  }
  item {
   Row(Modifier.fillMaxWidth().padding(horizontal=24.dp),verticalAlignment=Alignment.CenterVertically) {
    Text("Playlists",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
    TextButton(onCreate) {Text("New playlist")}
   }
  }
  item {
   LazyRow(contentPadding=PaddingValues(horizontal=24.dp),horizontalArrangement=Arrangement.spacedBy(16.dp)) {
    item {PlaylistCard("Liked Music",library.tracks.filter {it.id in library.favorites},onLiked)}
    items(library.playlists,key={it.id}) {playlist ->
     val ids=library.playlistTracks.filter {it.playlistId==playlist.id}.map {it.trackId}.toSet()
     PlaylistCard(playlist.name,library.tracks.filter {it.id in ids}) {onPlaylist(playlist.id)}
    }
   }
  }
 }
}
@Composable private fun StatCard(label: String,value: String,detail: String,tint: Color,onClick: ()->Unit) {
 GlassSurface(Modifier.width(250.dp).height(174.dp),onClick) {
  Column(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(tint,Color(0xFF151517)))).padding(20.dp),verticalArrangement=Arrangement.SpaceBetween) {
   Text(label,style=MaterialTheme.typography.labelSmall,color=Color(0xFFBDBAC3))
   Text(value,style=MaterialTheme.typography.headlineMedium,maxLines=2,overflow=TextOverflow.Ellipsis)
   Text(detail,style=MaterialTheme.typography.bodySmall,color=Color(0xFFBDBAC3))
  }
 }
}
@Composable private fun PlaylistCard(name: String,tracks: List<Track>,onClick: ()->Unit) {
 Column(Modifier.width(158.dp).clickable(onClick=onClick),verticalArrangement=Arrangement.spacedBy(9.dp)) {
  Surface(shape=RoundedCornerShape(16.dp)) {
   Column(Modifier.size(158.dp)) {
    repeat(2) {row -> Row(Modifier.weight(1f)) {repeat(2) {col -> CoverArt(tracks.getOrNull(row*2+col),Modifier.weight(1f).fillMaxHeight())}}}
   }
  }
  Text(name,style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=TextOverflow.Ellipsis)
  Text("${tracks.size} tracks",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
 }
}
