package com.sonora.ui.replay

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.data.Track
import com.sonora.data.history.*
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable fun ReplayScreen(summary: ReplaySummary,range: ReplayRange,onRange: (ReplayRange)->Unit,
 onBack: ()->Unit,onPlay: (List<Track>)->Unit,onProfile: ()->Unit) {
 val context=LocalContext.current;val scope=rememberCoroutineScope()
 var shareError by remember {mutableStateOf<String?>(null)}
 LazyColumn(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF2A1520),Color.Black))),
  contentPadding=PaddingValues(horizontal=24.dp,vertical=20.dp),verticalArrangement=Arrangement.spacedBy(24.dp)) {
  item {Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
   GlassSurface {SymbolButton(Symbol.Back,"Back from Replay",onBack)}
   GlassSurface {SymbolButton(Symbol.Person,"Local profile",onProfile)}
  }}
  item {Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {Text("Replay",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold);Text(range.subtitle,style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
  item {LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {ReplayRange.entries.forEach {r -> item {FilterChip(range==r,{onRange(r)},label={Text(r.label)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Color.White,selectedLabelColor=Color.Black))}}}}
  item {
   Text("Your listening experience",style=MaterialTheme.typography.titleLarge)
   Spacer(Modifier.height(14.dp))
   LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
    listOf("MINUTES" to "${summary.listenedMs/60000}","LOCAL PLAYS" to "${summary.plays}","TOP SONG" to (summary.songs.firstOrNull()?.name ?: "No plays yet"),"TOP ARTIST" to (summary.artists.firstOrNull()?.name ?: "No plays yet")).forEach {(label,value) -> item {
     GlassSurface(Modifier.width(210.dp).height(140.dp)) {Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.SpaceBetween) {Text(label,style=MaterialTheme.typography.labelSmall);Text(value,style=MaterialTheme.typography.headlineMedium,maxLines=2,overflow=TextOverflow.Ellipsis)}}
    }}
   }
  }
  item {OutlinedButton({onPlay(summary.songs.mapNotNull {it.track})},Modifier.fillMaxWidth(),enabled=summary.songs.isNotEmpty(),shape=RoundedCornerShape(18.dp)) {Text("Play your Replay  ›",Modifier.padding(6.dp))}}
  listOf("Top songs" to summary.songs,"Top artists" to summary.artists,"Top albums" to summary.albums,"Top genres" to summary.genres).forEach { (title,ranks) ->
   item {Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
    Text(title,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
    if(ranks.isEmpty()) Text("Listen for at least 15 seconds to start your Replay.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    ranks.forEachIndexed {i,rank -> RankRow(i+1,rank,title=="Top genres",title=="Top artists") {rank.track?.let {onPlay(listOf(it))}};HorizontalDivider(color=Color.White.copy(alpha=.08f))}
   }}
  }
  item {
   Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
    Text("Your listening pattern",style=MaterialTheme.typography.titleLarge)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)) {
     listOf("Songs" to summary.distinctSongs,"Artists" to summary.distinctArtists,"Albums" to summary.distinctAlbums).forEach {(label,value) ->
      GlassSurface(Modifier.weight(1f)) {Column(Modifier.padding(16.dp),horizontalAlignment=Alignment.CenterHorizontally) {Text("$value",style=MaterialTheme.typography.headlineMedium);Text(label,style=MaterialTheme.typography.bodySmall)}}
     }
    }
    summary.peakHour?.let {Text("You listen most around %02d:00".format(it),style=MaterialTheme.typography.bodyMedium)}
    summary.peakDay?.let {Text("Your biggest day was $it with ${durationLabel(summary.peakDayMs)} of listening",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}
    OutlinedButton({scope.launch {runCatching {shareReplay(context,summary,range)}.onFailure {shareError=it.message}}},Modifier.fillMaxWidth(),shape=RoundedCornerShape(18.dp)) {Text("Share my Replay  ›",Modifier.padding(6.dp))}
    shareError?.let {Text(it,color=MaterialTheme.colorScheme.error)}
   }
  }
 }
}
@Composable private fun RankRow(number: Int,rank: ReplayRank,genre: Boolean,artist: Boolean,onClick: ()->Unit) {
 Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
  Text("$number",Modifier.width(16.dp),color=Color(0xFFE05263),style=MaterialTheme.typography.titleMedium)
  if(genre) {
   val colors=listOf(Color(0xFF8B4265),Color(0xFF365F74),Color(0xFF6B6338),Color(0xFF4E6873),Color(0xFF685382))
   Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(colors[(number-1)%colors.size]),contentAlignment=Alignment.Center) {Text(rank.name.take(1).uppercase(),style=MaterialTheme.typography.titleLarge)}
  } else CoverArt(rank.track,Modifier.size(48.dp).then(if(artist) Modifier.clip(CircleShape) else Modifier))
  Column(Modifier.weight(1f)) {Text(rank.name,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleMedium);Text(rank.subtitle,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)}
  Column(horizontalAlignment=Alignment.End) {Text(durationLabel(rank.listenedMs),style=MaterialTheme.typography.labelSmall);Text("${rank.plays} plays",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
 }
}
private suspend fun shareReplay(context: Context,s: ReplaySummary,range: ReplayRange) {
 val file=withContext(Dispatchers.IO) {
  val image=Bitmap.createBitmap(1080,1320,Bitmap.Config.ARGB_8888);val c=Canvas(image)
  c.drawColor(android.graphics.Color.rgb(27,14,23))
  val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=android.graphics.Color.WHITE;typeface=Typeface.create("sans-serif",Typeface.BOLD)}
  fun text(value: String,y: Float,size: Float) {paint.textSize=size;c.drawText(value.take(38),80f,y,paint)}
  text("SONORA",130f,36f);text("Replay",270f,100f);text(range.subtitle,345f,38f)
  paint.color=android.graphics.Color.rgb(255,117,143);text("${s.listenedMs/60000} minutes listened",490f,48f)
  paint.color=android.graphics.Color.WHITE;text("${s.plays} local plays",565f,42f)
  text("Top songs",690f,42f);s.songs.take(5).forEachIndexed {i,r ->text("${i+1}. ${r.name}",780f+i*70,34f)}
  text("My music. On my device.",1210f,30f)
  val directory=File(context.cacheDir,"replay").apply {mkdirs()};val result=File(directory,"sonora-replay.png")
  result.outputStream().use {image.compress(Bitmap.CompressFormat.PNG,100,it)};image.recycle();result
 }
 val uri=FileProvider.getUriForFile(context,"${context.packageName}.share",file)
 context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share your Replay"))
}
