package com.sonora.ui.nowplaying

import android.content.Context
import androidx.compose.animation.Crossfade
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.util.lerp
import androidx.core.content.edit
import com.sonora.ui.components.topChromeInsets
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.stateDescription
import com.sonora.ui.components.liquidGlass
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.zIndex
import com.sonora.core.audio.*
import com.sonora.data.*
import com.sonora.playback.PlaybackState
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NowPlayingScreen(p: PlaybackState,track: Track?,signal: AudioSignalPathDiagnostics,backend: OutputBackend,
 liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,motion: PlayerSheetMotion,onToggle: ()->Unit,onSeek: (Long)->Unit,
 onNext: ()->Unit,onPrevious: ()->Unit,onRepeat: ()->Unit,onShuffle: ()->Unit,onBackend: (OutputBackend)->Unit,onQueue: (Int)->Unit,queueTracks: List<Track>,
 onMoveQueue: (Int,Int)->Unit = {_,_->},autoPlay: Boolean = false,onAutoPlay: (Boolean)->Unit = {},
 dynamicArtworkTint: Boolean = true,showTechnicalSpecs: Boolean = true,showReplayGainInfo: Boolean = false, thumbnail: android.graphics.Bitmap? = null,
 positionMs: () -> Long = { p.positionMs },
) {
 val hiRes = signal.source?.let { isHiResFlac(it.mimeType, it.bitsPerSample, it.sampleRate) } ?: (track?.isHiRes == true)
 val bitmap = key(p.currentId) { rememberCoverBitmap(track) } ?: thumbnail
 val artwork by produceState(PlayerArtwork(), bitmap, dynamicArtworkTint) {
  value = if (dynamicArtworkTint && bitmap != null) withContext(Dispatchers.Default) {
   PlayerArtwork.from(bitmap)
  } else PlayerArtwork()
 }
 val palette = artwork.palette
 var section by remember {mutableIntStateOf(0)}
 val context = LocalContext.current.applicationContext
 val prefs = remember { context.getSharedPreferences("lyrics", Context.MODE_PRIVATE) }
 var romaji by remember { mutableStateOf(prefs.getBoolean("romaji", false)) }
 var providers by remember(p.currentId) { mutableStateOf(false) }
 var requested by remember(p.currentId) { mutableStateOf<LyricsSource?>(null) }
 var failed by remember(p.currentId) { mutableStateOf<LyricsSource?>(null) }
 var refresh by remember(p.currentId) { mutableStateOf(false) }
 var lyrics by remember(p.currentId) { mutableStateOf(OfflineLyrics()) }
 var stored by remember(p.currentId) { mutableStateOf(emptySet<String>()) }
 LaunchedEffect(track?.id, track?.lyrics, requested,romaji) {
  if (track == null) return@LaunchedEffect
  val saved = prefs.getString(track.id, null)
  val source = requested ?: LyricsSource.entries.find { it.id == saved } ?: LyricsSource.Local

  val dao = LibraryDatabase.get(context).library()
  try {
   val loaded = dao.loadLyrics(track, source, requested != null, romaji, refresh && requested != null)
   if (requested != null && loaded.lines.isEmpty()) error("No lyrics")
   stored=dao.cachedProviderIds(track.id).toSet()
   if (requested != null) {
    prefs.edit { putString(track.id, source.id) }
    providers = false
    requested = null
   }
   lyrics = loaded
  } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
  catch (_: Exception) {
   if (com.sonora.BuildConfig.DEBUG) android.util.Log.w("SonoraLyrics", "Could not load " + source.id)
   failed = source
   if (requested == null && source != LyricsSource.Local) {
    lyrics = withContext(Dispatchers.Default) { OfflineLyrics(lines = lyricLines(track.lyrics.orEmpty())) }
   }
   requested = null
  }
 }
 if (providers) ModalBottomSheet(onDismissRequest={ providers=false;requested=null },
  sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=Color.Transparent,contentColor=Color.White,dragHandle=null) {
  Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(topStart=28.dp,topEnd=28.dp),Color(0xF016161A))
   .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal=22.dp,vertical=12.dp)) {
   Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom=18.dp).size(36.dp,4.dp).background(Color.White.copy(alpha=.45f),CircleShape))
   Text("Lyrics provider", style=MaterialTheme.typography.headlineSmall, color=Color.White)
   Text("Online sources receive song details when you select them. Saved lyrics work offline.",modifier=Modifier.padding(top=6.dp,bottom=12.dp),style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
   LyricsSource.entries.forEach { source ->
    val selected = lyrics.source == source && lyrics.lines.isNotEmpty()
    val available = source != LyricsSource.Local || !track?.lyrics.isNullOrBlank()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
     .background(if(selected) Color.White.copy(alpha=.1f) else Color.Transparent)
     .selectable(selected, enabled=requested==null && track!=null && available, role=Role.RadioButton) {
      failed=null;refresh=false;requested=source
     }.heightIn(min=64.dp).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
     RadioButton(selected,onClick=null,colors=RadioButtonDefaults.colors(selectedColor=Color.White,unselectedColor=Color.White.copy(alpha=.55f)))
     Column(Modifier.weight(1f).padding(start=12.dp)) {
      Text(source.label,style=MaterialTheme.typography.titleMedium,color=Color.White)
      Text(when {
       requested==source -> "Loading lyrics..."
       failed==source && source.id in stored -> "Refresh failed. Saved lyrics available."
       failed==source -> "Could not load lyrics. Tap to retry."
       selected -> when {
        lyrics.lines.any { it.marks.isNotEmpty() } -> "Current provider · Word sync"
        lyrics.synced -> "Current provider · Line sync"
        else -> "Current provider · Plain text"
       }
       !available -> "Lyrics not found"
       source.id in stored || source==LyricsSource.Local -> "Lyrics found · Tap to use"
       else -> "Tap to fetch"
      },style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
     }
     if (requested == source) CircularProgressIndicator(Modifier.size(20.dp),color=Color.White,strokeWidth=2.dp)
     else if (source != LyricsSource.Local && source.id in stored) {
      SymbolButton(Symbol.Refresh, "Fetch fresh lyrics from " + source.label, {
       failed = null
       refresh = true
       requested = source
      }, enabled = requested == null)
     }
    }
   }
  }
 }
 val lines=lyrics.lines
 val lyricOffset = if (lyrics.source == LyricsSource.Local && track != null && track.sampleRate > 0)
  track.startFrame * 1000 / track.sampleRate else 0L
 val active by remember(lyrics, lyricOffset, positionMs) {
  derivedStateOf { if (lyrics.synced) LrcParser.activeIndex(lines, positionMs() + lyricOffset) else -1 }
 }
 val white=Color(0xFFF9F8FC);val muted=white.copy(alpha=.65f)
 val artworkScale by animateFloatAsState(if(p.playing) 1.025f else 1f, spring(.78f, 260f), label="artwork scale")
 val dismiss = motion::close
 androidx.activity.compose.BackHandler { if(section != 0) section=0 else dismiss() }
 val dragHandle = Modifier.draggable(
  state = rememberDraggableState { motion.dragPlayer(it) },
  orientation = Orientation.Vertical,
  onDragStopped = { motion.release(it) },
 )
 val sheetScrollConnection = remember(motion) {
  object : NestedScrollConnection {
   override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    if (section != 0 || source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
    return Offset(0f, motion.dragPlayer(available.y))
   }

   override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
    if (section != 0 || !motion.dragging || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
    return Offset(0f, motion.dragPlayer(available.y))
   }

   override suspend fun onPreFling(available: Velocity): Velocity {
    if (section != 0 || !motion.dragging) return Velocity.Zero
    motion.release(available.y)
    return Velocity(0f, available.y)
   }
  }
 }
 CompositionLocalProvider(LocalContentColor provides white) {
 Box(Modifier.fillMaxSize().nestedScroll(sheetScrollConnection).onSizeChanged { motion.height = it.height.coerceAtLeast(1).toFloat() }.graphicsLayer {
  val mini = motion.miniCover
  val travel = if (mini.isEmpty) size.height else mini.top - 8.dp.toPx()
  translationY = (1f - motion.progress) * travel
  shape=RoundedCornerShape((24f*(translationY/300.dp.toPx()).coerceIn(0f,1f)).dp)
  clip=true
 }) {
  PlayerBackdrop(artwork, Modifier.fillMaxSize().graphicsLayer { alpha = (motion.progress * 1.65f).coerceAtMost(1f) })
   AnimatedContent(
    targetState=if(section==2) 0 else section,
    modifier = Modifier.graphicsLayer {
     alpha = if (section == 1 || section == 3) ((motion.progress - .12f) / .65f).coerceIn(0f, 1f) else 1f
    },
    transitionSpec={
     val direction = if(targetState == 0) -1 else 1
     (fadeIn(tween(180)) + slideInVertically(tween(250, easing=panelEasing)) { direction * it / 14 }) togetherWith
      (fadeOut(tween(120)) + slideOutVertically(tween(180, easing=panelEasing)) { -direction * it / 18 })
    },
    label="now-playing-queue-transition",
   ) { page ->
   if(page==3 || page==1) QueueCanvas(p,track,queueTracks,liked,onFavorite,onMore,onSeek,onToggle,onPrevious,onNext,onShuffle,onRepeat,onQueue,onMoveQueue,autoPlay,onAutoPlay,{section=if(page==1) 0 else 1},{section=if(page==3) 0 else 3},white,muted,dragHandle,if(page==1) lines else null,active,lyricOffset,positionMs,signal.outputName(),
     lyrics,romaji,{ romaji=!romaji; prefs.edit { putBoolean("romaji",romaji) } },{failed=null;providers=true},providers)
   else BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()) {
   val hero = (maxHeight - 416.dp).coerceIn(220.dp, maxOf(220.dp, maxWidth * 1.16f))
   val deck = maxHeight - hero
   val side = maxOf(hero, maxWidth)
   val widthFraction = maxWidth / side
   val heightFraction = hero / side
   val scroll = rememberScrollState()
   val controls = Modifier.graphicsLayer { alpha = ((motion.progress - .45f) / .55f).coerceIn(0f, 1f) }
   Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
    Box(Modifier.fillMaxWidth().height(hero)) {
     Box(Modifier.matchParentSize()
      .dockedCover(motion, scroll)
      .semantics { contentDescription = "Now Playing artwork" }
      .drawWithCache {
       val mask = Brush.verticalGradient(.50f to Color.Transparent, .64f to Color.Black.copy(alpha=.06f),
        .76f to Color.Black.copy(alpha=.32f), .88f to Color.Black.copy(alpha=.78f), .96f to Color.Black.copy(alpha=.98f), 1f to Color.Black)
       val shade = Brush.verticalGradient(listOf(Color.Black.copy(alpha=.38f),Color.Transparent,Color.Transparent))
       onDrawWithContent {
        drawContent()
        val fade = ((motion.progress - .35f) / .65f).coerceIn(0f, 1f)
        drawRect(mask, alpha = fade, blendMode = BlendMode.DstOut)
        drawRect(shade, alpha = fade)
       }
      }) {
      // Keep the image square while the visible crop morphs from the dock into the hero.
      CoverBitmap(bitmap, Modifier.matchParentSize().wrapContentSize(unbounded = true).size(side).graphicsLayer {
       val mini = motion.miniCover
       val t = if (mini.isEmpty) 1f else motion.progress
       val start = mini.width / size.width.coerceAtLeast(1f)
       val zoom = lerp(1f, artworkScale, t) * lerp(start, 1f, t)
       scaleX = zoom / lerp(start / widthFraction, 1f, t)
       scaleY = zoom / lerp(start / heightFraction, 1f, t)
      }, 0.dp)
     }
    }
   Column(Modifier.fillMaxWidth().heightIn(min=deck.coerceAtLeast(0.dp)).then(controls).padding(horizontal=28.dp).padding(bottom=8.dp),verticalArrangement=Arrangement.SpaceBetween) {
    val source=signal.source
    val format=if(source!=null && source.sampleRate>0) buildList {
     add(source.mimeType?.substringAfter('/')?.uppercase() ?: "Audio");source.bitsPerSample?.let {add("$it-bit")};add(rateLabel(source.sampleRate) + if (source.sampleRate % 1000 == 0) ".0 kHz" else " kHz")
     track?.bitrate?.let {add("$it kbps")};add(when(source.channels) {1->"Mono";2->"Stereo";else->"${source.channels}ch"})
    }.joinToString(" · ") else track?.formatLabel() ?: "Format unavailable"
    if(showTechnicalSpecs) Text(format,Modifier.align(Alignment.CenterHorizontally)
     .clip(CircleShape).background(palette.container).clickable { section=2 }.padding(horizontal=12.dp,vertical=5.dp),
     style=MaterialTheme.typography.labelSmall,color=palette.onContainer, textAlign=TextAlign.Center)
    if(showReplayGainInfo) {
     val replayGain=track?.let {listOfNotNull(it.replayGainTrack?.let {gain -> "Track $gain"},it.replayGainAlbum?.let {gain -> "Album $gain"})}.orEmpty()
     if(replayGain.isNotEmpty()) Text("ReplayGain tags · ${replayGain.joinToString(" · ")}",Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    }
    Row(Modifier.fillMaxWidth().padding(vertical=6.dp), verticalAlignment=Alignment.CenterVertically) {
     Crossfade(p.title to p.artist, Modifier.weight(1f).padding(end=8.dp), tween(300), label="player credits") { (title, artist) ->
      Column {
       Text(title, Modifier.basicMarquee(), style=MaterialTheme.typography.titleLarge, fontSize=20.sp, maxLines=1, color=white)
       Text(artist, Modifier.basicMarquee(initialDelayMillis=2400), style=MaterialTheme.typography.titleMedium,
        fontSize=18.sp, fontWeight=FontWeight.Medium, maxLines=1, color=muted)
      }
     }
     FilledIconButton(onFavorite,colors=IconButtonDefaults.filledIconButtonColors(
      containerColor=if(liked) MaterialTheme.colorScheme.primary else white.copy(alpha=.13f),
      contentColor=if(liked) Color.Black else white),
      modifier=Modifier.semantics { contentDescription=if(liked) "Remove from liked music" else "Like track" }) {
      Glyph(Symbol.Star,Modifier.size(21.dp))
     }
     FilledIconButton(onMore,colors=IconButtonDefaults.filledIconButtonColors(containerColor=white.copy(alpha=.13f),contentColor=white),
      modifier=Modifier.semantics { contentDescription="Track options" }) { Glyph(Symbol.More,Modifier.size(21.dp)) }
    }
    Column {
     if(lines.isNotEmpty()) Text("\u266a  " + (lines.getOrNull(active)?.text?.takeIf { it.isNotBlank() } ?: "Lyrics") + "  \u203a",
      Modifier.fillMaxWidth().clickable { section=1 }, maxLines=1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.bodyMedium,color=muted)
     PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek) {
      TextButton({section=2}) {
       Glyph(Symbol.Wave,Modifier.size(16.dp))
       Spacer(Modifier.width(5.dp))
       Text(if(hiRes) "Hi-Res Lossless" else "Signal Path",
        style=MaterialTheme.typography.labelMedium,color=white)
      }
     }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
     IconButton(onPrevious,Modifier.size(58.dp).semantics {contentDescription="Previous track"}) {Glyph(Symbol.Previous,Modifier.size(41.dp))}
     IconButton(onToggle,Modifier.size(80.dp).semantics {contentDescription=if(p.playing) "Pause playback" else "Start playback"}) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(62.dp))}
     IconButton(onNext,Modifier.size(58.dp).semantics {contentDescription="Next track"}) {Glyph(Symbol.Next,Modifier.size(41.dp))}
    }
    HardwareVolume()
    Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
     SymbolButton(Symbol.Lyrics,"Synchronized lyrics",{section=1})
     SymbolButton(Symbol.Route,"Output route and signal path",{section=2})
     SymbolButton(Symbol.Queue,"Up Next queue",{section=3})
    }
    Text(signal.outputName()+" · "+signal.fidelityLabel(),Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted,textAlign=TextAlign.Center)
    if(p.buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
    p.error?.let {Text(it,color=Color(0xFFFFA4A4))}
   }
   }
    Column(Modifier.fillMaxWidth().then(controls).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.55f),Color.Transparent))).topChromeInsets().then(dragHandle),horizontalAlignment=Alignment.CenterHorizontally) {
     Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(white.copy(alpha=.45f)).clickable(onClick=dismiss))
     Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
      SymbolButton(Symbol.Down,"Close Now Playing",dismiss)
      Text("Playing from ${p.album.ifBlank {"Local collection"}}",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center,color=white)
      Box(Modifier.width(48.dp), contentAlignment = Alignment.Center) { if (hiRes) HiResMark() }
     }
    }
   }
  }
  }
 }
 if(section==2) SignalPathSheet(signal,backend,onBackend,track?.bitrate) { section=0 }
}

// The hero and mask keep fixed constraints. Only their layer moves with the finger.
private fun Modifier.dockedCover(motion: PlayerSheetMotion, scroll: ScrollState) = graphicsLayer {
 val mini = motion.miniCover
 val t = if (mini.isEmpty) 1f else motion.progress
 transformOrigin = TransformOrigin(0f, 0f)
 translationX = mini.left * (1f - t)
 translationY = if (t == 1f) 0f else (8.dp.toPx() + scroll.value) * (1f - t)
 scaleX = lerp(mini.width / size.width.coerceAtLeast(1f), 1f, t)
 scaleY = lerp(mini.height / size.height.coerceAtLeast(1f), 1f, t)
 shape = RoundedCornerShape((10f * (1f - t) / minOf(scaleX, scaleY).coerceAtLeast(.001f)).dp)
 clip = true
 compositingStrategy = CompositingStrategy.Offscreen
}

private data class QueueRowEntry(val key: String, val track: Track)

@Composable
private fun QueueCanvas(
 p: PlaybackState,track: Track?,queueTracks: List<Track>,liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,
 onSeek: (Long)->Unit,onToggle: ()->Unit,onPrevious: ()->Unit,onNext: ()->Unit,onShuffle: ()->Unit,onRepeat: ()->Unit,
 onQueue: (Int)->Unit,onMoveQueue: (Int,Int)->Unit,autoPlay: Boolean,onAutoPlay: (Boolean)->Unit,
 onLyrics: ()->Unit,onCloseQueue: ()->Unit,white: Color,muted: Color,modifier: Modifier,
 lyrics: List<LyricLine>?,activeLine: Int,lyricOffset: Long,positionMs: () -> Long,outputName: String,
 data: OfflineLyrics,romaji: Boolean,onRomaji: ()->Unit,onProviders: ()->Unit,providersOpen: Boolean,
) {
 val firstUpcoming = remember(p.queue, p.currentId, p.queueIndex) { p.firstUpcoming }
 val upcoming=remember(p.queue,firstUpcoming) { p.queue.drop(firstUpcoming) }
 val baseEntries=remember(upcoming) {
  val occurrences=mutableMapOf<String,Int>()
  upcoming.map { item ->
   val occurrence=occurrences[item.id] ?: 0
   occurrences[item.id]=occurrence+1
   QueueRowEntry(item.id + ":" + occurrence,item)
  }
 }
 var preview by remember(baseEntries, firstUpcoming, p.currentId) { mutableStateOf<List<QueueRowEntry>?>(null) }
 val queueEntries = preview ?: baseEntries
 val localTracks = remember(queueTracks) { queueTracks.associateBy { it.id } }
 val listState=key(p.currentId, firstUpcoming, lyrics) { rememberLazyListState() }
 var selecting by remember(baseEntries, firstUpcoming) { mutableStateOf(false) }
 var dockVisible by remember(listState) { mutableStateOf(true) }
 val interaction = listState.interactionSource
 val manuallyScrolling by interaction.collectIsDraggedAsState()
 var following by remember(listState) { mutableStateOf(true) }
 var focused by remember(listState) { mutableStateOf(false) }
 var touching by remember(listState) { mutableStateOf(false) }
 var touched by remember(listState) { mutableIntStateOf(0) }
 val canFocus = lyrics != null && lyrics.isNotEmpty() && p.playing && !providersOpen && !touching && !manuallyScrolling
 LaunchedEffect(canFocus, touched, listState) {
  focused = false
  if (canFocus) {
   kotlinx.coroutines.delay(5_000)
   focused = true
  }
 }
 fun showControls() {
  touched++
  focused=false
  dockVisible=true
 }
 val romanized = if (romaji) data.romanized else emptyMap()
 val density = LocalDensity.current
 val scrollControl = remember(listState, density) {
  object : NestedScrollConnection {
   var travel = 0f
   override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    if (source != NestedScrollSource.UserInput) return Offset.Zero
    if (consumed.y != 0f) following = false
    val delta = consumed.y + available.y.coerceAtLeast(0f)
    if (travel * delta < 0f) travel = 0f
    travel += delta
    if (kotlin.math.abs(travel) > 12f * density.density || delta > 0f && !listState.canScrollBackward) {
     dockVisible = travel > 0f
     travel = 0f
    }
    return Offset.Zero
   }
  }
 }
 LaunchedEffect(listState) {
  // A bigger viewport can itself reach the start of a short list. Only a gesture should reveal the dock.
  snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
   if (!scrolling) scrollControl.travel = 0f
  }
 }
 val stagger = remember(listState) { LyricsStagger() }
 LaunchedEffect(activeLine,following,lyrics,listState,romanized) {
  if (lyrics == null || !following || activeLine !in lyrics.indices) return@LaunchedEffect
  val gap = lyrics.getOrNull(activeLine + 1)?.let { it.timeMs - lyrics[activeLine].timeMs } ?: 1000L
  stagger.follow(listState, activeLine, (gap * .75).toInt().coerceIn(150, 580))
 }
 val latestOnMove by rememberUpdatedState(onMoveQueue)

 var heldKey by remember(baseEntries,listState) {mutableStateOf<String?>(null)}
 var heldCenter by remember {mutableFloatStateOf(0f)}
 var heldIndex by remember {mutableIntStateOf(-1)}
 fun settleDrag(delta: Float) {
  val info = listState.layoutInfo
  val rows = info.visibleItemsInfo
  val held = rows.firstOrNull { it.key == heldKey } ?: return
  val half = held.size / 2f
  heldCenter = (heldCenter + delta).coerceIn(half, (info.viewportEndOffset - half).coerceAtLeast(half))
  if (held.index != heldIndex) return
  val target = rows.firstOrNull { heldCenter >= it.offset && heldCenter < it.offset + it.size } ?: return
  if (target.index == heldIndex || target.index !in baseEntries.indices) return
  if (target.index == listState.firstVisibleItemIndex && listState.canScrollBackward) return
  preview = preview?.toMutableList()?.apply { add(target.index, removeAt(heldIndex)) }
  heldIndex = target.index
 }
 LaunchedEffect(heldKey, listState) {
  if (heldKey == null) return@LaunchedEffect
  val edge = 72f * density.density
  fun speed(): Float {
   val height = listState.layoutInfo.viewportEndOffset
   return when {
    heldCenter < edge && listState.canScrollBackward -> heldCenter - edge
    heldCenter > height - edge && listState.canScrollForward -> heldCenter + edge - height
    else -> 0f
   }
  }
  snapshotFlow { speed() != 0f }.collect { scrolling ->
   if (scrolling) {
    var last = withFrameNanos { it }
    while (heldKey != null && speed() != 0f) {
     val now = withFrameNanos { it }
     if (listState.scrollBy(speed() * 14f * ((now-last)/1e9f).coerceAtMost(.04f)) == 0f) break
     settleDrag(0f)
     last = now
    }
   }
  }
 }
 val watchTouches = if (lyrics == null) Modifier else Modifier.then(
  if (focused) Modifier.semantics { onClick("Show lyrics controls") { showControls();true } } else Modifier
 ).pointerInput(listState) {
  awaitEachGesture {
   val down = awaitFirstDown(requireUnconsumed=false, pass=PointerEventPass.Initial)
   if (focused) {
    down.consume()
    showControls()
   }
   touching=true
   try {
    while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit
   } finally {
    touching=false
    touched++
   }
  }
 }
 Column(Modifier.fillMaxSize().then(watchTouches).topChromeInsets().navigationBarsPadding().padding(horizontal=20.dp).padding(bottom=4.dp)) {
  Box(Modifier.fillMaxWidth().height(24.dp).then(modifier).semantics {
   contentDescription = "Drag player down"
  },contentAlignment=Alignment.Center) {
   Box(Modifier.size(36.dp,4.dp).background(white.copy(alpha=.45f),CircleShape))
  }
  AnimatedVisibility(!focused,
   enter=expandVertically(expandFrom=Alignment.Top) + fadeIn(),
   exit=shrinkVertically(shrinkTowards=Alignment.Top) + fadeOut(tween(140)),
  ) {
  Column {
  Row(Modifier.fillMaxWidth().clickable(onClickLabel="Show playback controls") { showControls();following=true }.padding(bottom=17.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)) {
   CoverArt(track,Modifier.size(46.dp),cornerRadius=11.dp, pixels=128)
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
    Text(p.title,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall.copy(fontWeight=FontWeight.Bold),color=white)
    Text(p.artist,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=muted)
   }
   Surface(shape=CircleShape,color=white.copy(alpha=.1f)) {CompositionLocalProvider(LocalContentColor provides if(liked) MaterialTheme.colorScheme.primary else white) {SymbolButton(Symbol.Star,"Favorite current track",onFavorite)}}
   Surface(shape=CircleShape,color=white.copy(alpha=.1f)) {SymbolButton(Symbol.More,"Track options",onMore)}
  }
  Row(Modifier.fillMaxWidth().padding(bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
    Text(if(lyrics==null) "Queue" else "Lyrics",style=MaterialTheme.typography.headlineMedium.copy(fontWeight=FontWeight.Bold),color=white)
    Text(if(lyrics==null) if (selecting) "Choose a track to play next" else "Next from: "+p.album.ifBlank {"Local queue"} else "Lyrics by "+data.source.label,modifier=Modifier.clickable(enabled=lyrics!=null,onClick=onProviders),style=MaterialTheme.typography.bodySmall,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
   }
   if (lyrics == null && upcoming.size > 1) {
    TextButton({ selecting = !selecting }) { Text(if (selecting) "Cancel" else "Select", color=white) }
   }
   TextButton(if(lyrics==null) onCloseQueue else onLyrics) {Text("Done",color=white)}
  }
  }
  }
  if (lyrics != null) BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
   val blur = remember(density) {
    List(7) { step ->
     val radius = step * density.density * .32f
     if (step == 0 || android.os.Build.VERSION.SDK_INT < 31) null else androidx.compose.ui.graphics.BlurEffect(radius, radius, androidx.compose.ui.graphics.TileMode.Decal)
    }
   }
   val anchor = if(data.synced) maxHeight * .26f else 24.dp
   LazyColumn(state=listState, modifier=Modifier.fillMaxSize().nestedScroll(scrollControl).fadeEdges(),
    contentPadding=PaddingValues(top=anchor,bottom=if(data.synced) maxHeight-anchor else 84.dp),
    verticalArrangement=Arrangement.spacedBy(10.dp)) {
    if (lyrics.isEmpty()) item { Text("No lyrics here. Choose a lyrics provider.",style=MaterialTheme.typography.bodyMedium,color=muted) }
    itemsIndexed(lyrics) { index, line ->
     SyncedLine(line, lyrics.getOrNull(index+1)?.timeMs, romanized[index], data.synced, index==activeLine,
      !following || manuallyScrolling || activeLine < 0, blur, { positionMs()+lyricOffset }, { stagger.lagOf(index) }) {
      onSeek((line.timeMs-lyricOffset).coerceIn(0,p.durationMs.coerceAtLeast(0)))
      following=true
     }
    }
   }
   androidx.compose.animation.AnimatedVisibility(!focused, Modifier.align(Alignment.BottomCenter),
    enter=slideInVertically { it } + fadeIn(), exit=slideOutVertically { it } + fadeOut(tween(150)),
   ) {
    val glass = Modifier.liquidGlass(CircleShape,Color(0xDD16161A))
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween, verticalAlignment=Alignment.CenterVertically) {
     IconButton(onProviders,glass.semantics { contentDescription="Lyrics provider" },
      colors=IconButtonDefaults.iconButtonColors(contentColor=Color.White)) { Glyph(Symbol.Globe) }
     if (!following && data.synced) TextButton({following=true;showControls()},glass) {
      Text("Follow lyrics",color=Color.White)
     }
     IconButton(onRomaji,glass.semantics {
      contentDescription="Romanize Japanese"
      stateDescription=if(romaji) "On" else "Off"
     }) { Text("\u6587A",color=Color.White.copy(alpha=if(romaji) 1f else .72f),fontWeight=FontWeight.Bold) }
    }
   }
  } else if(upcoming.isEmpty()) {
   Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {Text("Your queue is empty.",style=MaterialTheme.typography.bodyMedium,color=muted)}
  } else LazyColumn(state=listState,modifier=Modifier.weight(1f).fillMaxWidth().nestedScroll(scrollControl).fadeEdges(),contentPadding=PaddingValues(vertical=12.dp)) {
   itemsIndexed(queueEntries,key={_,entry -> entry.key}) {index,entry ->
    val item=entry.track
    val localTrack=localTracks[item.id] ?: item
    val held=heldKey==entry.key
    Row(
     Modifier.fillMaxWidth().heightIn(min=60.dp)
      .animateItem(fadeInSpec=null,fadeOutSpec=null,placementSpec=if(held) null else spring(.84f, 460f))
      .graphicsLayer {translationY=if(held) listState.layoutInfo.visibleItemsInfo.firstOrNull {it.key==entry.key}?.let {heldCenter-it.offset-it.size/2f} ?: 0f else 0f
       scaleX=if(held) 1.025f else 1f;scaleY=if(held) 1.025f else 1f}
      .then(if(held) Modifier.zIndex(1f).background(Color(0xFF34343A), RoundedCornerShape(12.dp)) else Modifier)
      .clickable(enabled=heldKey==null) {
       if (selecting) {
        if (index > 0) latestOnMove(firstUpcoming+index, firstUpcoming)
        selecting = false
       } else onQueue(firstUpcoming+index)
      }.padding(vertical=6.dp),
     verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp),
    ) {
     CoverArt(localTrack,Modifier.size(44.dp),cornerRadius=10.dp, pixels=128)
     Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
      Text(item.title,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall,color=white)
      Text(item.artist,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=muted)
     }
    if (selecting) Glyph(Symbol.Plus) else Box(
     Modifier.size(48.dp).semantics {
      contentDescription="Drag to reorder " + item.title
      customActions = buildList {
       if (index > 0) add(CustomAccessibilityAction("Move up") { latestOnMove(firstUpcoming+index, firstUpcoming+index-1); true })
       if (index < queueEntries.lastIndex) add(CustomAccessibilityAction("Move down") { latestOnMove(firstUpcoming+index, firstUpcoming+index+1); true })
      }
     }.pointerInput(entry.key,baseEntries,listState) {
      detectDragGestures(
       onDragStart={
        listState.layoutInfo.visibleItemsInfo.firstOrNull {it.key==entry.key}?.let {info ->
         preview=baseEntries;heldKey=entry.key;heldIndex=info.index;heldCenter=info.offset+info.size/2f
        }
       },
       onDragEnd={
        val from=baseEntries.indexOfFirst {it.key==entry.key}
        if(heldKey==entry.key && from>=0 && heldIndex in baseEntries.indices && heldIndex!=from) {
         latestOnMove(firstUpcoming+from,firstUpcoming+heldIndex)
        }
        preview=null;heldKey=null;heldIndex=-1
       },
       onDragCancel={preview=null;heldKey=null;heldIndex=-1},
       onDrag={change,amount ->
        change.consume()
        if(heldKey==entry.key) settleDrag(amount.y)
       },
      )
     },
     contentAlignment=Alignment.Center,
    ) {
     Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
      repeat(2) { Box(Modifier.size(17.dp,2.dp).background(if(held) white else muted, CircleShape)) }
     }
    }
    }
   }
  }
  // The weighted list already slides the dock as its height changes.
  AnimatedVisibility(dockVisible && !focused,
   enter = expandVertically(spring(.92f, 520f), expandFrom = Alignment.Top) + fadeIn(tween(150)),
   exit = shrinkVertically(spring(1f, 820f), shrinkTowards = Alignment.Top) + fadeOut(tween(160)),
  ) {
  Column(Modifier.fillMaxWidth().padding(top=6.dp)) {
   if (lyrics == null && data.lines.isNotEmpty()) {
    Text(data.lines.getOrNull(activeLine)?.text ?: "Lyrics",Modifier.fillMaxWidth().clickable(onClick=onLyrics),maxLines=1,overflow=TextOverflow.Ellipsis,color=muted)
   }
   PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek)
   Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
    IconButton(onPrevious,Modifier.size(52.dp).semantics { contentDescription="Previous track" }) {Glyph(Symbol.Previous,Modifier.size(29.dp))}
    IconButton(onToggle,Modifier.size(66.dp).semantics { contentDescription=if(p.playing) "Pause playback" else "Start playback" }) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(40.dp))}
    IconButton(onNext,Modifier.size(52.dp).semantics { contentDescription="Next track" }) {Glyph(Symbol.Next,Modifier.size(29.dp))}
   }
   HardwareVolume()
   Row(Modifier.fillMaxWidth().padding(top=2.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
    SymbolButton(Symbol.Lyrics,"Toggle lyrics",onLyrics)
    Box(Modifier.liquidGlass(CircleShape,white.copy(alpha=.13f))) {
     Row(verticalAlignment=Alignment.CenterVertically) {
      CompositionLocalProvider(LocalContentColor provides if(p.shuffle) MaterialTheme.colorScheme.primary else white) {SymbolButton(Symbol.Shuffle,"Toggle shuffle",onShuffle)}
      CompositionLocalProvider(LocalContentColor provides if(p.repeatMode>0) MaterialTheme.colorScheme.primary else white) {SymbolButton(Symbol.Repeat,"Repeat mode "+p.repeatMode,onRepeat)}
      TextButton({onAutoPlay(!autoPlay)}) {Text(if(autoPlay) "AUTO ON" else "AUTO",style=MaterialTheme.typography.labelSmall,color=if(autoPlay) MaterialTheme.colorScheme.primary else white)}
     }
    }
    SymbolButton(Symbol.Queue,"Toggle queue",onCloseQueue)
   }
   Text(outputName,Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
  }
  }
 }
}

private fun Modifier.fadeEdges() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
 val fade = Brush.verticalGradient(0f to Color.Transparent, .035f to Color.Black, .96f to Color.Black, 1f to Color.Transparent)
 onDrawWithContent { drawContent(); drawRect(fade, blendMode=BlendMode.DstIn) }
}
