package com.sonora.ui.replay

import androidx.core.graphics.withSave
import androidx.core.graphics.createBitmap

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import com.sonora.ui.nowplaying.PlayerArtwork
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.Path
import android.graphics.RectF
import android.net.Uri
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.unit.sp
import com.sonora.data.Track
import com.sonora.data.history.*
import com.sonora.ui.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ReplayScreen(summary: ReplaySummary,range: ReplayRange,years: List<Int>,onRange: (ReplayRange)->Unit,
 onBack: ()->Unit,onPlay: (List<Track>)->Unit,onProfile: ()->Unit,profileName: String = "Local Listener",profileAvatar: String? = null) {
 val context=LocalContext.current;val scope=rememberCoroutineScope()

 val lead = summary.songs.firstOrNull()?.track ?: summary.albums.firstOrNull()?.track
 val cover = rememberCoverBitmap(lead,128)
 val tint by produceState(Color(0xFF302719),cover) {
  value=withContext(Dispatchers.Default) {
   cover?.let { PlayerArtwork.from(it).takeIf { art -> art.wash != null }?.palette?.container } ?: Color(0xFF302719)
  }
 }
 var shareError by remember {mutableStateOf<String?>(null)}
 var preview by remember {mutableStateOf<Bitmap?>(null)}
 var rendering by remember {mutableStateOf(false)}
 var saved by remember {mutableStateOf(false)}
 val savePicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
  val image=preview
  if(uri!=null && image!=null) scope.launch {
   runCatching { withContext(Dispatchers.IO) { writeReplay(context,uri,image) } }.onSuccess { saved=true }.onFailure { shareError=it.message }
  }
 }
 LazyColumn(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint,Color.Black,Color.Black))),
  contentPadding=PaddingValues(start=24.dp,end=24.dp,top=20.dp,bottom=LocalDockClearance.current),verticalArrangement=Arrangement.spacedBy(24.dp)) {
  item {Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
   GlassSurface {SymbolButton(Symbol.Back,"Back from Replay",onBack)}
   GlassSurface {IconButton(onProfile) {ProfileAvatar(profileAvatar,Modifier.size(30.dp))}}
  }}
  item {Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {Text("Wrapped",style=MaterialTheme.typography.headlineLarge,fontWeight=FontWeight.Bold);Text(range.subtitle,style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)}}
  item {LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {(years.map {ReplayRange(it)}+ReplayRange.Lifetime).forEach {r -> item {FilterChip(range==r,{onRange(r)},label={Text(r.label)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=MaterialTheme.colorScheme.primary,selectedLabelColor=Color.Black))}}}}
   item {
    Text("Your listening experience",style=MaterialTheme.typography.titleLarge)
    Spacer(Modifier.height(14.dp))
    // Big gradient headline cards in the reference Replay style: the wash
    // comes from the top song's own colours, the holder's name is embossed
    // along the bottom of every card.
    LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
     val gradients=listOf(
      listOf(tint,Color(0xFF2E1A33)),listOf(Color(0xFF6E3B5C),Color(0xFF2A1A3E)),
      listOf(Color(0xFF4A2E5C),Color(0xFF1E1830)),listOf(Color(0xFF5C2E4A),Color(0xFF241430)),
      listOf(Color(0xFF3E2A52),Color(0xFF171226)))
     listOf(
      Triple("MINUTES LISTENED","${summary.listenedMs/60000}","${summary.plays} plays"),
      Triple("LOCAL PLAYS","${summary.plays}",range.label),
      Triple("TOP SONG",summary.songs.firstOrNull()?.name ?: "No plays yet",summary.songs.firstOrNull()?.subtitle.orEmpty()),
      Triple("TOP ARTIST",summary.artists.firstOrNull()?.name ?: "No plays yet",summary.artists.firstOrNull()?.subtitle.orEmpty()),
      Triple("TOP ALBUM",summary.albums.firstOrNull()?.name ?: "No plays yet",summary.albums.firstOrNull()?.subtitle.orEmpty()),
     ).forEachIndexed {index,(label,value,foot) -> item {
      Box(Modifier.width(300.dp).height(190.dp).clip(RoundedCornerShape(24.dp)).background(Brush.linearGradient(gradients[index%gradients.size]))) {
       Column(Modifier.fillMaxSize().padding(20.dp)) {
        Text(label,style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.sp),color=Color.White.copy(alpha=.75f))
        Spacer(Modifier.weight(1f))
        Text(value,style=MaterialTheme.typography.headlineLarge.copy(fontWeight=FontWeight.Bold),color=Color.White,maxLines=2,overflow=TextOverflow.Ellipsis)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.Bottom) {
         Text(profileName.takeIf {it.isNotBlank() && it!="null"}?.uppercase() ?: "LOCAL LISTENER",style=MaterialTheme.typography.labelMedium.copy(letterSpacing=2.sp,fontWeight=FontWeight.Bold),color=Color.White.copy(alpha=.85f),maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f))
         if(foot.isNotBlank()) Text(foot,style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.65f),maxLines=1,overflow=TextOverflow.Ellipsis)
        }
       }
      }
     }}
    }
   }
  item {OutlinedButton({onPlay(summary.songs.mapNotNull {it.track})},Modifier.fillMaxWidth(),enabled=summary.songs.isNotEmpty(),shape=RoundedCornerShape(18.dp)) {Text("Play your Wrapped  ›",Modifier.padding(6.dp))}}
  listOf("Top songs" to summary.songs,"Top artists" to summary.artists,"Top albums" to summary.albums,"Top genres" to summary.genres).forEach { (title,ranks) ->
   item {Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
    Text(title,style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
    if(ranks.isEmpty()) Text("Listen for at least 15 seconds to start your Wrapped.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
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
    OutlinedButton({scope.launch {
     rendering=true; saved=false; shareError=null
     try { preview=renderReplay(context,summary,range,profileName,profileAvatar,tint.toArgb()) }
     catch(error: java.io.IOException) { shareError=error.message }
     finally { rendering=false }
    }},Modifier.fillMaxWidth(),enabled=!rendering,shape=RoundedCornerShape(18.dp)) {Text("Share my Replay",Modifier.padding(6.dp))}
    shareError?.let {Text(it,color=MaterialTheme.colorScheme.error)}
   }
  }
 }
 preview?.let { image ->
  ModalBottomSheet(onDismissRequest={preview=null},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),containerColor=Color(0xFF16161A)) {
   Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp).padding(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    Text("Share my Replay",style=MaterialTheme.typography.headlineMedium)
    Text("A full picture with songs, artists, albums, genres, and habits.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Image(image.asImageBitmap(),"Replay summary",Modifier.align(Alignment.CenterHorizontally).heightIn(max=440.dp).fillMaxWidth())
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
     FilledTonalButton({
      if(Build.VERSION.SDK_INT<29) savePicker.launch("sonora-replay.png") else scope.launch {
       runCatching { withContext(Dispatchers.IO) { saveReplay(context,image) } }.onSuccess { saved=true }.onFailure { shareError=it.message }
      }
     },Modifier.weight(1f).height(52.dp),enabled=!saved) { Glyph(Symbol.Download, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if(saved) "Saved" else "Save") }
     Button({scope.launch {runCatching {shareReplay(context,image)}.onFailure {shareError=it.message}}},Modifier.weight(1f).height(52.dp),colors=ButtonDefaults.buttonColors(containerColor=Color.White,contentColor=Color.Black)) { Glyph(Symbol.Share, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share") }
    }
    shareError?.let {Text(it,color=MaterialTheme.colorScheme.error)}
   }
  }
 }
}
@Composable private fun RankRow(number: Int,rank: ReplayRank,genre: Boolean,artist: Boolean,onClick: ()->Unit) {
 Row(Modifier.fillMaxWidth().clickable(onClick=onClick).padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
  Text("$number",Modifier.width(16.dp),color=MaterialTheme.colorScheme.primary,style=MaterialTheme.typography.titleMedium)
  if(genre) {
   val colors=listOf(Color(0xFF78602C),Color(0xFF41464A),Color(0xFF645C43),Color(0xFF3C4A4D),Color(0xFF554C39))
   Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(colors[(number-1)%colors.size]),contentAlignment=Alignment.Center) {Text(rank.name.take(1).uppercase(),style=MaterialTheme.typography.titleLarge)}
  } else CoverArt(rank.track,Modifier.size(48.dp).then(if(artist) Modifier.clip(CircleShape) else Modifier),pixels=128)
  Column(Modifier.weight(1f)) {Text(rank.name,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleMedium);Text(rank.subtitle,maxLines=1,overflow=TextOverflow.Ellipsis,color=MaterialTheme.colorScheme.onSurfaceVariant,style=MaterialTheme.typography.bodySmall)}
  Column(horizontalAlignment=Alignment.End) {Text(durationLabel(rank.listenedMs),style=MaterialTheme.typography.labelSmall);Text("${rank.plays} plays",style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)}
 }
}
private suspend fun renderReplay(context: Context,s: ReplaySummary,range: ReplayRange,profileName: String,profileAvatar: String?, tint: Int) = withContext(Dispatchers.IO) {
  val image=createBitmap(1080,2150);val c=Canvas(image)
  val avatar=profileAvatar?.let {ArtworkLoader.load(context.contentResolver,context,Track("avatar",it,"","","",0,null,it),"avatar:$it")}
  c.drawPaint(Paint().apply { shader=LinearGradient(0f,0f,1080f,1900f,tint,android.graphics.Color.rgb(12,12,14),Shader.TileMode.CLAMP) })
  val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=android.graphics.Color.WHITE;typeface=Typeface.create(androidx.core.content.res.ResourcesCompat.getFont(context,com.sonora.R.font.plus_jakarta_sans),Typeface.BOLD)}
  fun text(value: String,y: Float,size: Float,x: Float = 80f, width: Float = 1000f - x) {
   paint.textSize=size
   val count=paint.breakText(value,true,width,null)
   val shown=if(count==value.length) value else value.take(paint.breakText(value,true,width-paint.measureText("…"),null))+"…"
   c.drawText(shown,x,y,paint)
  }
  text("SONORA",130f,36f);text("Wrapped",270f,100f);text(range.subtitle,345f,38f)
  val circle=Path().apply {addCircle(120f,425f,40f,Path.Direction.CW)}
  c.withSave {
  c.clipPath(circle)
  if(avatar!=null) c.drawBitmap(avatar,null,RectF(80f,385f,160f,465f),Paint(Paint.ANTI_ALIAS_FLAG)) else {paint.color=android.graphics.Color.rgb(85,67,83);c.drawCircle(120f,425f,40f,paint)}
  }
  paint.color=android.graphics.Color.WHITE;text(profileName.ifBlank {"Local Listener"},438f,36f,190f)
  paint.color=android.graphics.Color.rgb(216,183,106);text("${s.listenedMs/60000} minutes listened",560f,48f)
  paint.color=android.graphics.Color.WHITE;text("${s.plays} local plays",630f,42f)
  suspend fun art(rank: ReplayRank, x: Float, y: Float, size: Float, round: Boolean) {
   val t=rank.track ?: return
   val bmp=ArtworkLoader.load(context.contentResolver,context,t,"replay:${t.uri}:${t.modified}",if (size <= 56f) 128 else 320) ?: return
   val rect=RectF(x,y,x+size,y+size)
   c.withSave {
   if(round) c.clipPath(Path().apply { addCircle(x+size/2,y+size/2,size/2,Path.Direction.CW) })
   c.drawBitmap(bmp,null,rect,Paint(Paint.FILTER_BITMAP_FLAG))
   }
  }
  text("Top songs",725f,42f)
  s.songs.take(5).forEachIndexed {i,r -> val y=755f+i*70; art(r,80f,y,56f,false);text("${i+1}. ${r.name}",y+38,34f,155f) }
  text("Top artists",1170f,42f)
  s.artists.take(5).forEachIndexed {i,r -> val y=1190f+i*57;art(r,80f,y,48f,true);text("${i+1}. ${r.name}",y+35,30f,145f) }
  text("Top albums",1535f,42f)
  s.albums.take(3).forEachIndexed {i,r -> val x=80f+i*320;art(r,x,1560f,240f,false);text(r.name,1840f,26f,x,275f) }
  text("Top genres",1910f,42f)
  val genres=s.genres.take(5).map { it.name.take(16) }
  genres.chunked(3).forEachIndexed { row,names -> names.forEachIndexed { i,name -> text(name,1960f+row*44,27f,80f+i*315,286f) } }
  s.peakHour?.let { text("Peak listening hour  %02d:00".format(it),2080f,30f) }
  image
}

private fun writeReplay(context: Context, uri: Uri, image: Bitmap) {
 context.contentResolver.openOutputStream(uri)?.use {
  if(!image.compress(Bitmap.CompressFormat.PNG,100,it)) throw java.io.IOException("Could not write Replay image")
 } ?: throw java.io.IOException("Could not open Replay destination")
}

@androidx.annotation.RequiresApi(29)
private fun saveReplay(context: Context, image: Bitmap) {
 val resolver=context.contentResolver
 val uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply {
  put(MediaStore.Images.Media.DISPLAY_NAME,"sonora-replay-${System.currentTimeMillis()}.png")
  put(MediaStore.Images.Media.MIME_TYPE,"image/png")
  put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/SONORA")
  put(MediaStore.Images.Media.IS_PENDING,1)
 }) ?: throw java.io.IOException("Could not create Replay image")
 try {
  writeReplay(context,uri,image)
  resolver.update(uri,ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null)
 } catch(error: Exception) {
  resolver.delete(uri,null,null)
  throw error
 }
}

private suspend fun shareReplay(context: Context,image: Bitmap) {
 val file=withContext(Dispatchers.IO) {
  val directory=File(context.cacheDir,"replay").apply {mkdirs()};val result=File(directory,"sonora-replay.png")
  result.outputStream().use { if(!image.compress(Bitmap.CompressFormat.PNG,100,it)) throw java.io.IOException("Could not write Replay image") };result
 }
 val uri=FileProvider.getUriForFile(context,"${context.packageName}.share",file)
 context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share your Wrapped"))
}
