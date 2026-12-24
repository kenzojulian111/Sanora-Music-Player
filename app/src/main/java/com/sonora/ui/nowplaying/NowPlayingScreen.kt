package com.sonora.ui.nowplaying

import android.content.Context
import androidx.compose.ui.draw.blur
import com.sonora.player.PlayerTheme
import com.sonora.player.OfflineShuffleMode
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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.MotionTokens
import com.sonora.ui.theme.LocalPersistentLyricsControls
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.zIndex
import com.sonora.core.audio.*
import com.sonora.data.*
import com.sonora.playback.PlaybackRuntime
import com.sonora.playback.PlaybackState
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import kotlinx.coroutines.withContext

private data class LyricsRequest(val source: LyricsSource?, val title: String, val refresh: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun NowPlayingScreen(p: PlaybackState,track: Track?,signal: AudioSignalPathDiagnostics,backend: OutputBackend,
 liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,motion: PlayerSheetMotion,onToggle: ()->Unit,onSeek: (Long)->Unit,
 onNext: ()->Unit,onPrevious: ()->Unit,onRepeat: ()->Unit,onShuffle: ()->Unit,onBackend: (OutputBackend)->Unit,onQueue: (Int)->Unit,queueTracks: List<Track>,
 onMoveQueue: (Int,Int)->Unit = {_,_->},autoPlay: Boolean = false,onAutoPlay: (Boolean)->Unit = {},
 dynamicArtworkTint: Boolean = true,showTechnicalSpecs: Boolean = true,showReplayGainInfo: Boolean = false, thumbnail: android.graphics.Bitmap? = null,
 positionMs: () -> Long = { p.positionMs },
 theme: PlayerTheme = PlayerTheme.Default, onTheme: (PlayerTheme) -> Unit = {},
 offlineShuffleMode: OfflineShuffleMode = OfflineShuffleMode.RANDOM,
) {
 val host = androidx.activity.compose.LocalActivity.current
 val context = LocalContext.current.applicationContext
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
 var moreActions by remember(p.currentId) { mutableStateOf(false) }
 var videoAvailable by remember(track?.id) { mutableStateOf<Boolean?>(null) }
 var videoReturnTheme by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(PlayerTheme.Vinyl) }
 val currentPlayback by rememberUpdatedState(p)
 val currentOnSeek by rememberUpdatedState(onSeek)
 val currentOnToggle by rememberUpdatedState(onToggle)
 val currentOnNext by rememberUpdatedState(onNext)
 val currentOnPrevious by rememberUpdatedState(onPrevious)
 val currentOnTheme by rememberUpdatedState(onTheme)
 val currentPosition by rememberUpdatedState(positionMs)
 LaunchedEffect(styles, track?.id) {
  if (!styles) return@LaunchedEffect
  videoAvailable = null
  val id = track?.uri?.takeIf { it.startsWith("ytm://") }?.let { android.net.Uri.parse(it).lastPathSegment }
  videoAvailable = if (id != null) {
   try {
    withContext(Dispatchers.IO) { com.sonora.ytm.YtmStreamResolver.extract(context, id)?.videoUrl != null }
   } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
   catch (_: Exception) { false }
  } else !track?.videoUri.isNullOrBlank()
 }
 fun selectPlayerTheme(next: PlayerTheme) {
  if (next == PlayerTheme.Video && theme != next) videoReturnTheme = theme
  onTheme(next)
 }

 // Own playback outside AnimatedContent: its outgoing layout can outlive a mode switch.
 var video by remember(p.currentId) { mutableStateOf<VideoSession?>(null) }
 if (theme == PlayerTheme.Video) {
  val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
  val trackId = p.currentId
  var resumeVideo by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(p.playing) }
  var savedPosition by androidx.compose.runtime.saveable.rememberSaveable(trackId) {
   mutableLongStateOf(positionMs().coerceAtLeast(0L))
  }
  DisposableEffect(lifecycle, trackId) {
   fun start() {
    if (video != null || currentPlayback.currentId != trackId) return
    if (currentPlayback.playing) {
     savedPosition = currentPosition().coerceAtLeast(0L)
     resumeVideo = true
     currentOnToggle()
    }
    video = VideoSession(context, savedPosition, resumeVideo, { currentOnNext() }, { currentOnPrevious() })
   }
   fun release() {
    val session = video ?: return
    video = null
    savedPosition = session.position()
    resumeVideo = session.player.playWhenReady
    session.release()
   }
   val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
    when (event) {
     androidx.lifecycle.Lifecycle.Event.ON_RESUME -> start()
     androidx.lifecycle.Lifecycle.Event.ON_PAUSE, androidx.lifecycle.Lifecycle.Event.ON_STOP,
     androidx.lifecycle.Lifecycle.Event.ON_DESTROY -> release()
     else -> Unit
    }
   }
   lifecycle.addObserver(observer)
   onDispose {
    lifecycle.removeObserver(observer)
    val handOff = video != null && trackId != null && currentPlayback.currentId == trackId &&
     lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    release()
    // A background pause or a change of song must not restart/seek the core player.
    if (handOff) {
     if (savedPosition != currentPosition()) currentOnSeek(savedPosition)
     if (resumeVideo && !currentPlayback.playing) currentOnToggle()
    }
   }
  }
  val session = video
  if (session != null) LaunchedEffect(session, session.retry) {
   val source = try {
    withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeoutOrNull(25_000L) { videoSource(context, track) } }
   } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
   catch (_: Exception) { null }
   if (video !== session || session.player.isReleased) return@LaunchedEffect
   if (source == null) {
    currentOnTheme(videoReturnTheme)
    android.widget.Toast.makeText(context, "No music video available", android.widget.Toast.LENGTH_SHORT).show()
   } else {
    session.player.setMediaSource(source, session.position())
    session.player.prepare()
   }
  }
 }
 val bitmap = key(p.currentId) { rememberCoverBitmap(track) } ?: thumbnail
 val artwork by produceState(PlayerArtwork(), bitmap, dynamicArtworkTint) {
  value = if (dynamicArtworkTint && bitmap != null) withContext(Dispatchers.Default) {
   PlayerArtwork.from(bitmap)
  } else PlayerArtwork()
 }
 val palette = artwork.palette
 var section by androidx.compose.runtime.saveable.rememberSaveable {mutableIntStateOf(0)}
 var innerListAtTop by remember { mutableStateOf(false) }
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
   confirmButton={TextButton({save(false)}, enabled=kana.isNotBlank() && kana.all {it in 'ぁ'..'ん'||it in 'ァ'..'ン'||it=='ー'||it.code in 0x4E00..0x9FFF}) { Text("Save") }},
   dismissButton={TextButton({if(entry.kana.isEmpty()) editing=null else save(true)}) { Text(if(entry.kana.isEmpty()) "Cancel" else "Reset") }})
 }
 var providers by remember(p.currentId) { mutableStateOf(false) }
 val defaultTitle = remember(track?.title, track?.artist, track?.albumArtist, track?.album) { track?.lyricsSearchTitle().orEmpty() }
 val titleKey = "searchTitle:" + track?.id
 var savedTitle by remember(titleKey, defaultTitle) { mutableStateOf(prefs.getString(titleKey, null) ?: defaultTitle) }
 var request by remember(p.currentId) { mutableStateOf<LyricsRequest?>(null) }
 var failed by remember(p.currentId) { mutableStateOf<LyricsRequest?>(null) }
 var lyrics by remember(p.currentId) { mutableStateOf(OfflineLyrics()) }
 var stored by remember(p.currentId) { mutableStateOf(emptySet<String>()) }
 LaunchedEffect(track?.id, track?.lyrics, defaultTitle, request, mode, revision) {
  if (track == null) return@LaunchedEffect
  val pending = request
  val saved = prefs.getString(track.id, null)
  val savedSource = LyricsSource.entries.find { it.id == saved }
  val lookup = LyricsLookup(pending?.title ?: savedTitle, track.durationMs)
  try {
   stored = db.cachedProviderIds(track.id).toSet()
   val loaded = when {
    pending?.source != null -> db.loadLyrics(track, pending.source, true, mode=="Romaji", pending.refresh, mode=="Furigana", lookup)
    pending == null && savedSource != null && savedSource.id in stored ->
     db.loadLyrics(track, savedSource, false, mode=="Romaji", false, mode=="Furigana", lookup)
    else -> db.loadLyricsAuto(track, mode=="Romaji", mode=="Furigana", refresh=pending != null, lookup=lookup)
   }
   if (loaded.lines.isEmpty()) error("No lyrics")
   stored = db.cachedProviderIds(track.id).toSet()
   if (pending != null || savedSource != loaded.source) {
    prefs.edit {
     putString(track.id, loaded.source.id)
     if (pending != null && loaded.source in autoLyricsOrder) {
      savedTitle = pending.title
      if (savedTitle == defaultTitle) remove(titleKey) else putString(titleKey, savedTitle)
     }
    }
   }
   lyrics = loaded
   if (pending != null) providers = false
  } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
  catch (_: Exception) {
   if (pending != null) failed = pending
   else if (lyrics.lines.isEmpty()) {
    lyrics = withContext(Dispatchers.Default) { OfflineLyrics(lines = lyricLines(track.lyrics.orEmpty())) }
   }
  }
  request = null
 }
 val timingKey = lyrics.source.id + ":" + track?.id
 val originMs = track?.lyricOrigin(lyrics.source) ?: 0L
 val spanMs = remember(lyrics.lines, originMs) { lyricSpanMs(lyrics.lines, originMs) }
 var timing by remember(timingKey) { mutableStateOf(LyricsTiming.read(prefs, timingKey)) }
 var showTiming by remember(timingKey) { mutableStateOf(false) }
 val trackMenu: @Composable () -> Unit = {
  DropdownMenu(expanded=moreActions, onDismissRequest={ moreActions=false }, containerColor=Color(0xF018181D)) {
   DropdownMenuItem(text={ Text("Player style") }, onClick={ moreActions=false; styles=true }, leadingIcon={ Glyph(Symbol.Palette) })
   DropdownMenuItem(text={ Text("Lyrics timing") }, enabled=lyrics.synced && track != null,
    onClick={ moreActions=false; showTiming=true }, leadingIcon={ Glyph(Symbol.History) })
   DropdownMenuItem(text={ Text("Add to playlist") }, onClick={ moreActions=false; onMore() }, leadingIcon={ Glyph(Symbol.Plus) })
   if (track?.uri?.startsWith("ytm://") == true) DropdownMenuItem(text={ Text("Download for offline") }, onClick={
    moreActions=false; com.sonora.data.YtmDownloadWorker.enqueue(context, track)
    android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
   }, leadingIcon={ Glyph(Symbol.Download) })
  }
 }
 if (showTiming) ModalBottomSheet(onDismissRequest={ showTiming=false },
  sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true), containerColor=Color(0xF016161A), contentColor=Color.White) {
  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp)) {
   LyricsTimingControls(timing, spanMs) {
    timing = it
    it.save(prefs, timingKey)
   }
  }
 }
 if (providers) ModalBottomSheet(onDismissRequest={ providers=false;request=null },
  sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=Color.Transparent,contentColor=Color.White,dragHandle=null) {
  Column(Modifier.fillMaxWidth().liquidGlass(RoundedCornerShape(topStart=28.dp,topEnd=28.dp),Color(0xF016161A))
   .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal=22.dp,vertical=12.dp)) {
   Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom=18.dp).size(36.dp,4.dp).background(Color.White.copy(alpha=.45f),CircleShape))
   Text("Lyrics provider", style=MaterialTheme.typography.headlineSmall, color=Color.White)
   var title by remember(savedTitle) { mutableStateOf(savedTitle) }
   val query = title.trim()
   val busy = request != null
   val canSearch = !busy && track != null && query.isNotEmpty()
   fun search(source: LyricsSource?, refresh: Boolean) {
    failed = null
    request = LyricsRequest(source, query, refresh)
   }
   OutlinedTextField(title, { title=it.take(256); failed=null },
    modifier=Modifier.fillMaxWidth().padding(top=12.dp), singleLine=true, enabled=!busy,
    label={ Text("Song title") }, shape=RoundedCornerShape(16.dp))
   Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
    .clickable(enabled=canSearch) { search(null, true) }
    .heightIn(min=64.dp).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
    Glyph(Symbol.Search)
    Column(Modifier.weight(1f).padding(start=12.dp)) {
     Text("Search by title",style=MaterialTheme.typography.titleMedium,color=Color.White)
     Text(when {
      busy && request?.source == null -> "Searching providersΓÇª"
      failed != null && failed?.source == null -> "No lyrics found. Edit the title and try again."
      else -> "Search online again, even if lyrics are saved."
     },style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
    }
    if (busy && request?.source == null) CircularProgressIndicator(Modifier.size(20.dp),color=Color.White,strokeWidth=2.dp)
   }
   LyricsSource.entries.forEach { source ->
    val selected = lyrics.source == source && lyrics.lines.isNotEmpty()
    val searchesTitle = source in autoLyricsOrder
    val changed = searchesTitle && query != savedTitle
    val available = when (source) {
     LyricsSource.Unison -> source.id in stored
     LyricsSource.Local -> !track?.lyrics.isNullOrBlank()
     LyricsSource.YouTubeMusic, LyricsSource.YouTubeTranscript ->
      track?.id?.startsWith("ytm:") == true || track?.uri?.startsWith("ytm://") == true
     else -> true
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
     .background(if(selected) Color.White.copy(alpha=.1f) else Color.Transparent)
     .selectable(selected, enabled=!busy && track!=null && available && (!searchesTitle || canSearch), role=Role.RadioButton) {
      search(source, changed)
     }.heightIn(min=64.dp).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
     RadioButton(selected,onClick=null,colors=RadioButtonDefaults.colors(selectedColor=Color.White,unselectedColor=Color.White.copy(alpha=.55f)))
     Column(Modifier.weight(1f).padding(start=12.dp)) {
      Text(source.label,style=MaterialTheme.typography.titleMedium,color=Color.White)
      Text(when {
       request?.source==source -> "Loading lyrics..."
       failed?.source==source && source.id in stored -> "Refresh failed. Saved lyrics available."
       failed?.source==source -> "Could not load lyrics. Tap to retry."
       changed && query.isNotEmpty() -> "Search this title"
       source == LyricsSource.Unison && !available -> "Requires an artist · Saved lyrics only"
       selected -> when {
        lyrics.hasTrueWordSync -> "Current provider · Word sync"
        lyrics.synced -> "Current provider · Line sync"
        else -> "Current provider · Plain text"
       }
       !available -> "Lyrics not found"
       source.id in stored || source==LyricsSource.Local -> "Lyrics found · Tap to use"
       else -> "Tap to fetch"
      },style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
     }
     if (request?.source == source) CircularProgressIndicator(Modifier.size(20.dp),color=Color.White,strokeWidth=2.dp)
     else if (source != LyricsSource.Local && source != LyricsSource.Unison && source.id in stored) {
      SymbolButton(Symbol.Refresh, "Fetch fresh lyrics from " + source.label, {
       search(source, true)
      }, enabled = !busy && (!searchesTitle || canSearch))
     }
    }
   }
  }
 }
 val lines = remember(lyrics.lines, timing, originMs, spanMs) {
  timing.applyTo(lyrics.lines, originMs, spanMs)
 }
 val active by remember(lines, lyrics.synced, positionMs) {
  derivedStateOf(structuralEqualityPolicy()) { if (lyrics.synced) LrcParser.activeIndex(lines, positionMs()) else -1 }
 }
 val white=Color(0xFFF9F8FC);val muted=white.copy(alpha=if (theme == PlayerTheme.Vinyl || theme == PlayerTheme.Cassette) .84f else .65f)
 val reducedMotion = com.sonora.ui.theme.LocalReducedEffects.current
 val reducedLyricsMotion = LocalPersistentLyricsControls.current
 val dismiss = motion::close
 androidx.activity.compose.BackHandler { if(section != 0) section=0 else dismiss() }
 // The header can collapse the player even when synced lyrics are mid-song.
 // Leave gestures in the scrolling area to the list and its nested scroll connection.
 val dragHandle = Modifier.playerSheetGestures(motion) { true }
 val sheetScrollConnection = remember(motion) {
  object : NestedScrollConnection {
   override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    if ((section != 0 && !innerListAtTop) || source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
    return Offset(0f, motion.dragPlayer(available.y))
   }

   override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
    if (!motion.dragging || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
    return Offset(0f, motion.dragPlayer(available.y))
   }

   override suspend fun onPreFling(available: Velocity): Velocity {
    if (!motion.dragging) return Velocity.Zero
    motion.release(available.y)
    return Velocity(0f, available.y)
   }
  }
 }
 CompositionLocalProvider(LocalContentColor provides white) {
 Box(Modifier.fillMaxSize().nestedScroll(sheetScrollConnection)
  .playerSheetGestures(motion)
  .onSizeChanged { motion.height = it.height.coerceAtLeast(1).toFloat() }.graphicsLayer {
  val progress = motion.progress
  translationY = (1f - progress) * motion.travel
  alpha = playerFade(progress, 0f, if (reducedMotion || section != 0 || theme == PlayerTheme.Video) .25f else .08f)
  shape=RoundedCornerShape(28.dp * (1f - progress))
  clip=true
 }) {
  PlayerBackdrop(artwork, Modifier.fillMaxSize().graphicsLayer { alpha = (motion.progress * 1.65f).coerceAtMost(1f) },
   drift = if (theme != PlayerTheme.Default || section != 0 || styles) null else {
    { kotlin.math.sin(positionMs() * Math.PI / 16000.0).toFloat() * motion.progress }
   })
   AnimatedContent(
    targetState=(if(section==2 || section==4) 0 else section) to theme,
    modifier = Modifier.graphicsLayer {
     alpha = if (section == 1 || section == 3) ((motion.progress - .12f) / .65f).coerceIn(0f, 1f) else 1f
    },
    transitionSpec={
     val changingLyrics = initialState.first == 1 || targetState.first == 1
     val reduceTransition = if (changingLyrics) reducedLyricsMotion else reducedMotion
     if (reduceTransition) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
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
   if(page==3 || page==1) QueueCanvas(p,track,queueTracks,liked,onFavorite,{ moreActions=true },trackMenu,onSeek,onToggle,onPrevious,onNext,onShuffle,onRepeat,onQueue,onMoveQueue,autoPlay,onAutoPlay,{section=if(page==1) 0 else 1},{section=if(page==3) 0 else 3},white,muted,dragHandle,if(page==1) lines else null,active,positionMs,{ innerListAtTop = it },signal.outputName(),
    lyrics,mode,{ mode=modes[(modes.indexOf(mode)+1)%3]; prefs.edit { putString("readingMode",mode) } },{ token -> track?.id?.let { id -> editorScope.launch { val entries=db.readings(id); if(p.currentId==id) editing=entries.find {it.token==token} ?: ReadingOverride(id,token,"") } } },{failed=null;providers=true},providers || styles || moreActions || showTiming || editing != null,offlineShuffleMode)
   else {
   val scroll = rememberScrollState()
   BoxWithConstraints(Modifier.fillMaxSize().playerSheetGestures(motion) { !scroll.canScrollBackward }.navigationBarsPadding()
    .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
   val wide = maxWidth > maxHeight && maxWidth >= 540.dp
   val wideVinyl = wide && (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette)
   val cassette = layout == PlayerTheme.Cassette && !wide
   val poster = layout == PlayerTheme.Poster
   val rail = layout != PlayerTheme.Default && maxWidth >= 300.dp
   val widePoster = wide && poster
   val wideDefault = wide && layout == PlayerTheme.Default
   val curved = poster && (rail || wide)
   val pane = if (wide) minOf(maxWidth * (if (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) .52f else .46f), maxWidth - 320.dp) else maxWidth
   val hero = if (wide) maxHeight else if (poster) maxHeight * .49f else if (layout == PlayerTheme.Cassette) maxHeight * .52f else if (layout == PlayerTheme.Vinyl) minOf(maxWidth * 1.28f, maxHeight * .63f) else (maxHeight - 416.dp).coerceIn(220.dp, maxOf(220.dp, maxWidth * 1.16f))
   val availableHeight = maxHeight
   val deck = if (wide) 0.dp else maxHeight - hero
   val side = maxOf(hero, pane)
   val widthFraction = pane / side
   val heightFraction = hero / side
    val controls = Modifier.graphicsLayer {
     alpha = if (reducedMotion) 1f else playerFade(motion.progress, .28f, .94f)
     translationY = (1f - alpha) * 12.dp.toPx()
    }
    val density = LocalDensity.current
    val leftY = with(density) { availableHeight.toPx() } * if (wide) .86f else .47f
    val rightY = with(density) { availableHeight.toPx() } * if (wide) .72f else .39f
    val wPx = with(density) { pane.toPx() }
    val artSeamPath = remember(wPx, leftY, rightY) {
     val rise = leftY - rightY
     androidx.compose.ui.graphics.Path().apply {
      moveTo(0f, leftY)
      cubicTo(wPx * .35f, leftY - rise * .04f, wPx * .72f, leftY - rise * .22f, wPx, rightY)
     }
    }
    val playingFrom = "Playing from " + p.album.ifBlank {
    if (p.currentId?.startsWith("ytm:") == true) "YouTube Music"
    else if (p.currentId?.startsWith("qobuz:") == true) "Qobuz"
    else if (p.currentId?.startsWith("addon:") == true) "Addon"
    else "Local collection"
   }
   val posterLyrics: @Composable (Modifier) -> Unit = { modifier ->
    val index = active.coerceAtLeast(0)
    Column(modifier.clickable { section=1 }, verticalArrangement=Arrangement.spacedBy(2.dp)) {
     lines.getOrNull(index - 1)?.text?.takeIf { it.isNotBlank() }?.let {
      Text(it, color=white.copy(.68f), fontSize=12.sp, fontWeight=FontWeight.Medium,
       lineHeight=16.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
     }
     Text(lines.getOrNull(index)?.text?.takeIf { it.isNotBlank() } ?: p.album.ifBlank { "Lyrics" },
      color=palette.onContainer, fontSize=20.sp, fontWeight=FontWeight.Bold, lineHeight=24.sp,
      maxLines=3, overflow=TextOverflow.Ellipsis)
     if (mode != "Original") lyrics.romanized[index]?.takeIf { it.isNotBlank() }?.let {
      Text(it, color=white.copy(.68f), fontSize=11.sp, lineHeight=14.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
     }
     lines.getOrNull(index + 1)?.text?.takeIf { it.isNotBlank() }?.let {
      Text(it, color=white.copy(.58f), fontSize=14.sp, fontWeight=FontWeight.Medium,
       lineHeight=18.sp, maxLines=2, overflow=TextOverflow.Ellipsis)
     }
    }
   }
   val cover: @Composable () -> Unit = {
    // Artwork breath (spec §8.2): full size playing, eased down paused.
    val breathScale by animateFloatAsState(if (reducedMotion || p.playing) 1f else .89f,
     com.sonora.ui.theme.SonoraMotion.springFluid<Float>(), label = "artwork breath")
    // Hi-Res badge follows the same rule as the library cards, with live
    // source diagnostics as fallback for streamed tracks whose local Track
    // row has no sample rate / bit depth recorded.
    val hiResNow = track?.let {
      com.sonora.ui.isHiResFlac(it.mimeType, it.bitDepth, it.sampleRate)
    } == true || signal.source?.let {
      com.sonora.ui.isHiResFlac(it.mimeType, it.bitsPerSample, it.sampleRate)
    } == true
    if (curved) Box(Modifier.width(pane).height(hero)) {
     val seamClip = remember(artSeamPath) {
      androidx.compose.ui.graphics.Path().apply {
       addPath(artSeamPath)
       lineTo(wPx, 0f)
       lineTo(0f, 0f)
       close()
      }
     }
     val artHeight = with(density) { leftY.toDp() } + 12.dp
     Box(Modifier.matchParentSize().then(if (reducedMotion) Modifier else Modifier.dockedCover(motion, if (wide) null else scroll))) {
      Spacer(Modifier.matchParentSize().drawWithCache {
       val ribbon = List(10) { step ->
        androidx.compose.ui.graphics.drawscope.Stroke(2f * (step + 1).dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
       }
       onDrawBehind { ribbon.forEach { drawPath(artSeamPath, Color.Black.copy(alpha = .017f), style = it) } }
      })
      PlayerCover(bitmap, Modifier.fillMaxWidth().height(artHeight)
       .then(if (wide) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else Modifier)
       .drawWithCache {
        val rightFade = if (wide) Brush.horizontalGradient(
         listOf(Color.Black, Color.Transparent), startX = size.width - 32.dp.toPx(), endX = size.width
        ) else null
        onDrawWithContent {
         clipPath(seamClip) { this@onDrawWithContent.drawContent() }
         if (rightFade != null) drawRect(rightFade, blendMode = BlendMode.DstIn)
        }
       }
       .semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name },
       alignment = if (wide) Alignment.TopCenter else Alignment.Center)
     }
     if (hiResNow) HiResMark(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 56.dp).then(controls))
     // Keep drawing and hit testing in artwork coordinates, above the sharp cover.
     PosterCurvedSeekbar(p.currentId, p.durationMs, positionMs, onSeek, Modifier.matchParentSize().then(controls), artSeamPath, wide)
     } else if (poster) Spacer(Modifier.width(pane).height(hero)) else Box(Modifier.width(pane).height(hero)) {
      if (wideDefault && artwork.wash != null && !reducedMotion) {
       PlayerCover(artwork.wash, Modifier.matchParentSize().graphicsLayer {
        alpha = motion.progress * .82f
        compositingStrategy = CompositingStrategy.Offscreen
       }.featherArtwork(outer = true))
      }
      Box(Modifier.matchParentSize()
       .then(if (!reducedMotion) Modifier.dockedCover(motion, if (wide) null else scroll, layout == PlayerTheme.Default)
        else Modifier.graphicsLayer { clip=true; compositingStrategy=CompositingStrategy.Offscreen })
       .semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }
        .then(if (layout == PlayerTheme.Default) Modifier.featherArtwork(outer=false) {
         if (reducedMotion) 1f else playerFade(motion.progress, .08f, .55f)
        } else Modifier)) {
      if (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) {
       val clearance = if (wide) Modifier else Modifier.statusBarsPadding()
        VinylDeck(bitmap, p.playing, Modifier.fillMaxSize().then(clearance), p.currentId, p.buffering || styles || section != 0, wide,
          if (dynamicArtworkTint) androidx.compose.ui.graphics.lerp(palette.container,palette.accent,.32f).copy(alpha=.07f) else Color.Transparent,
          progress = { if (p.durationMs > 0) positionMs().toFloat() / p.durationMs else 0f },
          onPlayPause = { onToggle() }, cassette = layout == PlayerTheme.Cassette)
      } else
      // Keep the image square while the visible crop morphs from the dock into the hero.
      PlayerCover(bitmap, Modifier.matchParentSize().wrapContentSize(unbounded = true).size(side).graphicsLayer {
       val mini = motion.miniCover
       val t = if (mini.isEmpty || reducedMotion) 1f else motion.progress
       val start = mini.width / size.width.coerceAtLeast(1f)
       val zoom = lerp(start, breathScale, t)
       scaleX = zoom / lerp(start / widthFraction, 1f, t)
       scaleY = zoom / lerp(start / heightFraction, 1f, t)
      })
      // The shared PlayerBackdrop owns readability scrims. Keeping a second
      // top gradient on the sharp cover creates the dark band/seam reported
      // above bright artwork.
      if (hiResNow) HiResMark(Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 56.dp).then(controls))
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
     val starScale = remember { Animatable(1f) }
     val starBurst = remember { Animatable(1f) }
     val haptic = LocalHapticFeedback.current
     var previousLiked by remember { mutableStateOf(liked) }
     LaunchedEffect(liked, reducedMotion) {
      if (liked && !previousLiked && !reducedMotion) {
       starScale.snapTo(1f); starBurst.snapTo(0f)
       launch { starBurst.animateTo(1f, tween(260)) }
       starScale.animateTo(.82f, tween(70))
       starScale.animateTo(1.28f, com.sonora.ui.theme.SonoraMotion.springMicro())
       starScale.animateTo(1f, com.sonora.ui.theme.SonoraMotion.springMicro())
      } else {
       starScale.snapTo(1f); starBurst.snapTo(1f)
      }
      previousLiked = liked
     }
     PlayerGlassCircleButton(
      onClick = { if (!liked) haptic.performHapticFeedback(HapticFeedbackType.Confirm); onFavorite() },
      description = if(liked) "Remove from liked music" else "Like track",
      tint = if (liked) Color(0xFFE3C57E) else white,
     ) {
      Box(Modifier.size(28.dp), contentAlignment=Alignment.Center) {
       Box(Modifier.matchParentSize().graphicsLayer {
        val progress = starBurst.value
        scaleX = .72f + progress * .62f; scaleY = scaleX; alpha = 1f - progress
       }.border(1.5.dp, Color(0xFFE3C57E), CircleShape))
       Glyph(Symbol.Star,Modifier.size(21.dp).graphicsLayer { scaleX=starScale.value;scaleY=scaleX })
      }
     }
   }
   val more: @Composable () -> Unit = {
     Box {
      PlayerGlassCircleButton({ moreActions = true }, "Track options", white) { Glyph(Symbol.More,Modifier.size(21.dp)) }
      trackMenu()
     }
   }
   val transport: @Composable () -> Unit = {
      Row(Modifier.padding(horizontal=4.dp, vertical=2.dp),
       verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(4.dp)) {
       SkipButton(Symbol.Previous, onPrevious, 27.dp)
       IconButton(onToggle, Modifier.semantics { contentDescription=if(p.playing) "Pause playback" else "Start playback" }) { Glyph(if(p.playing) Symbol.Pause else Symbol.Play, Modifier.size(34.dp)) }
       SkipButton(Symbol.Next, onNext, 27.dp)
      }
   }
   val posterRail: @Composable () -> Unit = {
    Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
     RailAction(Symbol.Album,"Player layout",{styles=true},size=42.dp)
     Box {
      RailAction(Symbol.More,"Track options",{moreActions=true},size=42.dp)
      trackMenu()
     }
      RailAction(Symbol.Star,if(liked) "Remove from liked music" else "Like track",onFavorite,if(liked) Color(0xFFE3C57E) else white,size=42.dp)
      RailAction(Symbol.Previous,"Previous track",onPrevious,size=42.dp)
      RailAction(if(p.playing) Symbol.Pause else Symbol.Play,if(p.playing) "Pause playback" else "Start playback",onToggle,size=42.dp,iconSize=23.dp)
      RailAction(Symbol.Next,"Next track",onNext,size=42.dp)
    }
   }
    val sideButtons: @Composable () -> Unit = {
     BoxWithConstraints(Modifier.fillMaxWidth()) {
      // One straight horizontal row of 6 single-layer Liquid Glass circles,
      // responsively sized so nothing clips on narrow right panes.
      val paneW = maxWidth
      val gap = (paneW * 0.025f).coerceIn(6.dp, 12.dp)
      val buttonSize = ((paneW - gap * 5) / 6f).coerceIn(34.dp, 42.dp)
      val iconSize = buttonSize * 0.48f
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween) {
       RailAction(Symbol.Album, "Player layout", { styles = true }, size = buttonSize, iconSize = iconSize)
       Box {
        RailAction(Symbol.More, "Track options", { moreActions = true }, size = buttonSize, iconSize = iconSize)
        trackMenu()
       }
       RailAction(Symbol.Star, if (liked) "Remove from liked music" else "Like track", onFavorite,
                  if (liked) Color(0xFFE3C57E) else white, size = buttonSize, iconSize = iconSize, liked = liked)
       RailAction(Symbol.Previous, "Previous track", onPrevious, size = buttonSize, iconSize = iconSize)
       RailAction(if (p.playing) Symbol.Pause else Symbol.Play, if (p.playing) "Pause playback" else "Start playback", onToggle, size = buttonSize, iconSize = iconSize)
       RailAction(Symbol.Next, "Next track", onNext, size = buttonSize, iconSize = iconSize)
      }
     }
    }

   val panel: @Composable () -> Unit = {
    val panelSize = if (widePoster) Modifier.fillMaxHeight().verticalScroll(scroll)
     else Modifier.heightIn(min=deck.coerceAtLeast(0.dp))
    Column(Modifier.fillMaxWidth().then(panelSize).then(controls)
     .padding(horizontal=if (poster) 20.dp else if (wide || layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) 16.dp else 28.dp)
     .padding(bottom=if (widePoster) 2.dp else 8.dp),verticalArrangement=Arrangement.SpaceBetween) {
    val source=signal.source
    val format=if(source!=null && source.sampleRate>0) buildList {
      add(source.mimeType?.substringAfter('/')?.uppercase() ?: "Audio");source.bitsPerSample?.let {add("$it-bit")};add(rateLabel(source.sampleRate) + if (source.sampleRate % 1000 == 0) ".0 kHz" else " kHz")
     track?.bitrate?.let {add("$it kbps")};add(when(source.channels) {1->"Mono";2->"Stereo";else->"${source.channels}ch"})
    }.joinToString(" · ") else track?.formatLabel() ?: "Format unavailable"
    val specs: @Composable () -> Unit = {
     if(showTechnicalSpecs) Text(format,Modifier.fillMaxWidth().padding(end=if (rail && !poster) 68.dp else 0.dp).clickable { section=2 }.padding(vertical=4.dp),
     style=MaterialTheme.typography.labelSmall,color=white.copy(alpha=.62f), textAlign=if(poster) TextAlign.Start else TextAlign.Center,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
     val replayGain: @Composable () -> Unit = {
      if(showReplayGainInfo) {
       val gain=track?.let {listOfNotNull(it.replayGainTrack?.let {value -> "Track $value"},it.replayGainAlbum?.let {value -> "Album $value"})}.orEmpty()
       if(gain.isNotEmpty()) Text("ReplayGain tags · ${gain.joinToString(" · ")}",style=MaterialTheme.typography.labelSmall,color=muted)
      }
     }
     val metadata: @Composable () -> Unit = {
     Row(Modifier.fillMaxWidth().padding(vertical=if (wide) 0.dp else 6.dp), verticalAlignment=Alignment.CenterVertically) {
     AnimatedContent(p.title to p.artist, Modifier.weight(1f).padding(end=8.dp), transitionSpec = {
      if (reducedMotion) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
      else if (poster) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
      else (fadeIn(tween(190, 30)) + slideInVertically(tween(220)) { it / 7 }) togetherWith
       (fadeOut(tween(110)) + slideOutVertically(tween(130)) { -it / 10 })
     }, label="player credits") { (title, artist) ->
       Column {
        val reveal = if (poster && !reducedMotion) rememberPosterReveal() else null
        var titleOverflow by remember(title) { mutableStateOf(false) }
         Text(title, Modifier.then(if(titleOverflow) Modifier.textRightEdgeFade() else Modifier).posterLine(reveal, false).basicMarquee(),
          style=if (poster && !wide) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold,
            fontSize=if (poster) 21.sp else if (wideVinyl || layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) 22.sp else 20.sp,
           maxLines=1, color=white,
          onTextLayout={ titleOverflow=it.didOverflowWidth })
        Text(artist, Modifier.posterLine(reveal, true).basicMarquee(initialDelayMillis=2400), style=MaterialTheme.typography.titleMedium,
        fontSize=if (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette || poster) 14.sp else 18.sp, fontWeight=FontWeight.Medium, maxLines=1, color=muted)
        if (poster || layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) {
         Text(playingFrom, Modifier.padding(top=2.dp),
          style=MaterialTheme.typography.labelMedium, color=muted.copy(alpha=.78f), maxLines=1, overflow=TextOverflow.Ellipsis)
        }
      }
     }
     if (!wide && !rail && !poster) { favorite(); more() }
    }
     }
     if (widePoster) {
      Column { metadata(); specs(); replayGain() }
      val index = active.coerceAtLeast(0)
      Column(Modifier.fillMaxWidth().clickable { section = 1 }) {
       if (availableHeight >= 310.dp) lines.getOrNull(index - 1)?.text?.takeIf { it.isNotBlank() }?.let {
        Text(it, color=white.copy(.68f), fontSize=12.sp, lineHeight=15.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
       }
       Text(lines.getOrNull(index)?.text?.takeIf { it.isNotBlank() } ?: "Lyrics", color=white,
        fontWeight=FontWeight.Bold, fontSize=17.sp, lineHeight=21.sp, maxLines=1, overflow=TextOverflow.Ellipsis)
      }
      sideButtons()
     } else if (poster) {
       val panelTop = hero - 28.dp
       val metadataDy = ((availableHeight * .47f + 16.dp) - panelTop).coerceAtLeast(8.dp)
       val railDy = ((availableHeight * .39f + 12.dp) - panelTop).coerceAtLeast(0.dp)
       Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.Top) {
       // Left column matches the rail's 292dp (6 x 42dp buttons + 8dp gaps):
        // title block centred on the "..." button, lyrics top-aligned with
        // the pause button, so text and rail read as one grid.
        Box(Modifier.weight(1f).height(292.dp).padding(end=12.dp)) {
         Column(Modifier.align(Alignment.TopStart).offset(y = metadataDy)) {
          metadata()
          specs()
          replayGain()
         }
         posterLyrics(Modifier.align(Alignment.TopStart).offset(y = 200.dp).fillMaxWidth())
        }
       Box(Modifier.padding(top = railDy)) { posterRail() }
      }
      Spacer(Modifier.height(10.dp))
     } else {
      specs()
      replayGain()
      metadata()
     }
     if (!widePoster) Column {
      if(!curved && (lines.isNotEmpty() || (rail && (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette)))) {
         Row(Modifier.fillMaxWidth().padding(end=if (rail && !poster) 68.dp else 0.dp).clickable { section=1 }
        .padding(vertical=if (wide) 6.dp else 10.dp), verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("\u266a", color=muted, style=MaterialTheme.typography.bodyMedium)
        PlayerLyricPreview(lines.getOrNull(active)?.text?.takeIf { it.isNotBlank() } ?: "Lyrics", muted, Modifier.weight(1f))
        Text("\u203a", color=muted, style=MaterialTheme.typography.bodyMedium)
       }
      }
       if (wide && !rail) {
       Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceEvenly) {
       transport()
       favorite(); more(); rotateButton()
      }
     }
     if (wideVinyl) {
      Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(16.dp)) {
       Box(Modifier.weight(1f)) { PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek, tint=white, compact=true) }
       Box(Modifier.weight(1f)) { HardwareVolume(compact=true) }
      }
     } else if (!poster) PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek, tint=white)
    }
    if (!wide && !rail) Row(Modifier.fillMaxWidth().padding(horizontal=10.dp, vertical=4.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
     SkipButton(Symbol.Previous, onPrevious, 34.dp, Modifier.size(58.dp))
     IconButton(onToggle,Modifier.size(72.dp).semantics {contentDescription=if(p.playing) "Pause playback" else "Start playback"}) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(48.dp))}
     SkipButton(Symbol.Next, onNext, 34.dp, Modifier.size(58.dp))
    }
     if (layout != PlayerTheme.Vinyl && layout != PlayerTheme.Cassette) Box { HardwareVolume(compact=widePoster) }
    Column(Modifier.fillMaxWidth().padding(bottom=if (widePoster) 0.dp else 12.dp),
     verticalArrangement=Arrangement.spacedBy(if (widePoster) 0.dp else 10.dp)) {
     Row(Modifier.fillMaxWidth().padding(top=if (wide) 0.dp else 4.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
      Box(Modifier.weight(1f), contentAlignment=Alignment.Center) { SymbolButton(Symbol.Lyrics,"Synchronized lyrics",{section=1}) }
      Box(Modifier.weight(1f), contentAlignment=Alignment.Center) {
       IconButton(onClick={section=4}, modifier=Modifier.semantics { contentDescription="Audio output" }) { OutputRingGlyph() }
      }
      Box(Modifier.weight(1f), contentAlignment=Alignment.Center) { SymbolButton(Symbol.Queue,"Up Next queue",{section=3}) }
     }
     val outputLabel = if (signal.activeDevice() != null) signal.outputName() else "• Output unverified"
     Text(outputLabel, Modifier.align(Alignment.CenterHorizontally).clickable { section=4 }.padding(horizontal=8.dp),
      style=MaterialTheme.typography.labelSmall, color=muted, maxLines=1, overflow=TextOverflow.Ellipsis)
    }
    if(p.buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
    p.error?.let {Text(it,color=Color(0xFFFFA4A4))}
   }
   }
    /** Portrait / narrow rail: original vertical column, untouched by the landscape change. */
    val railButtons: @Composable () -> Unit = {
     Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
      RailAction(Symbol.Album, "Player layout", { styles = true }, size = 42.dp)
      Box {
       RailAction(Symbol.More, "Track options", { moreActions = true }, size = 42.dp)
       trackMenu()
      }
      RailAction(Symbol.Star, if (liked) "Remove from liked music" else "Like track", onFavorite,
                 if (liked) Color(0xFFE3C57E) else white, size = 42.dp, liked = liked)
      RailAction(Symbol.Previous, "Previous track", onPrevious, size = 42.dp)
      RailAction(if (p.playing) Symbol.Pause else Symbol.Play, if (p.playing) "Pause playback" else "Start playback", onToggle, size = 42.dp)
      RailAction(Symbol.Next, "Next track", onNext, size = 42.dp)
     }
    }
    if (wide) {
     Box(Modifier.fillMaxSize()) {
     Row(Modifier.fillMaxSize()) {
     cover()
       if (widePoster) {
        Box(Modifier.weight(1f).fillMaxHeight().safeDrawingPadding()) { panel() }
       } else Column(Modifier.weight(1f).fillMaxHeight().padding(end=if(rail) 72.dp else 0.dp).then(if (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) Modifier.topChromeInsets().padding(top=52.dp) else Modifier.topChromeInsets()).verticalScroll(scroll), verticalArrangement=Arrangement.Center) { panel() }
    }
      if (rail && !poster) Box(Modifier.align(Alignment.CenterEnd)
       .padding(end = 14.dp).then(controls)) { railButtons() }
     }
   } else {
    if (poster && !curved) Box(Modifier.matchParentSize().then(if (reducedMotion) Modifier else Modifier.dockedCover(motion, null)).semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }) {
     PlayerCover(bitmap, Modifier.matchParentSize())
    }
     Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
      Column {
       cover()
       Box(Modifier.fillMaxWidth().offset(y=if (poster) (-28).dp else 0.dp)) { panel() }
      }
        if (rail && !poster) Box(Modifier.align(Alignment.TopEnd)
        .padding(top = if (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) (hero - 120.dp).coerceAtLeast(120.dp) else 12.dp, end = 14.dp).then(controls)) { railButtons() }
    }
   }
    if (layout == PlayerTheme.Video && theme == PlayerTheme.Video) {
     video?.let { session ->
      key(session) { VideoModeSurface(session, p.title, p.artist, p.durationMs, onPrevious, onNext) }
     }
    }
    Column(Modifier.width(if (wide && (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette)) maxWidth - pane else pane).align(if (wide && layout == PlayerTheme.Vinyl) Alignment.TopEnd else Alignment.TopStart).then(controls),
     horizontalAlignment=Alignment.CenterHorizontally) {
     Box(Modifier.fillMaxWidth().statusBarsPadding().height(24.dp),contentAlignment=Alignment.Center) {
      Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(white.copy(alpha=.28f)))
     }
     Row(Modifier.fillMaxWidth().padding(horizontal=if (wide) 8.dp else 16.dp,vertical=if (wide) 0.dp else 4.dp),verticalAlignment=Alignment.CenterVertically) {
      IconButton(dismiss, Modifier.size(48.dp).semantics { contentDescription="Close Now Playing" }) {
       Glyph(Symbol.Down, Modifier.size(21.dp).graphicsLayer {
        shadowElevation = 8.dp.toPx()
        ambientShadowColor = Color.Black.copy(alpha = .45f)
        spotShadowColor = Color.Black.copy(alpha = .45f)
        shape = CircleShape
        clip = false
       })
      }
      if (layout == PlayerTheme.Default || layout == PlayerTheme.Video) {
       var playingFromOverflow by remember(playingFrom) { mutableStateOf(false) }
       Text(playingFrom,Modifier.weight(1f).padding(horizontal=8.dp).then(if(playingFromOverflow) Modifier.textRightEdgeFade() else Modifier),
        style=MaterialTheme.typography.labelMedium.copy(shadow=androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha=.45f), Offset(0f,2f), 8f)),
        maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center,color=muted,onTextLayout={playingFromOverflow=it.didOverflowWidth})
       IconButton({ styles = true }, Modifier.size(48.dp).frostedCircle().semantics { contentDescription = "Player layout" }) {
         Glyph(Symbol.Album, Modifier.size(21.dp))
        }
      } else {
       Spacer(Modifier.weight(1f))
      }
     }
    }
   }
  }
  }
 }
 }
  if(styles) PlayerThemeSheet(theme, bitmap, p.title, p.artist, videoAvailable, { styles=false }) { styles=false; selectPlayerTheme(it) }
 if(section==2) SignalPathSheet(signal,backend,onBackend,track?.bitrate) { section=0 }
  if(section==4) AudioOutputSheet(signal,backend,onBackend,track?.bitrate) { section=0 }
}



// Fade the sharp image into the sampled cover, then the sampled cover into the player backdrop.
private fun Modifier.featherArtwork(outer: Boolean, strength: () -> Float = { 1f }) =
 if (outer) drawWithCache {
  val edge = .06f
  val horizontal = Brush.horizontalGradient(0f to Color.Black, edge to Color.Transparent,
   .78f to Color.Transparent, 1f to Color.Black)
  val vertical = Brush.verticalGradient(0f to Color.Black, edge to Color.Transparent,
   1f-edge to Color.Transparent, 1f to Color.Black)
  onDrawWithContent { drawContent(); drawRect(horizontal, blendMode=BlendMode.DstOut); drawRect(vertical, blendMode=BlendMode.DstOut) }
 } else drawWithCache {
  // Keep the upper 55% of the sharp cover fully opaque, then feather it into
  // the shared blurred artwork over the next 35% (no horizontal seam).
  val mask = Brush.verticalGradient(
   0f to Color.Transparent, .55f to Color.Transparent, .90f to Color.Black, 1f to Color.Black,
   startY = 0f, endY = size.height,
  )
  onDrawWithContent { drawContent(); drawRect(mask, alpha=strength(), blendMode=BlendMode.DstOut) }
 }

@Composable
internal fun <T> LyricPreviewTransition(current: T, modifier: Modifier, content: @Composable (T, Modifier) -> Unit) {
 val reduced = LocalPersistentLyricsControls.current
 AnimatedContent(current, modifier.clipToBounds(), transitionSpec = {
  if (reduced) fadeIn(tween(100)) togetherWith fadeOut(tween(80))
  else (fadeIn(tween(180, 40)) + slideInVertically(tween(280, easing=panelEasing)) { it / 3 }) togetherWith
   (fadeOut(tween(140)) + slideOutVertically(tween(180, easing=panelEasing)) { -it / 3 })
 }, label="player lyric") { line ->
  content(line, if (reduced || line == current) Modifier else Modifier.blur(2.4.dp))
 }
}

@Composable
private fun PlayerLyricPreview(text: String, color: Color, modifier: Modifier, poster: Boolean = false, reading: String? = null) {
 LyricPreviewTransition(text to reading, modifier) { line, effect ->
  Column(effect, verticalArrangement=Arrangement.spacedBy(4.dp)) {
   Text(line.first, color=color, style=if (poster) MaterialTheme.typography.titleLarge.copy(
    fontSize=20.sp, lineHeight=27.sp, fontWeight=FontWeight.SemiBold) else MaterialTheme.typography.bodyMedium,
    maxLines=if (poster) 3 else 1, overflow=TextOverflow.Ellipsis)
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
 translationY = if (t == 1f) 0f else (motion.miniInset + (scroll?.value ?: 0)) * (1f - t)
 scaleX = lerp(mini.width / size.width.coerceAtLeast(1f), 1f, t)
 scaleY = lerp(mini.height / size.height.coerceAtLeast(1f), 1f, t)
 shape = RoundedCornerShape((10f * (1f - t) / minOf(scaleX, scaleY).coerceAtLeast(.001f)).dp)
 clip = true
 if (masked) compositingStrategy = CompositingStrategy.Offscreen
}

