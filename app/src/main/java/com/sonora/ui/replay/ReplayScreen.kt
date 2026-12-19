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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.pointer.pointerInput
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

/**
 * REPLAY'26 (spec §7): a 7-slide vertical story reel — Cover, Time &
 * Consistency, Local vs Hi-Res DNA, Top Track Spotlight, Top 5, Top Artists
 * & Listening Clock, and the final Bento share card (PNG export).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ReplayScreen(summary: ReplaySummary,range: ReplayRange,years: List<Int>,onRange: (ReplayRange)->Unit,
 onBack: ()->Unit,onPlay: (List<Track>)->Unit,onProfile: ()->Unit,profileName: String = "Local Listener",profileAvatar: String? = null,
 inventoryTracks: Int = 0,inventoryAlbums: Int = 0,inventoryHiRes: Int = 0) {
 val context=LocalContext.current;val scope=rememberCoroutineScope()

 val lead = summary.songs.firstOrNull()?.track ?: summary.albums.firstOrNull()?.track
 val cover = rememberCoverBitmap(lead,128)
 val heroCover = rememberCoverBitmap(lead,512)
 val tint by produceState(Color(0xFF302719),cover) {
  value=withContext(Dispatchers.Default) {
   cover?.let { PlayerArtwork.from(it).takeIf { art -> art.wash != null }?.palette?.container } ?: Color(0xFF302719)
  }
 }
 var shareError by remember {mutableStateOf<String?>(null)}
 var preview by remember {mutableStateOf<Bitmap?>(null)}
 var rendering by remember {mutableStateOf(false)}
 var exportHeight by remember {mutableIntStateOf(1920)}
 var saved by remember {mutableStateOf(false)}
 var shareTheme by remember { mutableStateOf(ReplayCardTheme.OBSIDIAN_GOLD) }
 var includeIdentity by remember { mutableStateOf(true) }
 var includeMetrics by remember { mutableStateOf(true) }
 var includeTrackDetails by remember { mutableStateOf(true) }
 var includeArtwork by remember { mutableStateOf(true) }
 var paused by remember { mutableStateOf(false) }
 var slideProgress by remember { mutableFloatStateOf(0f) }
 val savePicker=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
  val image=preview
  if(uri!=null && image!=null) scope.launch {
   runCatching { withContext(Dispatchers.IO) { writeReplay(context,uri,image) } }.onSuccess { saved=true }.onFailure { shareError=it.message }
  }
 }
 val pagerState = rememberPagerState(pageCount = { 7 })
 val minutesCount = remember { Animatable(0f) }
 val early = summary.plays < 10 || summary.listenedMs < 30 * 60_000L
 val totalClassifiedPlays = summary.classifiedPlays
 val localPlays = (summary.classifiedPlays - summary.streamedPlays).coerceAtLeast(0)
 val topCodec = summary.topCodec

 LaunchedEffect(pagerState.currentPage) { slideProgress = 0f }
 LaunchedEffect(pagerState.currentPage, summary.listenedMs) {
  if (pagerState.currentPage == 1) {
   minutesCount.snapTo(0f)
   minutesCount.animateTo((summary.listenedMs / 60_000L).toFloat(), tween(700))
  }
 }
 LaunchedEffect(pagerState.currentPage, paused) {
  if (paused || pagerState.currentPage >= 6) return@LaunchedEffect
  var elapsedNanos = slideProgress * 8_000_000_000f
  var lastFrame = 0L
  while (elapsedNanos < 8_000_000_000f) {
   withFrameNanos { frame ->
    if (lastFrame != 0L) elapsedNanos += (frame - lastFrame)
    lastFrame = frame
   }
   slideProgress = (elapsedNanos / 8_000_000_000f).coerceIn(0f, 1f)
  }
  if (pagerState.currentPage < 6) pagerState.animateScrollToPage(pagerState.currentPage + 1)
 }
 LaunchedEffect(preview != null, exportHeight, shareTheme, includeIdentity, includeMetrics, includeTrackDetails, includeArtwork, tint, summary, range) {
  if (preview == null) return@LaunchedEffect
  rendering = true
  saved = false
  shareError = null
  try {
   preview = renderReplay(
    context, summary, range, profileName, profileAvatar, tint.toArgb(), exportHeight,
    shareTheme, ReplayShareOptions(includeIdentity, includeMetrics, includeTrackDetails, includeArtwork),
    early, inventoryTracks, inventoryAlbums, inventoryHiRes,
   )
  } catch (error: Exception) {
   shareError = error.message ?: "Could not prepare the share image"
  } finally {
   rendering = false
  }
 }

 Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(tint,Color.Black,Color.Black)))) {
  VerticalPager(state = pagerState, modifier = Modifier.fillMaxSize().pointerInput(pagerState.currentPage) {
   detectTapGestures(
    onPress = {
     paused = true
     try { awaitRelease() } finally { paused = false }
    },
    onTap = { point ->
     val width = this@pointerInput.size.width.toFloat().coerceAtLeast(1f)
     val target = when {
      point.x < width * .30f -> (pagerState.currentPage - 1).coerceAtLeast(0)
      point.x > width * .70f -> (pagerState.currentPage + 1).coerceAtMost(6)
      else -> pagerState.currentPage
     }
     if (target != pagerState.currentPage) scope.launch { pagerState.animateScrollToPage(target) }
    },
   )
  }) { page ->
   Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = LocalDockClearance.current),
    verticalArrangement = Arrangement.spacedBy(18.dp)) {
    when (page) {
     0 -> {
      Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
       GlassSurface {SymbolButton(Symbol.Back,"Back from Replay",onBack)}
       GlassSurface {IconButton(onProfile) {ProfileAvatar(profileAvatar,Modifier.size(30.dp))}}
      }
      Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
       Text("REPLAY'26",style=MaterialTheme.typography.headlineLarge.copy(fontFamily=androidx.compose.ui.text.font.FontFamily.Serif),fontWeight=FontWeight.Bold)
       Text(range.subtitle,style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
       Text("LOCAL EDITION · 2026", style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.sp), color=MaterialTheme.colorScheme.onSurfaceVariant)
       Text(profileName.takeIf {it.isNotBlank() && it!="null"}?.uppercase() ?: "LOCAL LISTENER", style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.sp), color=MaterialTheme.colorScheme.onSurfaceVariant)
      }
      LazyRow(horizontalArrangement=Arrangement.spacedBy(8.dp)) {(years.map {ReplayRange(it)}+ReplayRange.Lifetime).forEach {r -> item {FilterChip(range==r,{onRange(r)},label={Text(r.label)},colors=FilterChipDefaults.filterChipColors(selectedContainerColor=MaterialTheme.colorScheme.primary,selectedLabelColor=Color.Black))}}}
      if (heroCover != null) {
       Box(Modifier.fillMaxWidth().aspectRatio(1.35f).clip(RoundedCornerShape(24.dp))) {
        Image(heroCover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha=.55f)), startY = 300f)))
       }
      }
      if (early) {
       GlassSurface { Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("Your archive has just begun", style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.SemiBold)
        Text("A few more plays and your REPLAY'26 story fills in. Your local library so far:", style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(10.dp)) {
         listOf("Tracks" to inventoryTracks, "Albums" to inventoryAlbums, "Hi-Res" to inventoryHiRes).forEach { (label, value) ->
          Column(Modifier.weight(1f), horizontalAlignment=Alignment.CenterHorizontally) {
           Text("$value", style=MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings="tnum"))
           Text(label, style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
          }
         }
        }
       }}
      }
      Spacer(Modifier.weight(1f))
      Text("Swipe up for your year", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant, modifier=Modifier.align(Alignment.CenterHorizontally))
     }
     1 -> {
      Text("Time & Consistency", style=MaterialTheme.typography.headlineLarge, fontWeight=FontWeight.Bold)
      Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(12.dp)) {
       GlassSurface(Modifier.weight(1f)) { Column(Modifier.padding(18.dp)) {
        Text("MINUTES LISTENED", style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.sp), color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${minutesCount.value.toInt()}", style=MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings="tnum"))
       }}
       GlassSurface(Modifier.weight(1f)) { Column(Modifier.padding(18.dp)) {
        Text("TOTAL PLAYS", style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.sp), color=MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${summary.plays}", style=MaterialTheme.typography.headlineLarge.copy(fontFeatureSettings="tnum"))
       }}
      }
      summary.peakDay?.let { Text("Most active day: $it · ${durationLabel(summary.peakDayMs)} of listening", style=MaterialTheme.typography.bodyMedium) }
      summary.peakHour?.let { Text("You listen most around %02d:00".format(it), style=MaterialTheme.typography.bodyMedium) }
      if (summary.longestStreakDays > 0) Text("Longest streak: ${summary.longestStreakDays} days", style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"))
      Text("Most active day and listening hour come from your actual play history.", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.weight(1f))
     }
     2 -> {
      Text("Local vs Hi-Res DNA", style=MaterialTheme.typography.headlineLarge, fontWeight=FontWeight.Bold)
      if (totalClassifiedPlays > 0) {
       val localFlacPct = (summary.localFlacPlays * 100f / totalClassifiedPlays).toInt()
       val localOtherPct = ((localPlays - summary.localFlacPlays).coerceAtLeast(0) * 100f / totalClassifiedPlays).toInt()
       val streamingPct = (summary.streamedPlays * 100f / totalClassifiedPlays).toInt()
       val hiResPct = (summary.hiResPlays * 100f / totalClassifiedPlays).toInt()
       Text("Local FLAC vs Streaming", style=MaterialTheme.typography.titleMedium)
       Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(50))) {
        if (localFlacPct > 0) Box(Modifier.weight(localFlacPct.toFloat()).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        if (localOtherPct > 0) Box(Modifier.weight(localOtherPct.toFloat()).fillMaxHeight().background(Color.White.copy(alpha=.38f)))
        if (streamingPct > 0) Box(Modifier.weight(streamingPct.toFloat()).fillMaxHeight().background(Color.White.copy(alpha=.16f)))
       }
       Text("$localFlacPct% local FLAC · $localOtherPct% other local · $streamingPct% streamed", style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"), color=MaterialTheme.colorScheme.onSurfaceVariant)
       Spacer(Modifier.height(8.dp))
       Text("24-bit", style=MaterialTheme.typography.titleMedium)
       Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(50))) {
        Box(Modifier.weight(hiResPct.coerceAtLeast(1).toFloat()).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
        Box(Modifier.weight((100 - hiResPct).coerceAtLeast(1).toFloat()).fillMaxHeight().background(Color.White.copy(alpha=.15f)))
       }
       Text("$hiResPct% at 24-bit or higher", style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"), color=MaterialTheme.colorScheme.onSurfaceVariant)
       topCodec?.let { Text("Top codec: $it", style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum")) }
       Text("Based on $totalClassifiedPlays identified plays of ${summary.plays} total.", style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
      } else {
       Text("Listen for at least 30 seconds to start your REPLAY'26 DNA.", style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
      }
      Spacer(Modifier.weight(1f))
     }
     3 -> {
      Text("Top Track", style=MaterialTheme.typography.headlineLarge, fontWeight=FontWeight.Bold)
      val top = summary.songs.firstOrNull()
      if (top != null) {
       if (heroCover != null) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.2f).clip(RoundedCornerShape(24.dp))) {
         Image(heroCover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
         Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha=.65f)), startY = 320f)))
         Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
          Text(top.name, style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold, maxLines=2, overflow=TextOverflow.Ellipsis)
          Text(top.subtitle, style=MaterialTheme.typography.bodyMedium, color=Color.White.copy(alpha=.8f), maxLines=1, overflow=TextOverflow.Ellipsis)
         }
        }
       }
       top.track?.lyrics?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let { quote ->
        Text("“$quote”", style=MaterialTheme.typography.titleMedium, fontWeight=FontWeight.Medium)
       }
       Text("${top.plays} plays · ${durationLabel(top.listenedMs)} listened", style=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum"), color=MaterialTheme.colorScheme.onSurfaceVariant)
      } else Text("No top track yet — play something you love.", style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
      Spacer(Modifier.weight(1f))
     }
     4 -> {
      Text("Top 5 Tracks", style=MaterialTheme.typography.headlineLarge, fontWeight=FontWeight.Bold)
      if (summary.songs.isEmpty()) Text("Listen for at least 30 seconds to start your REPLAY'26.", style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
      summary.songs.take(5).forEachIndexed { i, rank -> RankRow(i+1, rank, false, false) { rank.track?.let { onPlay(listOf(it)) } }; HorizontalDivider(color=Color.White.copy(alpha=.08f)) }
      summary.albums.firstOrNull()?.let { album ->
       Text("Top album", style=MaterialTheme.typography.titleLarge, fontWeight=FontWeight.SemiBold)
       RankRow(1, album, false, false) { album.track?.let { onPlay(listOf(it)) } }
      }
      Spacer(Modifier.weight(1f))
     }
     5 -> {
      Text("Top Artists & Listening Clock", style=MaterialTheme.typography.headlineLarge, fontWeight=FontWeight.Bold)
      if (summary.artists.isEmpty()) Text("Your top artists will appear here.", style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
      summary.artists.take(5).forEachIndexed { i, rank -> RankRow(i+1, rank, false, true) { rank.track?.let { onPlay(listOf(it)) } }; HorizontalDivider(color=Color.White.copy(alpha=.08f)) }
      summary.peakHour?.let { Text("Peak listening hour · %02d:00".format(it), style=MaterialTheme.typography.titleMedium.copy(fontFeatureSettings="tnum")) }
      summary.peakDay?.let { Text("Biggest day: $it", style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant) }
      if (summary.hourlyListeningMs.any { it > 0L }) {
       Text("Listening by hour", style=MaterialTheme.typography.titleMedium)
       val accent = MaterialTheme.colorScheme.primary
       Canvas(Modifier.fillMaxWidth().height(82.dp)) {
        val maximum = summary.hourlyListeningMs.maxOrNull()?.coerceAtLeast(1L) ?: 1L
        val gap = 2.dp.toPx()
        val barWidth = (size.width - gap * 23f) / 24f
        summary.hourlyListeningMs.forEachIndexed { hour, value ->
         val height = (value.toFloat() / maximum * size.height).coerceAtLeast(if (value > 0) 2.dp.toPx() else 0f)
         drawRoundRect(
          color = if (hour == summary.peakHour) accent else Color.White.copy(alpha = .32f),
          topLeft = androidx.compose.ui.geometry.Offset(hour * (barWidth + gap), size.height - height),
          size = androidx.compose.ui.geometry.Size(barWidth, height),
          cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
         )
        }
       }
       Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
        listOf("00", "06", "12", "18", "24").forEach { Text(it, style=MaterialTheme.typography.labelSmall.copy(fontFeatureSettings="tnum"), color=MaterialTheme.colorScheme.onSurfaceVariant) }
       }
      }
      Spacer(Modifier.weight(1f))
     }
     else -> {
      Text("Your Bento Card", style=MaterialTheme.typography.headlineLarge, fontWeight=FontWeight.Bold)
      Text("A keepsake of your year in listening, ready to save or share.", style=MaterialTheme.typography.bodyMedium, color=MaterialTheme.colorScheme.onSurfaceVariant)
      if (early) GlassSurface { Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement=Arrangement.spacedBy(8.dp)) {
       Text("Your archive has just begun", style=MaterialTheme.typography.titleLarge)
       Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceEvenly) {
        listOf("Tracks" to inventoryTracks, "Albums" to inventoryAlbums, "Hi-Res" to inventoryHiRes).forEach { (label, count) ->
         Column(horizontalAlignment=Alignment.CenterHorizontally) {
          Text("$count", style=MaterialTheme.typography.titleLarge.copy(fontFeatureSettings="tnum"))
          Text(label, style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant)
         }
        }
       }
      }} else summary.albums.firstOrNull()?.let { album ->
       Row(verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(12.dp)) {
        CoverArt(album.track, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)), pixels=128)
        Column {
         Text("TOP ALBUM", style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.sp), color=MaterialTheme.colorScheme.onSurfaceVariant)
         Text(album.name, style=MaterialTheme.typography.titleMedium, maxLines=1, overflow=TextOverflow.Ellipsis)
         Text(album.subtitle, style=MaterialTheme.typography.bodySmall, color=MaterialTheme.colorScheme.onSurfaceVariant, maxLines=1, overflow=TextOverflow.Ellipsis)
        }
       }
      }
      OutlinedButton({ preview = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) },Modifier.fillMaxWidth(),enabled=!rendering,shape=RoundedCornerShape(18.dp)) {Text("Share my Replay",Modifier.padding(6.dp))}
      OutlinedButton({onPlay(summary.songs.mapNotNull {it.track})},Modifier.fillMaxWidth(),enabled=summary.songs.isNotEmpty(),shape=RoundedCornerShape(18.dp)) {Text("Play your REPLAY'26  ›",Modifier.padding(6.dp))}
      shareError?.let {Text(it,color=MaterialTheme.colorScheme.error)}
      Text("Archive by SONORA · 2026", style=MaterialTheme.typography.labelSmall.copy(letterSpacing=2.sp), color=MaterialTheme.colorScheme.onSurfaceVariant, modifier=Modifier.align(Alignment.CenterHorizontally))
      Spacer(Modifier.weight(1f))
     }
    }
   }
  }
  // Timed story segments; tapping one jumps to that slide.
  Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
   repeat(7) { i ->
    Box(Modifier.weight(1f).height(2.dp).clip(RoundedCornerShape(50))
     .background(Color.White.copy(alpha=.25f)).clickable { scope.launch { pagerState.animateScrollToPage(i) } }) {
     val fraction = when {
      i < pagerState.currentPage -> 1f
      i == pagerState.currentPage -> slideProgress
      else -> 0f
     }
     Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
    }
   }
  }
 }
 preview?.let { image ->
  ModalBottomSheet(onDismissRequest={preview=null},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),shape=RoundedCornerShape(topStart=28.dp,topEnd=28.dp),containerColor=Color(0xFF16161A)) {
   Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=24.dp).padding(bottom=20.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    Text("Share my Replay",style=MaterialTheme.typography.headlineMedium)
    Text("Choose a card style, shape, and what appears in the exported image.",style=MaterialTheme.typography.bodyMedium,color=MaterialTheme.colorScheme.onSurfaceVariant)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
     ReplayCardTheme.entries.forEach { option ->
      FilterChip(shareTheme == option, { shareTheme = option }, label = { Text(option.label) })
     }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
     FilterChip(exportHeight == 1350, { exportHeight = 1350 }, label = { Text("4:5 · 1080×1350") })
     FilterChip(exportHeight == 1920, { exportHeight = 1920 }, label = { Text("9:16 · 1080×1920") })
    }
    Text("Image privacy",style=MaterialTheme.typography.titleMedium)
    Text("These choices only affect the PNG; the switches are not drawn into it.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
    ReplayPrivacyToggle("Profile name", includeIdentity) { includeIdentity = it }
    ReplayPrivacyToggle("Listening totals", includeMetrics) { includeMetrics = it }
    ReplayPrivacyToggle("Track and album details", includeTrackDetails) { includeTrackDetails = it }
    ReplayPrivacyToggle("Cover artwork", includeArtwork) { includeArtwork = it }
    if (rendering) LinearProgressIndicator(Modifier.fillMaxWidth())
    else Image(image.asImageBitmap(),"Replay share card preview",Modifier.align(Alignment.CenterHorizontally).heightIn(max=440.dp).fillMaxWidth())
    Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
     FilledTonalButton({
      if(Build.VERSION.SDK_INT<29) savePicker.launch("sonora-replay.png") else scope.launch {
       runCatching { withContext(Dispatchers.IO) { saveReplay(context,image) } }.onSuccess { saved=true }.onFailure { shareError=it.message }
      }
     },Modifier.weight(1f).height(52.dp),enabled=!saved && !rendering) { Glyph(Symbol.Download, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(if(saved) "Saved" else "Save") }
     Button({scope.launch {runCatching {shareReplay(context,image)}.onFailure {shareError=it.message}}},Modifier.weight(1f).height(52.dp),enabled=!rendering,colors=ButtonDefaults.buttonColors(containerColor=Color.White,contentColor=Color.Black)) { Glyph(Symbol.Share, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Share") }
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
 val includeIdentity: Boolean,
 val includeMetrics: Boolean,
 val includeTrackDetails: Boolean,
 val includeArtwork: Boolean,
)

private suspend fun renderReplay(
 context: Context, s: ReplaySummary, range: ReplayRange, profileName: String, profileAvatar: String?,
 tint: Int, height: Int, theme: ReplayCardTheme, options: ReplayShareOptions,
 early: Boolean, inventoryTracks: Int, inventoryAlbums: Int, inventoryHiRes: Int,
) = withContext(Dispatchers.IO) {
  val image=createBitmap(1080,height);val c=Canvas(image)
  val avatar=if(options.includeIdentity) profileAvatar?.let {ArtworkLoader.load(context.contentResolver,context,Track("avatar",it,"","","",0,null,it),"avatar:$it")} else null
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
  val verticalScale = height / 2150f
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
  text("REPLAY'26",270f,100f)
  paint.typeface = previousTypeface
  text(range.subtitle,345f,38f)
  if (options.includeIdentity) {
   val circle=Path().apply {addCircle(120f,425f,40f,Path.Direction.CW)}
   c.withSave {
    c.clipPath(circle)
    if(avatar!=null) c.drawBitmap(avatar,null,RectF(80f,385f,160f,465f),Paint(Paint.ANTI_ALIAS_FLAG))
    else {paint.color=android.graphics.Color.rgb(227,197,126);c.drawCircle(120f,425f,40f,paint)}
   }
   paint.color=foreground;text(profileName.ifBlank {"Local Listener"},438f,36f,190f)
  }
  if (early) {
   paint.color=foreground;text("Your archive has just begun",560f,54f)
   if (options.includeMetrics) {
    paint.color=foreground;text("$inventoryTracks tracks",690f,42f)
    text("$inventoryAlbums albums",760f,42f)
    text("$inventoryHiRes Hi-Res tracks",830f,42f)
   }
  } else {
   if (options.includeMetrics) {
    paint.color=android.graphics.Color.rgb(227,197,126);text("${s.listenedMs/60000} minutes listened",560f,48f)
    paint.color=foreground;text("${s.plays} plays",630f,42f)
   }
  }
  suspend fun art(rank: ReplayRank, x: Float, y: Float, size: Float, round: Boolean) {
   if (!options.includeArtwork) return
   val t=rank.track ?: return
   val bmp=ArtworkLoader.load(context.contentResolver,context,t,"replay:${t.uri}:${t.modified}",if (size <= 56f) 128 else 320) ?: return
   val rect=RectF(x,y,x+size,y+size)
   c.withSave {
   if(round) c.clipPath(Path().apply { addCircle(x+size/2,y+size/2,size/2,Path.Direction.CW) })
   c.drawBitmap(bmp,null,rect,Paint(Paint.FILTER_BITMAP_FLAG))
   }
  }
  if (!early && options.includeTrackDetails) {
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
  text("Archive by SONORA · 2026",2130f,26f)
  c.restore()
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
 context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share your REPLAY'26"))
}
