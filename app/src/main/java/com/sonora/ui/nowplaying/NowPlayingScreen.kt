package com.sonora.ui.nowplaying

import android.content.Context
import com.sonora.player.PlayerTheme
import androidx.compose.ui.draw.blur
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import com.sonora.ui.theme.MotionTokens
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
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
import androidx.compose.ui.graphics.drawscope.clipPath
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
import com.sonora.playback.PlaybackRuntime
import com.sonora.playback.PlaybackState
import com.sonora.playback.VideoBackgroundSource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NowPlayingScreen(p: PlaybackState,track: Track?,signal: AudioSignalPathDiagnostics,backend: OutputBackend,
 liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,motion: PlayerSheetMotion,onToggle: ()->Unit,onSeek: (Long)->Unit,
 onNext: ()->Unit,onPrevious: ()->Unit,onRepeat: ()->Unit,onShuffle: ()->Unit,onBackend: (OutputBackend)->Unit,onQueue: (Int)->Unit,queueTracks: List<Track>,
 onMoveQueue: (Int,Int)->Unit = {_,_->},autoPlay: Boolean = false,onAutoPlay: (Boolean)->Unit = {},
 dynamicArtworkTint: Boolean = true,showTechnicalSpecs: Boolean = true,showReplayGainInfo: Boolean = false, thumbnail: android.graphics.Bitmap? = null,
 positionMs: () -> Long = { p.positionMs },
 theme: PlayerTheme = PlayerTheme.Default, onTheme: (PlayerTheme) -> Unit = {},
) {
 val host = androidx.activity.compose.LocalActivity.current
 val configuration = androidx.compose.ui.platform.LocalConfiguration.current
 val landscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
 var rotated by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
 DisposableEffect(host) {
  onDispose {
   if (rotated && host != null && !host.isChangingConfigurations) {
    host.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
   }
  }
 }
 var styles by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
 val hiRes = signal.source?.let { isHiResFlac(it.mimeType, it.bitsPerSample, it.sampleRate) } ?: (track?.isHiRes == true)
 val bitmap = key(p.currentId) { rememberCoverBitmap(track) } ?: thumbnail
 // Muted video belonging to the current YTM track, when the extractor found one.
 val videoSource by produceState<VideoBackgroundSource?>(null, p.currentId) {
  val c = PlaybackRuntime.coordinator
  value = c?.videoBackground?.value
  c?.videoBackground?.collect { value = it }
 }
 var videoMode by androidx.compose.runtime.saveable.rememberSaveable(p.currentId) { mutableStateOf(true) }
 val artwork by produceState(PlayerArtwork(), bitmap, dynamicArtworkTint) {
  value = if (dynamicArtworkTint && bitmap != null) withContext(Dispatchers.Default) {
   PlayerArtwork.from(bitmap)
  } else PlayerArtwork()
 }
 val palette = artwork.palette
 var section by androidx.compose.runtime.saveable.rememberSaveable {mutableIntStateOf(0)}
 val context = LocalContext.current.applicationContext
 // One muted ExoPlayer for the track video, rehomed between the blurred
 // background layer and the artwork box (Default/Poster video mode).
 val videoPlayer = remember(videoSource?.url, videoSource?.headers) {
  val src = videoSource ?: return@remember null
  val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(src.headers)
  ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build().apply {
   volume = 0f
   addListener(object : androidx.media3.common.Player.Listener {
    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
     android.util.Log.w("SonoraVideo", "background video error: ${error.errorCodeName} ${error.message}")
    }
    override fun onPlaybackStateChanged(state: Int) {
     if (state == androidx.media3.common.Player.STATE_READY) android.util.Log.i("SonoraVideo", "background video READY")
    }
   })
  }
 }
 DisposableEffect(videoPlayer) { onDispose { videoPlayer?.release() } }
 LaunchedEffect(videoSource?.url, videoPlayer) {
  val src = videoSource; val pl = videoPlayer
  if (src != null && pl != null) {
   pl.setMediaItem(MediaItem.Builder().setUri(src.url)
    .setMimeType(src.mimeType?.takeIf { it.startsWith("video/") }).build())
   pl.prepare()
  }
 }
 LaunchedEffect(p.playing, videoPlayer) {
  if (p.playing) videoPlayer?.play() else videoPlayer?.pause()
 }
 val videoPosNow = positionMs()
 LaunchedEffect(videoPosNow, videoPlayer) {
  val pl = videoPlayer ?: return@LaunchedEffect
  if (kotlin.math.abs(pl.currentPosition - videoPosNow) > 2000L) pl.seekTo(videoPosNow)
 }
 val prefs = remember { context.getSharedPreferences("lyrics", Context.MODE_PRIVATE) }
 val modes = listOf("Original","Furigana","Romaji")
 var mode by remember { mutableStateOf(prefs.getString("readingMode", if(prefs.getBoolean("romaji",false)) "Romaji" else "Original") ?: "Original") }
 var revision by remember { mutableIntStateOf(0) }
 var editing by remember(p.currentId) { mutableStateOf<ReadingOverride?>(null) }
 val editorScope = rememberCoroutineScope()
 val db = remember { LibraryDatabase.get(context).library() }
 editing?.let { entry ->
  var kana by remember(entry) { mutableStateOf(entry.kana) }
  fun save(remove:Boolean) { editorScope.launch {
   if(remove) db.deleteReading(entry) else db.saveReading(entry.copy(kana=kana))
   revision++; editing=null
  } }
  AlertDialog(onDismissRequest={editing=null},title={Text(entry.token)},text={OutlinedTextField(kana,{kana=it.take(80)},label={Text("Kana for this song")})},
   confirmButton={TextButton({save(false)}, enabled=kana.isNotBlank() && kana.all {it in 'ぁ'..'ゖ'||it in 'ァ'..'ヶ'||it=='ー'}) { Text("Save") }},
   dismissButton={TextButton({if(entry.kana.isEmpty()) editing=null else save(true)}) { Text(if(entry.kana.isEmpty()) "Cancel" else "Reset") }})
 }
 var providers by remember(p.currentId) { mutableStateOf(false) }
 var requested by remember(p.currentId) { mutableStateOf<LyricsSource?>(null) }
 var autoRequested by remember(p.currentId) { mutableStateOf(false) }
 var failed by remember(p.currentId) { mutableStateOf<LyricsSource?>(null) }
 var refresh by remember(p.currentId) { mutableStateOf(false) }
 var lyrics by remember(p.currentId) { mutableStateOf(OfflineLyrics()) }
 var stored by remember(p.currentId) { mutableStateOf(emptySet<String>()) }
 LaunchedEffect(track?.id, track?.lyrics, requested, mode, revision) {
  if (track == null) return@LaunchedEffect
  val saved = prefs.getString(track.id, null)
  val savedSource = LyricsSource.entries.find { it.id == saved }
  val dao = LibraryDatabase.get(context).library()
  try {
   if (requested != null) {
    val source = requested!!
    val loaded = dao.loadLyrics(track, source, true, mode=="Romaji", refresh, mode=="Furigana")
    if (loaded.lines.isEmpty()) error("No lyrics")
    stored=dao.cachedProviderIds(track.id).toSet()
    prefs.edit { putString(track.id, source.id) }
    providers = false
    requested = null
    autoRequested = false
    lyrics = loaded
   } else if (savedSource != null && !autoRequested) {
    // Remembered provider for this song: cached lyrics only, no network.
    val loaded = dao.loadLyrics(track, savedSource, false, mode=="Romaji", false, mode=="Furigana")
    stored=dao.cachedProviderIds(track.id).toSet()
    lyrics = loaded
   } else {
    // No saved provider (first visit to this song, or the user picked Auto):
    // detect across every provider and remember the first that answers.
    val loaded = dao.loadLyricsAuto(track, mode=="Romaji", mode=="Furigana")
    stored=dao.cachedProviderIds(track.id).toSet()
    prefs.edit { putString(track.id, loaded.source.id) }
    providers = false
    autoRequested = false
    lyrics = loaded
   }
  } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
  catch (_: Exception) {
   if (com.sonora.BuildConfig.DEBUG) android.util.Log.w("SonoraLyrics", "Could not load " + (requested?.id ?: savedSource?.id ?: "auto"))
   if (requested != null) failed = requested
   if (requested == null) {
    lyrics = withContext(Dispatchers.Default) { OfflineLyrics(lines = lyricLines(track.lyrics.orEmpty())) }
   }
   requested = null
   autoRequested = false
  }
 }
 if (providers) ModalBottomSheet(onDismissRequest={ providers=false;requested=null },
  sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=Color.Transparent,contentColor=Color.White,dragHandle=null) {
  Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(topStart=28.dp,topEnd=28.dp),Color(0xF016161A))
   .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal=22.dp,vertical=12.dp)) {
   Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom=18.dp).size(36.dp,4.dp).background(Color.White.copy(alpha=.45f),CircleShape))
   Text("Lyrics provider", style=MaterialTheme.typography.headlineSmall, color=Color.White)
   Text("Auto tries every provider until one answers, then remembers it for this song. Online sources receive song details when they are asked. Saved lyrics work offline.",modifier=Modifier.padding(top=6.dp,bottom=12.dp),style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
   // Auto: forget the provider remembered for this song and detect again.
   val autoSelected = track != null && prefs.getString(track.id, null) == null && lyrics.lines.isNotEmpty()
   Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
    .background(if(autoSelected) Color.White.copy(alpha=.1f) else Color.Transparent)
    .selectable(autoSelected, enabled=requested==null && track!=null, role=Role.RadioButton) {
     val t = track ?: return@selectable
     prefs.edit { remove(t.id) }
     failed=null; refresh=false; autoRequested=true; revision++
    }.heightIn(min=64.dp).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
    RadioButton(autoSelected,onClick=null,colors=RadioButtonDefaults.colors(selectedColor=Color.White,unselectedColor=Color.White.copy(alpha=.55f)))
    Column(Modifier.weight(1f).padding(start=12.dp)) {
     Text("Auto (all providers)",style=MaterialTheme.typography.titleMedium,color=Color.White)
     Text(when {
      autoRequested -> "Detecting lyrics from all providers..."
      autoSelected -> "Current provider · " + lyrics.source.label
      else -> "Try every provider and remember the first that works"
     },style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
    }
    if (autoRequested) CircularProgressIndicator(Modifier.size(20.dp),color=Color.White,strokeWidth=2.dp)
   }
   LyricsSource.entries.forEach { source ->
    val selected = lyrics.source == source && lyrics.lines.isNotEmpty()
    val available = when (source) {
     LyricsSource.Local -> !track?.lyrics.isNullOrBlank()
     LyricsSource.YouTubeMusic, LyricsSource.YouTubeTranscript ->
      track?.id?.startsWith("ytm:") == true || track?.uri?.startsWith("ytm://") == true
     else -> true
    }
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
 val white=Color(0xFFF9F8FC);val muted=white.copy(alpha=if (theme == PlayerTheme.Vinyl) .84f else .65f)
 val reducedMotion = com.sonora.ui.theme.LocalReducedEffects.current
 val artworkScale by animateFloatAsState(if(p.playing || reducedMotion) 1f else .98f, tween(MotionTokens.EMPHASIZED_MS), label="artwork scale")
 // Artwork entrance (spec §7.2): settles from a slight scale-up fade when a
 // track first appears, without delaying the controls underneath it.
 val artworkEntrance = remember(p.currentId) { Animatable(if (reducedMotion) 1f else .96f) }
 LaunchedEffect(p.currentId) {
  if (reducedMotion) artworkEntrance.snapTo(1f) else artworkEntrance.animateTo(1f, tween(MotionTokens.SPATIAL_MS, easing = MotionTokens.Decelerate))
 }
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
  translationY = if (reducedMotion) 0f else (1f - motion.progress) * travel
  alpha = if (reducedMotion) motion.progress else 1f
  shape=RoundedCornerShape((24f*(translationY/300.dp.toPx()).coerceIn(0f,1f)).dp)
  clip=true
 }) {
  PlayerBackdrop(artwork, Modifier.fillMaxSize().graphicsLayer { alpha = (motion.progress * 1.65f).coerceAtMost(1f) },
   drift = if (theme != PlayerTheme.Default || section != 0 || styles) null else {
    { kotlin.math.sin(positionMs() * Math.PI / 16000.0).toFloat() * motion.progress }
   })
   AnimatedContent(
    targetState=(if(section==2) 0 else section) to theme,
    modifier = Modifier.graphicsLayer {
     alpha = if (section == 1 || section == 3) ((motion.progress - .12f) / .65f).coerceIn(0f, 1f) else 1f
    },
    transitionSpec={
     if (reducedMotion) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
     else if (targetState.second != initialState.second) {
       (fadeIn(tween(190, 60)) + slideInVertically(tween(280, easing=panelEasing)) { it / 50 }) togetherWith fadeOut(tween(100))
     } else {
     val direction = if(targetState.first == 0) -1 else 1
     (fadeIn(tween(180)) + slideInVertically(tween(250, easing=panelEasing)) { direction * it / 14 }) togetherWith
      (fadeOut(tween(120)) + slideOutVertically(tween(180, easing=panelEasing)) { -direction * it / 18 })
     }
    },
    label="now-playing-queue-transition",
   ) { (page, layout) ->
   if(page==3 || page==1) QueueCanvas(p,track,queueTracks,liked,onFavorite,onMore,onSeek,onToggle,onPrevious,onNext,onShuffle,onRepeat,onQueue,onMoveQueue,autoPlay,onAutoPlay,{section=if(page==1) 0 else 1},{section=if(page==3) 0 else 3},white,muted,dragHandle,if(page==1) lines else null,active,lyricOffset,positionMs,signal.outputName(),
     lyrics,mode,{ mode=modes[(modes.indexOf(mode)+1)%3]; prefs.edit { putString("readingMode",mode) } },{ token -> track?.id?.let { id -> editorScope.launch { val entries=db.readings(id); if(p.currentId==id) editing=entries.find {it.token==token} ?: ReadingOverride(id,token,"") } } },{failed=null;providers=true},providers)
   else BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()
    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
   val wide = maxWidth > maxHeight && maxWidth >= 540.dp
   val wideVinyl = wide && layout == PlayerTheme.Vinyl
   val poster = layout == PlayerTheme.Poster
   val rail = !wide && layout != PlayerTheme.Default && maxWidth >= 300.dp && maxHeight >= 550.dp
   val widePoster = wide && poster
   val wideDefault = wide && layout == PlayerTheme.Default
   val curved = poster && (rail || wide)
   val pane = if (wide) minOf(maxWidth * (if (layout == PlayerTheme.Vinyl) .52f else .46f), maxWidth - 320.dp) else maxWidth
   val hero = if (wide) maxHeight else if (curved) maxHeight * .61f else if (layout == PlayerTheme.Vinyl) minOf(maxWidth * 1.28f, maxHeight * .63f) else (maxHeight - 416.dp).coerceIn(220.dp, maxOf(220.dp, maxWidth * 1.16f))
   val deck = if (wide) 0.dp else maxHeight - hero
    // Default/Poster can show the video sharp inside the artwork box
    // (toggleable to a plain thumbnail); Vinyl always uses the blurred
    // background layer behind the deck.
    val heroVideo = videoSource != null && videoMode && (layout == PlayerTheme.Default || layout == PlayerTheme.Poster)
   val side = maxOf(hero, pane)
   val widthFraction = pane / side
   val heightFraction = hero / side
   val scroll = rememberScrollState()
   val controls = Modifier.graphicsLayer {
    alpha = if (reducedMotion) 1f else ((motion.progress - .38f) / .62f).coerceIn(0f, 1f)
     alpha = alpha * alpha * (3f - 2f * alpha)
     translationY = (1f - alpha) * 12.dp.toPx()
   }
   val posterLyrics: @Composable (Modifier) -> Unit = { modifier ->
    val index = active.coerceAtLeast(0)
    PlayerLyricPreview(lines.getOrNull(index)?.text?.takeIf { it.isNotBlank() } ?: p.album.ifBlank { "Lyrics" },
     palette.onContainer, modifier.clickable { section=1 }, poster=true,
     reading=if (mode != "Original") lyrics.romanized[index] else null)
   }
   val cover: @Composable () -> Unit = {
    if (curved) Column(Modifier.width(pane).height(hero)) {
      Box(Modifier.fillMaxWidth().height(if (wide) hero else hero - 128.dp).semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }) {
      PlayerCover(bitmap, Modifier.matchParentSize().drawWithCache {
       val edge = size.height - 26.4.dp.toPx()
       val curve = androidx.compose.ui.graphics.Path().apply {
        lineTo(0f, edge)
        quadraticTo(size.width / 2, edge, size.width, edge - 51.2.dp.toPx())
        lineTo(size.width, 0f)
        close()
       }
       onDrawWithContent { clipPath(curve) { this@onDrawWithContent.drawContent() } }
      })
      if (heroVideo && videoPlayer != null) {
       AndroidView(factory = { AndroidPlayerView(it, videoPlayer) }, modifier = Modifier.matchParentSize())
      }
      if (videoSource != null) {
       Box(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 48.dp)) {
        VideoModePill(videoMode) { videoMode = !videoMode }
       }
      }
      Box(Modifier.align(Alignment.BottomCenter)) { PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek, curved = true) }
     }
      if (!wide) posterLyrics(Modifier.fillMaxWidth().padding(start=22.dp, end=76.dp, top=12.dp))
     } else if (poster) Spacer(Modifier.width(pane).height(hero)) else Box(Modifier.width(pane).height(hero)) {
      if (wideDefault && bitmap != null && !reducedMotion) {
       val nativeBlur = android.os.Build.VERSION.SDK_INT >= 31
       PlayerCover(if (nativeBlur) bitmap else artwork.wash ?: bitmap, Modifier.matchParentSize().graphicsLayer {
        alpha = motion.progress * .82f
        compositingStrategy = CompositingStrategy.Offscreen
       }.featherArtwork(outer = true).then(if (nativeBlur) Modifier.blur(18.dp) else Modifier))
      }
      Box(Modifier.matchParentSize()
       .then(if (!reducedMotion) Modifier.dockedCover(motion, if (wide) null else scroll, layout == PlayerTheme.Default)
        else Modifier.graphicsLayer { clip=true; compositingStrategy=CompositingStrategy.Offscreen })
       .semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }
       .then(if (wideDefault) Modifier.featherArtwork(outer=false) else Modifier)
       .drawWithCache {
        val mask = Brush.verticalGradient(.50f to Color.Transparent, .64f to Color.Black.copy(alpha=.06f),
        .76f to Color.Black.copy(alpha=.32f), .88f to Color.Black.copy(alpha=.78f), .96f to Color.Black.copy(alpha=.98f), 1f to Color.Black)
       val shade = Brush.verticalGradient(listOf(Color.Black.copy(alpha=.38f),Color.Transparent,Color.Transparent))
       onDrawWithContent {
        drawContent()
        val fade = ((motion.progress - .35f) / .65f).coerceIn(0f, 1f)
         if (!wide && layout == PlayerTheme.Default) drawRect(mask, alpha = fade, blendMode = BlendMode.DstOut)
        if (layout != PlayerTheme.Vinyl) drawRect(shade, alpha = fade)
       }
      }) {
      if (layout == PlayerTheme.Vinyl) {
       val clearance = if (wide) Modifier else Modifier.statusBarsPadding()
       VinylDeck(bitmap, p.playing, Modifier.fillMaxSize().then(clearance), p.currentId, p.buffering || styles || section != 0, wide,
         if (dynamicArtworkTint) androidx.compose.ui.graphics.lerp(palette.container,palette.accent,.32f).copy(alpha=.07f) else Color.Transparent) {
          if (p.durationMs > 0) positionMs().toFloat() / p.durationMs else 0f
         }
      } else if (heroVideo && videoPlayer != null) {
       AndroidView(factory = { AndroidPlayerView(it, videoPlayer) }, modifier = Modifier.fillMaxSize())
      } else
      // Keep the image square while the visible crop morphs from the dock into the hero.
      PlayerCover(bitmap, Modifier.matchParentSize().wrapContentSize(unbounded = true).size(side).graphicsLayer {
       val mini = motion.miniCover
       val t = if (mini.isEmpty || reducedMotion) 1f else motion.progress
       val start = mini.width / size.width.coerceAtLeast(1f)
       val zoom = lerp(1f, if (wideDefault) 1f else artworkScale, t) * lerp(start, 1f, t)
       scaleX = zoom / lerp(start / widthFraction, 1f, t) * artworkEntrance.value
       scaleY = zoom / lerp(start / heightFraction, 1f, t) * artworkEntrance.value
       alpha *= ((artworkEntrance.value - .96f) / .04f).coerceIn(0f, 1f)
      })
     }
     if (videoSource != null && layout == PlayerTheme.Default) {
      Box(Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 12.dp)) {
       VideoModePill(videoMode) { videoMode = !videoMode }
      }
     }
    }
   }
   val rotateButton: @Composable () -> Unit = {
      if (host != null && !host.isInMultiWindowMode && configuration.smallestScreenWidthDp < 600) {
       SymbolButton(Symbol.Refresh, if (rotated) "Use system rotation" else "Rotate player", {
        host.requestedOrientation = when {
         rotated -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
         landscape -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
         else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        }
        rotated = !rotated
       })
      }
   }
   val favorite: @Composable () -> Unit = {
     val heartScale = animateFloatAsState(if (liked && !reducedMotion) 1.08f else 1f, tween(175), label="like")
     FilledIconButton(onFavorite,colors=IconButtonDefaults.filledIconButtonColors(
      containerColor=if(liked) MaterialTheme.colorScheme.primary else white.copy(alpha=.13f),
      contentColor=if(liked) Color.Black else white),
      modifier=Modifier.semantics { contentDescription=if(liked) "Remove from liked music" else "Like track" }) {
      Glyph(if (wide || rail) Symbol.Heart else Symbol.Star,Modifier.size(21.dp).graphicsLayer { scaleX=heartScale.value;scaleY=scaleX })
     }
   }
   val more: @Composable () -> Unit = {
     FilledIconButton(onMore,colors=IconButtonDefaults.filledIconButtonColors(containerColor=white.copy(alpha=.13f),contentColor=white),
      modifier=Modifier.semantics { contentDescription="Track options" }) { Glyph(Symbol.More,Modifier.size(21.dp)) }
   }
   val transport: @Composable () -> Unit = {
      val colors = IconButtonDefaults.filledIconButtonColors(containerColor=white.copy(alpha=.15f),contentColor=white)
      FilledIconButton(onPrevious, Modifier.semantics { contentDescription="Previous track" }, colors=colors) { Glyph(Symbol.Previous) }
      FilledIconButton(onToggle, Modifier.semantics { contentDescription=if(p.playing) "Pause playback" else "Start playback" }, colors=colors) { Glyph(if(p.playing) Symbol.Pause else Symbol.Play) }
      FilledIconButton(onNext, Modifier.semantics { contentDescription="Next track" }, colors=colors) { Glyph(Symbol.Next) }
   }
   val panel: @Composable () -> Unit = {
   Column(Modifier.fillMaxWidth().heightIn(min=deck.coerceAtLeast(0.dp)).then(controls)
    .padding(horizontal=if (wide || layout == PlayerTheme.Vinyl) 16.dp else 28.dp).padding(bottom=8.dp),verticalArrangement=Arrangement.SpaceBetween) {
    val source=signal.source
    val format=if(source!=null && source.sampleRate>0) buildList {
     add(source.mimeType?.substringAfter('/')?.uppercase() ?: "Audio");source.bitsPerSample?.let {add("$it-bit")};add(rateLabel(source.sampleRate) + if (source.sampleRate % 1000 == 0) ".0 kHz" else " kHz")
     track?.bitrate?.let {add("$it kbps")};add(when(source.channels) {1->"Mono";2->"Stereo";else->"${source.channels}ch"})
    }.joinToString(" · ") else track?.formatLabel() ?: "Format unavailable"
    val specs: @Composable () -> Unit = {
    if(showTechnicalSpecs) Text(format,Modifier.align(Alignment.CenterHorizontally)
     .clip(CircleShape).background(palette.container).clickable { section=2 }.padding(horizontal=12.dp,vertical=5.dp),
     style=MaterialTheme.typography.labelSmall,color=palette.onContainer, textAlign=TextAlign.Center)
    }
     if (widePoster) posterLyrics(Modifier.fillMaxWidth().padding(bottom=16.dp))
     if (!wide && !rail) specs()
    if(showReplayGainInfo) {
     val replayGain=track?.let {listOfNotNull(it.replayGainTrack?.let {gain -> "Track $gain"},it.replayGainAlbum?.let {gain -> "Album $gain"})}.orEmpty()
     if(replayGain.isNotEmpty()) Text("ReplayGain tags · ${replayGain.joinToString(" · ")}",Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    }
    Row(Modifier.fillMaxWidth().padding(end=if (rail) 52.dp else 0.dp).padding(vertical=if (wide) 0.dp else 6.dp), verticalAlignment=Alignment.CenterVertically) {
     AnimatedContent(p.title to p.artist, Modifier.weight(1f).padding(end=8.dp), transitionSpec = {
      if (reducedMotion) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
      else if (poster) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
      else (fadeIn(tween(190, 30)) + slideInVertically(tween(220)) { it / 7 }) togetherWith
       (fadeOut(tween(110)) + slideOutVertically(tween(130)) { -it / 10 })
     }, label="player credits") { (title, artist) ->
      Column {
        val reveal = if (poster && !reducedMotion) rememberPosterReveal() else null
        Text(title, Modifier.posterLine(reveal, false).basicMarquee(), style=if (poster) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold, fontSize=if (poster) 30.sp else if (wideVinyl) 22.sp else 20.sp, maxLines=1, color=white)
        Text(artist, Modifier.posterLine(reveal, true).basicMarquee(initialDelayMillis=2400), style=MaterialTheme.typography.titleMedium,
        fontSize=if (layout == PlayerTheme.Vinyl) 14.sp else 18.sp, fontWeight=FontWeight.Medium, maxLines=1, color=muted)
      }
     }
     if (!wide && !rail) { favorite(); more() }
    }
     Column(Modifier.padding(end = if (curved && rail) 54.dp else 0.dp)) {
     if (rail || wide) Text("Playing from ${p.album.ifBlank { if (p.currentId?.startsWith("ytm:") == true) "YouTube Music" else if (p.currentId?.startsWith("qobuz:") == true) "Qobuz" else if (p.currentId?.startsWith("addon:") == true) "Addon" else "Local collection" }}", Modifier.padding(end=if (rail) 52.dp else 0.dp), style=MaterialTheme.typography.labelSmall, maxLines=1, color=muted)
      if(!curved && (lines.isNotEmpty() || (rail && layout == PlayerTheme.Vinyl))) {
       Row(Modifier.fillMaxWidth().padding(end=if (rail) 52.dp else 0.dp).clickable { section=1 }
        .padding(vertical=if (wide) 6.dp else 10.dp), verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("\u266a", color=muted, style=MaterialTheme.typography.bodyMedium)
        PlayerLyricPreview(lines.getOrNull(active)?.text?.takeIf { it.isNotBlank() } ?: "Lyrics", muted, Modifier.weight(1f))
        Text("\u203a", color=muted, style=MaterialTheme.typography.bodyMedium)
       }
      }
      if (wide && !widePoster) {
       Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceEvenly) {
       transport()
       favorite(); more(); rotateButton()
      }
     }
     if (layout == PlayerTheme.Vinyl && (rail || wide)) {
      Text(format, Modifier.fillMaxWidth().clickable { section=2 }.padding(horizontal=if (rail) 48.dp else 0.dp), color=muted, style=MaterialTheme.typography.labelSmall, maxLines=1, overflow=TextOverflow.Ellipsis, textAlign=TextAlign.Center)
     } else if (wide || rail) specs()
     val badge: @Composable () -> Unit = {
      TextButton({section=2}, colors=ButtonDefaults.textButtonColors(contentColor=white)) {
       Glyph(Symbol.Wave,Modifier.size(16.dp))
       Spacer(Modifier.width(5.dp))
       Text(if(hiRes) "Hi-Res Lossless" else "Signal Path",
        style=MaterialTheme.typography.labelMedium,color=white)
      }
     }
     if (wideVinyl) {
      Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(16.dp)) {
       Box(Modifier.weight(1f)) { PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek, tint=white, compact=true) }
       Box(Modifier.weight(1f)) { HardwareVolume(compact=true) }
      }
     } else if (curved) Box(Modifier.fillMaxWidth(), contentAlignment=Alignment.Center) { badge() }
     else PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek, tint=white, badge=badge)
    }
    if (!wide && !rail) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
     IconButton(onPrevious,Modifier.size(58.dp).semantics {contentDescription="Previous track"}) {Glyph(Symbol.Previous,Modifier.size(41.dp))}
     IconButton(onToggle,Modifier.size(80.dp).semantics {contentDescription=if(p.playing) "Pause playback" else "Start playback"}) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(62.dp))}
     IconButton(onNext,Modifier.size(58.dp).semantics {contentDescription="Next track"}) {Glyph(Symbol.Next,Modifier.size(41.dp))}
    }
     if (layout != PlayerTheme.Vinyl) Box(Modifier.padding(end = if (curved && rail) 54.dp else 0.dp)) { HardwareVolume(compact=widePoster) }
    Row(Modifier.fillMaxWidth().padding(top=if (wide) 0.dp else 4.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
     SymbolButton(Symbol.Lyrics,"Synchronized lyrics",{section=1})
     SymbolButton(Symbol.Route,"Output route and signal path",{section=2})
     SymbolButton(Symbol.Queue,"Up Next queue",{section=3})
    }
    if (!wide && layout == PlayerTheme.Vinyl) Text(signal.outputName(),Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    else if (!wide) Text(signal.outputName()+" · "+signal.fidelityLabel(),Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted,textAlign=TextAlign.Center)
    if(p.buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
    p.error?.let {Text(it,color=Color(0xFFFFA4A4))}
   }
   }
   val sideButtons: @Composable () -> Unit = {
    Box(Modifier.background(white.copy(.13f), CircleShape)) { rotateButton() }
    more(); favorite(); transport()
   }
   // Blurred moving-video background for every layout, unless the video
   // is shown sharp inside the artwork box instead (Default/Poster).
   if (videoSource != null && !heroVideo && videoPlayer != null) {
    Box(Modifier.fillMaxSize()) {
     TrackVideoSurface(
      videoPlayer,
      Modifier.fillMaxSize().then(if (android.os.Build.VERSION.SDK_INT >= 31) Modifier.blur(22.dp) else Modifier.graphicsLayer { alpha = .55f }),
     )
     Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .42f)))
    }
   }
   if (wide) {
    Row(Modifier.fillMaxSize()) {
     cover()
      Column(Modifier.weight(1f).fillMaxHeight().then(if (layout == PlayerTheme.Vinyl) Modifier.topChromeInsets().padding(top=52.dp) else Modifier.topChromeInsets()).verticalScroll(scroll), verticalArrangement=Arrangement.Center) { panel() }
      if (widePoster) Column(Modifier.fillMaxHeight().padding(end=12.dp).topChromeInsets().then(controls).verticalScroll(rememberScrollState()),
       verticalArrangement=Arrangement.Center, horizontalAlignment=Alignment.CenterHorizontally) { sideButtons() }
    }
   } else {
    if (poster && !curved) Box(Modifier.matchParentSize().then(if (reducedMotion) Modifier else Modifier.dockedCover(motion, null)).semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }) {
     PlayerCover(bitmap, Modifier.matchParentSize())
     Box(Modifier.matchParentSize().background(Brush.verticalGradient(.1f to Color.Black.copy(.24f), .28f to Color.Transparent, .48f to Color.Black.copy(.79f), 1f to Color.Black.copy(.94f))))
    }
    Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
     Column { cover(); panel() }
     if (rail) Column(Modifier.align(Alignment.TopEnd).padding(top = if (curved) hero - 128.dp else hero - 192.dp, end = 12.dp).then(controls),
      horizontalAlignment = Alignment.CenterHorizontally) {
       sideButtons()
     }
    }
   }
    Column(Modifier.width(if (wide && layout == PlayerTheme.Vinyl) maxWidth - pane else pane).align(if (wide && layout == PlayerTheme.Vinyl) Alignment.TopEnd else Alignment.TopStart).then(controls)
      .then(if (layout == PlayerTheme.Vinyl || wideDefault) Modifier else Modifier.background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.55f),Color.Transparent))))
     .topChromeInsets().then(dragHandle),horizontalAlignment=Alignment.CenterHorizontally) {
     Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(white.copy(alpha=.45f)).clickable(onClick=dismiss))
     Row(Modifier.fillMaxWidth().padding(end = if (rail && layout == PlayerTheme.Vinyl) 54.dp else 0.dp).padding(horizontal=if (wide) 8.dp else 16.dp,vertical=if (wide) 0.dp else 6.dp),verticalAlignment=Alignment.CenterVertically) {
      SymbolButton(Symbol.Down,"Close Now Playing",dismiss)
      if (rail || layout == PlayerTheme.Vinyl) Spacer(Modifier.weight(1f))
      else if (wide) Text(signal.outputName(), color=muted, style=MaterialTheme.typography.labelSmall, maxLines=1, overflow=TextOverflow.Ellipsis, modifier=Modifier.weight(1f)) else Text("Playing from ${p.album.ifBlank { if (p.currentId?.startsWith("ytm:") == true) "YouTube Music" else if (p.currentId?.startsWith("qobuz:") == true) "Qobuz" else if (p.currentId?.startsWith("addon:") == true) "Addon" else "Local collection" }}",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center,color=white)
      if (hiRes) HiResMark()
      if (!wide && !rail) rotateButton()
      SymbolButton(Symbol.Album,"Now Playing style",{ styles=true })
     }
    }
   }
  }
  }
 }
 if(styles) PlayerThemeSheet(theme, bitmap, p.title, p.artist, { styles=false }) { styles=false; onTheme(it) }
 if(section==2) SignalPathSheet(signal,backend,onBackend,track?.bitrate) { section=0 }
}

/** Blurred-background video surface: a TextureView so Compose blur applies to the frames. */
@Composable private fun TrackVideoSurface(player: ExoPlayer, modifier: Modifier = Modifier) {
 var attached by remember { mutableStateOf<android.view.TextureView?>(null) }
 DisposableEffect(player) {
  onDispose {
   attached?.let { player.clearVideoTextureView(it) }
   attached = null
  }
 }
 AndroidView(
  factory = { ctx ->
   android.view.TextureView(ctx).also { tv ->
    tv.surfaceTextureListener = object : android.view.TextureView.SurfaceTextureListener {
     override fun onSurfaceTextureAvailable(st: android.graphics.SurfaceTexture, w: Int, h: Int) {
      player.setVideoTextureView(tv); attached = tv
     }
     override fun onSurfaceTextureSizeChanged(st: android.graphics.SurfaceTexture, w: Int, h: Int) {}
     override fun onSurfaceTextureDestroyed(st: android.graphics.SurfaceTexture): Boolean {
      if (attached === tv) { player.clearVideoTextureView(tv); attached = null }
      return true
     }
     override fun onSurfaceTextureUpdated(st: android.graphics.SurfaceTexture) {}
    }
   }
  },
  modifier = modifier,
 )
}

/** A muted track-video surface for the artwork box (sharp, aspect-correct). */
private fun AndroidPlayerView(context: Context, player: ExoPlayer): PlayerView =
 PlayerView(context).apply {
  this.player = player
  useController = false
  resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
  setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
 }

/** Video/Thumbnail switch shown on the artwork in Default and Poster layouts. */
@Composable private fun VideoModePill(videoMode: Boolean, onToggle: () -> Unit) {
 Surface(
  onClick = onToggle,
  shape = RoundedCornerShape(50),
  color = Color.Black.copy(alpha = .5f),
  modifier = Modifier.semantics {
   contentDescription = if (videoMode) "Video on. Tap to show thumbnail" else "Thumbnail on. Tap to show video"
  },
 ) {
  Text(
   if (videoMode) "Video" else "Thumbnail",
   Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
   style = MaterialTheme.typography.labelSmall,
   color = Color.White,
  )
 }
}

// Fade the sharp image into the sampled cover, then the sampled cover into the player backdrop.
private fun Modifier.featherArtwork(outer: Boolean) = drawWithCache {
 val edge = if (outer) .06f else .14f
 val horizontal = Brush.horizontalGradient(0f to Color.Black, edge to Color.Transparent,
  (if (outer) .78f else .62f) to Color.Transparent, 1f to Color.Black)
 val vertical = Brush.verticalGradient(0f to Color.Black, edge to Color.Transparent,
  1f-edge to Color.Transparent, 1f to Color.Black)
 onDrawWithContent {
  drawContent()
  drawRect(horizontal, blendMode=BlendMode.DstOut)
  drawRect(vertical, blendMode=BlendMode.DstOut)
 }
}

private val lyricBlurRadius = 2.4.dp

@Composable
private fun PlayerLyricPreview(text: String, color: Color, modifier: Modifier, poster: Boolean = false, reading: String? = null) {
 val reduced = com.sonora.ui.theme.LocalReducedEffects.current
 val current = text to reading
 AnimatedContent(current, modifier.clipToBounds(), transitionSpec = {
  if (reduced) fadeIn(tween(100)) togetherWith fadeOut(tween(80))
  else (fadeIn(tween(180, 40)) + slideInVertically(tween(280, easing=panelEasing)) { it / 3 }) togetherWith
   (fadeOut(tween(140)) + slideOutVertically(tween(180, easing=panelEasing)) { -it / 3 })
 }, label="player lyric") { line ->
  Column(if (reduced || line == current) Modifier else Modifier.blur(lyricBlurRadius),
   verticalArrangement=Arrangement.spacedBy(4.dp)) {
   Text(line.first, color=color, style=if (poster) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.bodyMedium,
    maxLines=if (poster) 2 else 1, overflow=TextOverflow.Ellipsis)
   line.second?.let { Text(it, color=color.copy(alpha=.72f), maxLines=1, overflow=TextOverflow.Ellipsis) }
  }
 }
}

// The hero and mask keep fixed constraints. Only their layer moves with the finger.
private fun Modifier.dockedCover(motion: PlayerSheetMotion, scroll: ScrollState?, masked: Boolean = false) = graphicsLayer {
 val mini = motion.miniCover
 val t = if (mini.isEmpty) 1f else motion.progress
 transformOrigin = TransformOrigin(0f, 0f)
 translationX = mini.left * (1f - t)
 translationY = if (t == 1f) 0f else (8.dp.toPx() + (scroll?.value ?: 0)) * (1f - t)
 scaleX = lerp(mini.width / size.width.coerceAtLeast(1f), 1f, t)
 scaleY = lerp(mini.height / size.height.coerceAtLeast(1f), 1f, t)
 shape = RoundedCornerShape((10f * (1f - t) / minOf(scaleX, scaleY).coerceAtLeast(.001f)).dp)
 clip = true
 if (masked) compositingStrategy = CompositingStrategy.Offscreen
}

private data class QueueRowEntry(val key: String, val track: Track)

@Composable
private fun QueueCanvas(
 p: PlaybackState,track: Track?,queueTracks: List<Track>,liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,
 onSeek: (Long)->Unit,onToggle: ()->Unit,onPrevious: ()->Unit,onNext: ()->Unit,onShuffle: ()->Unit,onRepeat: ()->Unit,
 onQueue: (Int)->Unit,onMoveQueue: (Int,Int)->Unit,autoPlay: Boolean,onAutoPlay: (Boolean)->Unit,
 onLyrics: ()->Unit,onCloseQueue: ()->Unit,white: Color,muted: Color,modifier: Modifier,
 lyrics: List<LyricLine>?,activeLine: Int,lyricOffset: Long,positionMs: () -> Long,outputName: String,
 data: OfflineLyrics,mode:String,onRomaji: ()->Unit,onEdit:(String)->Unit,onProviders: ()->Unit,providersOpen: Boolean,
) {
 val firstUpcoming = remember(p.queue, p.currentId, p.queueIndex) { p.firstUpcoming }
 val upcoming=remember(p.queue,firstUpcoming) { p.queue.drop(firstUpcoming) }
 val baseEntries=remember(upcoming,p.entryKeys,firstUpcoming) {
  val occurrences=mutableMapOf<String,Int>()
  upcoming.mapIndexed { offset,item ->
   val occurrence=occurrences[item.id] ?: 0
   occurrences[item.id]=occurrence+1
   QueueRowEntry(p.entryKeys.getOrNull(firstUpcoming + offset) ?: item.id + ":" + occurrence,item)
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
   kotlinx.coroutines.delay(3_000)
   focused = true
  }
 }
 fun showControls() {
  touched++
  focused=false
  dockVisible=true
 }
 val romanized = if (mode!="Original") data.romanized else emptyMap()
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
 val reduced = com.sonora.ui.theme.LocalReducedEffects.current
 LaunchedEffect(activeLine,following,lyrics,listState,romanized,reduced) {
  if (lyrics == null || !following || activeLine !in lyrics.indices) return@LaunchedEffect
  val gap = lyrics.getOrNull(activeLine + 1)?.let { it.timeMs - lyrics[activeLine].timeMs } ?: 1000L
  if (reduced) listState.scrollToItem(activeLine)
  else stagger.follow(listState, activeLine, (gap * .75).toInt().coerceIn(150, 580))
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
  var lyricsHeight by remember { mutableIntStateOf(0) }
  Column(Modifier.fillMaxSize().then(watchTouches).topChromeInsets().navigationBarsPadding().padding(horizontal=20.dp).padding(bottom=4.dp)
   .onSizeChanged { if (lyrics != null) lyricsHeight = it.height - with(density) { 24.dp.roundToPx() } }) {
  Box(Modifier.fillMaxWidth().height(24.dp).then(modifier).semantics {
   contentDescription = "Drag player down"
  },contentAlignment=Alignment.Center) {
   Box(Modifier.size(36.dp,4.dp).background(white.copy(alpha=.45f),CircleShape))
  }
  val focusTransition = androidx.compose.animation.core.updateTransition(focused, label="lyrics focus")
  focusTransition.AnimatedVisibility(visible = { !it },
   enter=expandVertically(tween(220), expandFrom=Alignment.Top) + fadeIn(tween(160)),
   exit=shrinkVertically(tween(220), shrinkTowards=Alignment.Top) + fadeOut(tween(140)),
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
   // Show the tap immediately while the player reports the new position.
   var tappedLine by remember(p.currentId, lyrics, activeLine) { mutableStateOf<Int?>(null) }
   LaunchedEffect(tappedLine) {
    if (tappedLine != null) {
     kotlinx.coroutines.delay(650)
     tappedLine = null
    }
   }
   val clearLine = tappedLine ?: activeLine
   val blur = remember(density, reduced) {
    val radius = with(density) { lyricBlurRadius.toPx() }
    if (reduced || android.os.Build.VERSION.SDK_INT < 31) null
    else androidx.compose.ui.graphics.BlurEffect(radius, radius, androidx.compose.ui.graphics.TileMode.Decal)
   }
   // During focus changes keep the same measured rows and move their reading anchor.
   val pinned = data.synced && lyricsHeight > 0
   val fullHeight = if (pinned) with(density) { lyricsHeight.toDp() } else maxHeight
   val anchor = if(data.synced) fullHeight * .26f else 24.dp
   val viewport = if (!pinned) Modifier else Modifier.clipToBounds().layout { measurable, constraints ->
    val height = maxOf(lyricsHeight, constraints.maxHeight)
    val child = measurable.measure(constraints.copy(minHeight=height, maxHeight=height))
    layout(child.width, constraints.maxHeight) {
     child.placeRelative(0, -((height - constraints.maxHeight) * .26f).toInt())
    }
   }
   LazyColumn(state=listState, modifier=Modifier.fillMaxSize().then(viewport).nestedScroll(scrollControl),
     contentPadding=PaddingValues(top=anchor,bottom=if(data.synced) fullHeight-anchor else 84.dp),
    verticalArrangement=Arrangement.spacedBy(10.dp)) {
    if (lyrics.isEmpty()) item { Text("No lyrics here. Choose a lyrics provider.",style=MaterialTheme.typography.bodyMedium,color=muted) }
    if(mode!="Original") item { Text("$mode · Suggested readings. Hold a word to edit.",color=muted,style=MaterialTheme.typography.labelSmall) }
     itemsIndexed(lyrics) { index, line ->
     if(mode!="Original" && index==activeLine) {
      val words by produceState(emptyList<String>(),line.text) { value=withContext(Dispatchers.Default) { JapaneseRomajiConverter.tokens(line.text).distinct() } }
      Row(Modifier.horizontalScroll(rememberScrollState())) {
       words.forEach { word -> Text(word, Modifier.combinedClickable(onClick={onEdit(word)},onLongClick={onEdit(word)}).padding(10.dp),color=muted) }
      }
     }
      SyncedLine(line, lyrics.getOrNull(index+1)?.timeMs, romanized[index], data.synced, index==activeLine,
       index==clearLine, blur, { positionMs()+lyricOffset }, { stagger.lagOf(index) }) {
       tappedLine = index.takeUnless { it == activeLine }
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
      contentDescription="Japanese reading mode"
      stateDescription=mode
     }) { Text("\u6587A",color=Color.White.copy(alpha=if(mode!="Original") 1f else .72f),fontWeight=FontWeight.Bold) }
    }
   }
  } else if(upcoming.isEmpty()) {
   Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {Text("Your queue is empty.",style=MaterialTheme.typography.bodyMedium,color=muted)}
  } else LazyColumn(state=listState,modifier=Modifier.weight(1f).fillMaxWidth().nestedScroll(scrollControl).fadeEdges(),contentPadding=PaddingValues(vertical=12.dp)) {
   itemsIndexed(queueEntries,key={_,entry -> entry.key}) {index,entry ->
    val item=entry.track
    val localTrack=localTracks[item.id] ?: item
    val held=heldKey==entry.key
    val lift = animateFloatAsState(if (held) 1f else 0f, tween(if (held) 80 else 160), label="queue lift")
    Row(
     Modifier.fillMaxWidth().heightIn(min=60.dp)
      .animateItem(fadeInSpec=null,fadeOutSpec=null,placementSpec=if(held) null else spring(.84f, 460f))
      .graphicsLayer {translationY=if(held) listState.layoutInfo.visibleItemsInfo.firstOrNull {it.key==entry.key}?.let {heldCenter-it.offset-it.size/2f} ?: 0f else 0f
       scaleX=1f + .016f * lift.value;scaleY=scaleX;shadowElevation=8.dp.toPx()*lift.value}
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
   enter = expandVertically(if (lyrics == null) spring(.92f, 520f) else tween(220), expandFrom = Alignment.Top) + fadeIn(tween(150)),
   exit = shrinkVertically(if (lyrics == null) spring(1f, 820f) else tween(220), shrinkTowards = Alignment.Top) + fadeOut(tween(160)),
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
      val shuffleTint by androidx.compose.animation.animateColorAsState(if(p.shuffle) MaterialTheme.colorScheme.primary else white, tween(160), label="shuffle")
      val repeatTint by androidx.compose.animation.animateColorAsState(if(p.repeatMode>0) MaterialTheme.colorScheme.primary else white, tween(160), label="repeat")
      CompositionLocalProvider(LocalContentColor provides shuffleTint) {SymbolButton(Symbol.Shuffle,"Toggle shuffle",onShuffle)}
      CompositionLocalProvider(LocalContentColor provides repeatTint) {
       Box {
        SymbolButton(Symbol.Repeat,"Repeat mode "+p.repeatMode,onRepeat)
        if (p.repeatMode == 1) Text("1", Modifier.align(Alignment.Center), fontSize=9.sp)
       }
      }
      TextButton({onAutoPlay(!autoPlay)},Modifier.semantics{contentDescription=if(autoPlay) "Autoplay on. Tap to turn off" else "Turn autoplay on"}) {
       Text("∞",style=MaterialTheme.typography.titleLarge.copy(fontWeight=FontWeight.Bold,fontSize=22.sp),color=if(autoPlay) MaterialTheme.colorScheme.primary else white)
      }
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
  val top = androidx.compose.ui.geometry.Size(size.width, size.height * .035f)
  val bottom = androidx.compose.ui.geometry.Size(size.width, size.height * .04f)
  val start = Offset(0f, size.height - bottom.height)
  val fadeIn = Brush.verticalGradient(listOf(Color.Transparent, Color.Black))
  val fadeOut = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY=start.y, endY=size.height)
  onDrawWithContent {
   drawContent()
   drawRect(fadeIn, size=top, blendMode=BlendMode.DstIn)
   drawRect(fadeOut, topLeft=start, size=bottom, blendMode=BlendMode.DstIn)
  }
}
