package com.sonora.ui.replay

import com.sonora.ui.glass.*

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.ui.platform.LocalResources
import androidx.core.graphics.withSave
import androidx.core.graphics.createBitmap

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import com.sonora.ui.nowplaying.PlayerArtwork
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.Path
import android.graphics.RectF
import com.sonora.data.history.ReplayYear
import android.net.Uri
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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

internal suspend fun ReplayRank.loadCover(context: Context, size: Int): Bitmap? =
 resolveCover { track ->
  ArtworkLoader.load(context.contentResolver, context, track, track.coverKey(), size)
 }

// A null result means we're still loading. Only a completed miss should show the disc.
private class LoadedCover(val bitmap: Bitmap?)

@Composable private fun rememberReplayCover(rank: ReplayRank, size: Int): LoadedCover? {
 val context = LocalContext.current.applicationContext
 return key(rank.artworkCandidates, size) {
  // Reuse a decoded fallback immediately while a higher-priority URI is checked.
  val hit = remember { rank.resolveCover { track -> ArtworkLoader.cached(track.coverKey(), size) } }
  produceState<LoadedCover?>(hit?.let(::LoadedCover)) {
   value = LoadedCover(withContext(Dispatchers.IO) { rank.loadCover(context, size) } ?: hit)
  }.value
 }
}

@Composable private fun ReplayCover(cover: LoadedCover?, modifier: Modifier, cornerRadius: Dp) {
 if (cover == null) Spacer(modifier.background(Color.White.copy(.08f), RoundedCornerShape(cornerRadius)))
 else CoverBitmap(cover.bitmap, modifier, cornerRadius)
}

@Composable internal fun ReplayScreen(summary: ReplaySummary, range: ReplayRange, onRange: (ReplayRange) -> Unit,
 onBack: () -> Unit, onPlay: (List<Track>) -> Unit, onProfile: () -> Unit,
 profileName: String = "Local Listener", profileAvatar: String? = null,
 inventoryTracks: Int = 0, inventoryAlbums: Int = 0, inventoryHiRes: Int = 0,
 shareIdentity: ReplayIdentity? = replayIdentity(profileName, profileAvatar),
 asOf: java.time.LocalDate = java.time.LocalDate.now(),
 showName: MutableState<Boolean> = rememberSaveable { mutableStateOf(true) }) {
 val lead = summary.songs.firstOrNull()
 val cover = lead?.let { rememberReplayCover(it, 256) }
 val tint by produceState(Color(0xFF302719),cover) {
  value = withContext(Dispatchers.Default) {
   cover?.bitmap?.let { PlayerArtwork.paletteFor(it).container } ?: Color(0xFF302719)
  }
 }
 val bg = remember(tint) { Brush.verticalGradient(listOf(
  androidx.compose.ui.graphics.lerp(Color.Black, tint, .52f), Color(0xFF101014), Color.Black)) }
 val queue = remember(summary.songs) { summary.songs.mapNotNull { it.track?.takeIf { t -> t.uri.isNotBlank() } } }
 val listener = shareIdentity?.name ?: "Local Listener"
 var share by remember(range) { mutableStateOf<ReplaySummary?>(null) }
 val dock = LocalDockClearance.current
 SonoraGlassBackdrop(tint, wash = { Spacer(Modifier.fillMaxSize().background(bg)) }) {
 LazyColumn(Modifier.fillMaxSize(),
  contentPadding = PaddingValues(start=20.dp, top=16.dp, end=20.dp, bottom=dock + 30.dp),
  verticalArrangement = Arrangement.spacedBy(12.dp)) {
  item("header") {
   Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically,
    horizontalArrangement=Arrangement.spacedBy(12.dp)) {
    SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) { SymbolButton(Symbol.Back, "Back from Replay", onBack) }
    Column(Modifier.weight(1f)) {
     Text("Replay", style=MaterialTheme.typography.headlineLarge, fontWeight=FontWeight.Bold)
     Text(listener, style=MaterialTheme.typography.bodyMedium, color=Color.White.copy(.75f),
      maxLines=1, overflow=TextOverflow.Ellipsis)
    }
    SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) { IconButton(onProfile) { ProfileAvatar(profileAvatar, Modifier.size(34.dp)) } }
   }
  }
  item("periods") { ReplayPeriods(range,onRange) }
  item("total") {
   Row(Modifier.fillMaxWidth().padding(vertical=10.dp), verticalAlignment=Alignment.CenterVertically,
    horizontalArrangement=Arrangement.spacedBy(14.dp)) {
    Column(Modifier.weight(1f), verticalArrangement=Arrangement.spacedBy(4.dp)) {
     Text(range.rangeLabel(asOf, LocalResources.current.configuration.locales[0]),
      style=MaterialTheme.typography.labelSmall, letterSpacing=2.sp)
     Text(durationLabel(summary.listenedMs), style=MaterialTheme.typography.displaySmall,
      fontWeight=FontWeight.Bold, color=Color.White)
     Text(playLabel(summary.plays), style=MaterialTheme.typography.titleMedium, color=Color.White.copy(.76f))
    }
    if (lead != null) ReplayCover(cover, Modifier.size(100.dp), cornerRadius=20.dp)
   }
  }
  if (queue.isNotEmpty()) item("play") {
   Button({ onPlay(queue) }, Modifier.fillMaxWidth().heightIn(min=52.dp),
    colors=ButtonDefaults.buttonColors(containerColor=Color.White,contentColor=Color.Black)) {
    Glyph(Symbol.Play,Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Play your Replay")
   }
  }
  if (summary.plays == 0) item("start") {
   GlassSurface(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(18.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
     Text(stringResource(R.string.no_plays),style=MaterialTheme.typography.titleMedium)
     Text(stringResource(R.string.replay_help),style=MaterialTheme.typography.bodyMedium)
     if (inventoryTracks > 0) Text(stringResource(R.string.inventory, inventoryTracks, inventoryAlbums, inventoryHiRes),
      style=MaterialTheme.typography.bodySmall, color=Color.White.copy(.72f))
    }
   }
  } else {
   ranks("Top songs",summary.songs,onPlay=onPlay)
   ranks("Top artists",summary.artists,artist=true,onPlay=onPlay)
   ranks("Top albums",summary.albums,onPlay=onPlay)
   ranks("Top genres",summary.genres,genre=true,onPlay=onPlay)
   item("pattern") { ListeningPattern(summary) }
   item("share") {
    OutlinedButton({ share=summary }, Modifier.fillMaxWidth().heightIn(min=52.dp)) {
     Glyph(Symbol.Share, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share my Replay")
    }
   }
  }
  item("credit") { Text("Archive by SONORA", style=MaterialTheme.typography.labelSmall,
   letterSpacing=1.sp, color=Color.White.copy(.62f)) }
 }
 }
 share?.let { ReplayShareSheet(it,range,asOf.year,shareIdentity,showName,tint.toArgb()) { share=null } }
}

private fun playLabel(plays: Int) = if (plays == 1) "1 play" else "$plays plays"

@Composable private fun ReplayPeriods(selected: ReplayRange, onRange: (ReplayRange) -> Unit) {
 val periods = listOf(ReplayRange.Weekly, ReplayRange.Monthly, ReplayRange.Yearly, ReplayRange.Lifetime)
 SonoraLiquidGlassSurface(Modifier.fillMaxWidth(), tier = LiquidGlassTier.LENS) {
 Row(Modifier.fillMaxWidth().padding(4.dp)
  .horizontalScroll(rememberScrollState()).selectableGroup()) {
  periods.forEach { period ->
   val active = selected.period == period.period
   Box(Modifier.clip(CircleShape).background(if (active) Color.White else Color.Transparent)
    .selectable(active,role=androidx.compose.ui.semantics.Role.Tab) { onRange(period) }
    .padding(horizontal=12.dp,vertical=11.dp), contentAlignment=Alignment.Center) {
    Text(period.label,color=if(active) Color.Black else Color.White,style=MaterialTheme.typography.labelLarge)
   }
  }
 }
 }
}

private fun LazyListScope.ranks(title: String, rows: List<ReplayRank>, genre: Boolean=false,
 artist: Boolean=false, onPlay: (List<Track>) -> Unit) {
 item(title, contentType="heading") {
  Text(title,Modifier.padding(top=12.dp),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.SemiBold)
 }
 if (rows.isEmpty()) item("$title-empty",contentType="missing") {
  Text(if (genre) stringResource(R.string.no_genre) else stringResource(R.string.no_metadata),
   style=MaterialTheme.typography.bodyMedium, color=Color.White.copy(.72f))
 }
 itemsIndexed(rows, key={ i,_ -> "$title-$i" },contentType={ _,_ -> "rank" }) { index, row ->
  val track = row.track?.takeIf { !artist && !genre && title == "Top songs" && it.uri.isNotBlank() }
  RankRow(index+1,row,genre,artist,if (track == null) null else { { onPlay(listOf(track)) } })
 }
}

@Composable private fun ListeningPattern(summary: ReplaySummary) {
 Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
  Text("Your listening pattern",Modifier.padding(top=12.dp),style=MaterialTheme.typography.titleLarge,
   fontWeight=FontWeight.SemiBold)
  Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
   for ((name,count) in listOf("Songs" to summary.distinctSongs, "Artists" to summary.distinctArtists,
    "Albums" to summary.distinctAlbums)) {
    GlassSurface(Modifier.weight(1f)) {
     Column(Modifier.padding(horizontal=10.dp,vertical=14.dp), horizontalAlignment=Alignment.CenterHorizontally) {
      Text(count.toString(),style=MaterialTheme.typography.titleLarge,fontWeight=FontWeight.Bold)
      Text(name,style=MaterialTheme.typography.labelMedium,color=Color.White.copy(.75f))
     }
    }
   }
  }
  summary.peakHour?.let { hour ->
   Text("You listen most around %02d:00".format(hour),style=MaterialTheme.typography.titleMedium)
   val accent=MaterialTheme.colorScheme.primary
   val hours=summary.hourlyListeningMs
   val maximum=hours.maxOrNull()?.coerceAtLeast(1L) ?: 1L
   androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(72.dp)) {
    val gap=2.dp.toPx()
    val w=(size.width-gap*23)/24
    for (i in hours.indices) {
     val value=hours[i]
     if (value <= 0) continue
     val h=(value.toFloat()/maximum*size.height).coerceAtLeast(2.dp.toPx())
     drawRoundRect(if(i==hour) accent else Color.White.copy(.32f),
      topLeft=androidx.compose.ui.geometry.Offset(i*(w+gap),size.height-h),
      size=androidx.compose.ui.geometry.Size(w,h),cornerRadius=androidx.compose.ui.geometry.CornerRadius(w/2))
    }
   }
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
    for (tick in listOf("00","06","12","18","24")) Text(tick,style=MaterialTheme.typography.labelSmall)
   }
  }
  summary.peakDay?.let { day ->
   val locale = LocalResources.current.configuration.locales[0]
   val label = remember(day, locale) { runCatching { java.time.LocalDate.parse(day)
    .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(locale)) }.getOrDefault(day) }
   Text("Busiest day · $label · " + durationLabel(summary.peakDayMs),style=MaterialTheme.typography.bodyMedium)
  }
  if (summary.longestStreakDays > 1) Text("Longest streak · " + summary.longestStreakDays + " days",
   style=MaterialTheme.typography.bodyMedium)
  if (summary.classifiedPlays > 0) Text("Local FLAC · " + summary.localFlacPlays + "    Streaming · " +
   summary.streamedPlays + "    24-bit or higher · " + summary.hiResPlays,
   style=MaterialTheme.typography.bodySmall,color=Color.White.copy(.72f))
 }
}

private val genreColors = listOf(Color(0xFF96503F),Color(0xFF405D84),Color(0xFF806137),Color(0xFF30645A),Color(0xFF6D4C87))

@Composable private fun RankRow(number: Int, rank: ReplayRank, genre: Boolean, artist: Boolean, onClick: (() -> Unit)?) {
 val tap = if (onClick == null) Modifier else Modifier.clickable(onClick=onClick)
 Row(Modifier.fillMaxWidth().then(tap).padding(vertical=3.dp),verticalAlignment=Alignment.CenterVertically,
  horizontalArrangement=Arrangement.spacedBy(10.dp)) {
  Text(number.toString(), Modifier.width(16.dp), color=MaterialTheme.colorScheme.primary,
   style=MaterialTheme.typography.titleMedium)
  if (genre) {
   Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(genreColors[(number-1)%genreColors.size]),
    contentAlignment=Alignment.Center) {
    Text(rank.name.take(1).uppercase(),style=MaterialTheme.typography.titleLarge,color=Color.White)
   }
  } else ReplayCover(rememberReplayCover(rank, 128), Modifier.size(48.dp).then(if(artist) Modifier.clip(CircleShape) else Modifier),
   cornerRadius=8.dp)
  Column(Modifier.weight(1f)) {
   Text(rank.name, maxLines=1, overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleMedium)
   Row(verticalAlignment=Alignment.CenterVertically) {
    if (rank.subtitle.isNotBlank()) {
     Text(rank.subtitle,Modifier.weight(1f,fill=false),maxLines=1,overflow=TextOverflow.Ellipsis,
      color=Color.White.copy(.72f),style=MaterialTheme.typography.bodySmall)
     Text(" · ",color=Color.White.copy(.72f),style=MaterialTheme.typography.bodySmall)
    }
    Text(durationLabel(rank.listenedMs),color=Color.White.copy(.72f),style=MaterialTheme.typography.bodySmall)
   }
  }
  Text(playLabel(rank.plays), style=MaterialTheme.typography.labelMedium)
 }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ReplayShareSheet(summary: ReplaySummary,range: ReplayRange,asOfYear: Int,
 identity: ReplayIdentity?,showName: MutableState<Boolean>,tint: Int,close: () -> Unit) {
 val context=LocalContext.current
 val scope=rememberCoroutineScope()
 var shareError by remember {mutableStateOf<String?>(null)}
 var exportHeight by remember {mutableIntStateOf(1920)}
 var saved by remember {mutableStateOf(false)}
 var shareTheme by remember {mutableStateOf(ReplayCardTheme.OBSIDIAN_GOLD)}
 var includeIdentity by showName
 var includeMetrics by remember {mutableStateOf(true)}
 var includeTrackDetails by remember {mutableStateOf(true)}
 var includeArtwork by remember {mutableStateOf(true)}
 val options=ReplayShareOptions(includeMetrics,includeTrackDetails,includeArtwork)
 val footer = replayFooter(ReplayYear(range.year ?: asOfYear).signature, identity, includeIdentity)
 // Keep the preview and the shared file in sync, even if privacy settings change during rendering.
 val preview = key(options,exportHeight,shareTheme,tint,footer,summary,range) {
  produceState<Bitmap?>(null) {
   saved=false
   shareError=null
   try {
    value=renderReplay(context,summary,range,footer,tint,exportHeight,shareTheme,options)
   } catch (c: kotlinx.coroutines.CancellationException) { throw c }
   catch (_: Exception) { shareError="Could not prepare the share image" }
  }.value
 }
 val savePicker = rememberReplaySavePicker(onSaved = { saved = true }, onFailure = { shareError = it })
 GlassModalSheet(close) {
   Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp).padding(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    Text("Share my Replay",style=MaterialTheme.typography.headlineMedium)
    Text(stringResource(R.string.share_help),style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
     ReplayCardTheme.entries.forEach { option ->
      FilterChip(shareTheme == option, { shareTheme = option }, label = { Text(option.label) })
     }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
     FilterChip(exportHeight == 1350, { exportHeight = 1350 }, label = { Text("4:5 · 1080×1350") })
     FilterChip(exportHeight == 1920, { exportHeight = 1920 }, label = { Text("9:16 · 1080×1920") })
    }
    Text("Image privacy",style=MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.privacy_help),style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    if (identity != null) ReplayPrivacyToggle(stringResource(R.string.replay_show_name), includeIdentity) { includeIdentity = it }
    ReplayPrivacyToggle("Listening totals", includeMetrics) { includeMetrics = it }
    ReplayPrivacyToggle("Track and album details", includeTrackDetails) { includeTrackDetails = it }
    ReplayPrivacyToggle("Cover artwork", includeArtwork) { includeArtwork = it }
    if (preview == null) {
     if (shareError == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
     Image(preview.asImageBitmap(),"Replay share card preview",Modifier.align(Alignment.CenterHorizontally).heightIn(max=440.dp).fillMaxWidth())
     Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
      FilledTonalButton({
       if(Build.VERSION.SDK_INT<29) savePicker("sonora-replay.png",preview) else scope.launch {
        runCatching { withContext(Dispatchers.IO) { saveReplay(context,preview) } }.onSuccess { saved=true }.onFailure { shareError=it.message }
       }
      },Modifier.weight(1f).height(52.dp),enabled=!saved) {
       Glyph(Symbol.Download,Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if(saved) "Saved" else "Save")
      }
      Button({scope.launch {runCatching {shareReplay(context,preview)}.onFailure {shareError=it.message}}},
       Modifier.weight(1f).height(52.dp),colors=ButtonDefaults.buttonColors(containerColor=Color.White,contentColor=Color.Black)) {
       Glyph(Symbol.Share,Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share")
      }
     }
    }
    shareError?.let {Text(it,color=MaterialTheme.colorScheme.error)}
   }
 }
}
@Composable private fun ReplayPrivacyToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
 Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceBetween) {
  Text(label, style=MaterialTheme.typography.bodyMedium)
  Switch(checked=checked, onCheckedChange=onChange)
 }
}

private enum class ReplayCardTheme(val label: String) {
 OBSIDIAN_GOLD("Obsidian Gold"), COVER_TINT("Cover Tint"), VINYL_LIGHT("Vinyl Light"),
}

private data class ReplayShareOptions(
 val includeMetrics: Boolean,
 val includeTrackDetails: Boolean,
 val includeArtwork: Boolean,
)

private suspend fun renderReplay(
 context: Context, s: ReplaySummary, range: ReplayRange, footer: ReplayFooter,
 tint: Int, height: Int, theme: ReplayCardTheme, options: ReplayShareOptions,
) = withContext(Dispatchers.IO) {
  val image=createBitmap(1080,height);val c=Canvas(image)
  val avatar = footer.identity?.loadAvatar(context)
  val foreground = if (theme == ReplayCardTheme.VINYL_LIGHT) android.graphics.Color.rgb(24,24,28) else android.graphics.Color.WHITE
  val backgroundStart = when(theme) {
   ReplayCardTheme.OBSIDIAN_GOLD -> android.graphics.Color.rgb(28,23,12)
   ReplayCardTheme.COVER_TINT -> tint
   ReplayCardTheme.VINYL_LIGHT -> android.graphics.Color.rgb(244,242,235)
  }
  val backgroundEnd = when(theme) {
   ReplayCardTheme.VINYL_LIGHT -> android.graphics.Color.rgb(204,202,195)
   else -> android.graphics.Color.rgb(8,8,11)
  }
  c.drawPaint(Paint().apply { shader=LinearGradient(0f,0f,0f,height.toFloat(),backgroundStart,backgroundEnd,Shader.TileMode.CLAMP) })
  // Keep the full requested width for both share ratios. The authored vertical
  // rhythm is compressed to fit the selected off-screen pixel height.
  val verticalScale = (height - 132f) / 2120f
  c.save(); c.scale(1f, verticalScale)
  val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {color=foreground;typeface=Typeface.create(androidx.core.content.res.ResourcesCompat.getFont(context,com.sonora.R.font.plus_jakarta_sans),Typeface.BOLD)}
  fun text(value: String,y: Float,size: Float,x: Float = 80f, width: Float = 1000f - x) {
   paint.textSize=size
   val count=paint.breakText(value,true,width,null)
   val shown=if(count==value.length) value else value.take(paint.breakText(value,true,width-paint.measureText("…"),null))+"…"
   c.drawText(shown,x,y,paint)
  }
  text("SONORA",130f,36f)
  val previousTypeface = paint.typeface
  paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
  text("REPLAY",270f,100f)
  paint.typeface = previousTypeface
  text(range.subtitle,345f,38f)
  if (options.includeMetrics) {
   paint.color=foreground;text(durationLabel(s.listenedMs) + " listened",560f,48f)
   text(playLabel(s.plays),630f,42f)
  }
  suspend fun art(rank: ReplayRank, x: Float, y: Float, size: Float, round: Boolean) {
   if (!options.includeArtwork) return
   val bmp=rank.loadCover(context, if (size <= 56f) 128 else 320) ?: return
   val rect=RectF(x,y,x+size,y+size)
   c.withSave {
   if(round) c.clipPath(Path().apply { addCircle(x+size/2,y+size/2,size/2,Path.Direction.CW) })
   c.drawBitmap(bmp,null,rect,Paint(Paint.FILTER_BITMAP_FLAG))
   }
  }
  if (options.includeTrackDetails) {
   text("Top songs",725f,42f)
   s.songs.take(5).forEachIndexed {i,r -> val y=755f+i*70; art(r,80f,y,56f,false);text("${i+1}. ${r.name}",y+38,34f,155f) }
   text("Top artists",1170f,42f)
   s.artists.take(5).forEachIndexed {i,r -> val y=1190f+i*57;art(r,80f,y,48f,true);text("${i+1}. ${r.name}",y+35,30f,145f) }
   text("Top albums",1535f,42f)
   s.albums.take(3).forEachIndexed {i,r -> val x=80f+i*320;art(r,x,1560f,240f,false);text(r.name,1840f,26f,x,275f) }
   text("Top genres",1910f,42f)
   val genres=s.genres.take(5).map { it.name.take(16) }
   genres.chunked(3).forEachIndexed { row,names -> names.forEachIndexed { i,name -> text(name,1960f+row*44,27f,80f+i*315,286f) } }
  }
  if (options.includeMetrics) s.peakHour?.let { text("Peak listening hour  %02d:00".format(it),2080f,30f) }
  paint.color = if (theme == ReplayCardTheme.VINYL_LIGHT) android.graphics.Color.rgb(80,75,65) else android.graphics.Color.rgb(227,197,126)
  c.restore()
  c.drawReplayFooter(footer, appLogoBitmap(context,112), avatar, height-68f, foreground)
  image
}

// On API 26–28 the picker can outlive the selected page or account. Only write the
// preview that was visible at the tap. Never put a full-size bitmap in the saved state.
@Composable internal fun rememberReplaySavePicker(onSaved: () -> Unit, onFailure: (String) -> Unit): (String, Bitmap) -> Unit =
 rememberReplaySavePicker(onSaved, onFailure, {})

@Composable internal fun rememberReplaySavePicker(
 onSaved: () -> Unit, onFailure: (String) -> Unit, onCancelled: () -> Unit,
): (String, Bitmap) -> Unit {
 val context = LocalContext.current
 val scope = rememberCoroutineScope()
 var pending by remember { mutableStateOf<Bitmap?>(null) }
 val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
  val selected = pending
  pending = null
  if (uri == null) onCancelled() else scope.launch {
   try {
    withContext(Dispatchers.IO) { writeCardPng(context, uri, checkNotNull(selected)) }
    onSaved()
   } catch (e: kotlinx.coroutines.CancellationException) { throw e }
   catch (_: Exception) { onFailure(context.getString(R.string.replay_failed)) }
  }
 }
 return { filename, image ->
  pending = image
  try { picker.launch(filename) } catch (_: Exception) {
   pending = null
   onFailure(context.getString(R.string.replay_failed))
  }
 }
}

private fun writeCardPng(context: Context, uri: Uri, image: Bitmap) {
 context.contentResolver.openOutputStream(uri)?.use {
  if(!image.compress(Bitmap.CompressFormat.PNG,100,it)) throw java.io.IOException("Could not write PNG")
 } ?: throw java.io.IOException("Could not open image destination")
}

@androidx.annotation.RequiresApi(29)
internal fun saveReplay(context: Context, image: Bitmap) =
 saveCardPng(context,image,"sonora-replay-${System.currentTimeMillis()}.png")

@androidx.annotation.RequiresApi(29)
internal fun saveCardPng(context: Context, image: Bitmap, filename: String) {
 val resolver=context.contentResolver
 val uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,ContentValues().apply {
  put(MediaStore.Images.Media.DISPLAY_NAME,filename)
  put(MediaStore.Images.Media.MIME_TYPE,"image/png")
  put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/SONORA")
  put(MediaStore.Images.Media.IS_PENDING,1)
 }) ?: throw java.io.IOException("Could not create image")
 var published = false
 try {
  writeCardPng(context,uri,image)
  published = resolver.update(uri,ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null) > 0
  if (!published) throw java.io.IOException("Could not publish image")
 } finally {
  if (!published) runCatching { resolver.delete(uri,null,null) }
 }
}

internal suspend fun shareReplay(context: Context,image: Bitmap, name: String = "stats") =
 shareCardPng(context, image, replayFilename(name), "Share your Replay", File(context.cacheDir, "replay"))

internal suspend fun shareCardPng(context: Context, image: Bitmap, filename: String, chooserTitle: String, directory: File) {
 val file=withContext(Dispatchers.IO) {
  directory.mkdirs()
  writeCardFile(directory, filename) { stream -> image.compress(Bitmap.CompressFormat.PNG,100,stream) }
 }
 withContext(Dispatchers.Main.immediate) {
  val uri = FileProvider.getUriForFile(context,"${context.packageName}.share",file)
  val send = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).apply {
   clipData = android.content.ClipData.newUri(context.contentResolver, filename, uri)
   addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  }
  val chooser = Intent.createChooser(send, chooserTitle)
  if (context !is android.app.Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
  context.startActivity(chooser)
 }
}
