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
   confirmButton={TextButton({save(false)}, enabled=kana.isNotBlank() && kana.all {it in 'ぁ'..'ゖ'||it in 'ァ'..'ヶ'||it=='ー'}) { Text("Save") }},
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
      busy && request?.source == null -> "Searching providers…"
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
 val white=Color(0xFFF9F8FC);val muted=white.copy(alpha=if (theme == PlayerTheme.Vinyl) .84f else .65f)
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
   val wideVinyl = wide && layout == PlayerTheme.Vinyl
   val poster = layout == PlayerTheme.Poster
   val rail = layout != PlayerTheme.Default && maxWidth >= 300.dp
   val widePoster = wide && poster
   val wideDefault = wide && layout == PlayerTheme.Default
   val curved = poster && (rail || wide)
   val pane = if (wide) minOf(maxWidth * (if (layout == PlayerTheme.Vinyl) .52f else .46f), maxWidth - 320.dp) else maxWidth
   val hero = if (wide) maxHeight else if (poster) maxHeight * .49f else if (layout == PlayerTheme.Vinyl) minOf(maxWidth * 1.28f, maxHeight * .63f) else (maxHeight - 416.dp).coerceIn(220.dp, maxOf(220.dp, maxWidth * 1.16f))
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
      if (layout == PlayerTheme.Vinyl) {
       val clearance = if (wide) Modifier else Modifier.statusBarsPadding()
        VinylDeck(bitmap, p.playing, Modifier.fillMaxSize().then(clearance), p.currentId, p.buffering || styles || section != 0, wide,
          if (dynamicArtworkTint) androidx.compose.ui.graphics.lerp(palette.container,palette.accent,.32f).copy(alpha=.07f) else Color.Transparent,
          progress = { if (p.durationMs > 0) positionMs().toFloat() / p.durationMs else 0f },
          onPlayPause = { onToggle() })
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
     .padding(horizontal=if (poster) 20.dp else if (wide || layout == PlayerTheme.Vinyl) 16.dp else 28.dp)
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
            fontSize=if (poster) 21.sp else if (wideVinyl || layout == PlayerTheme.Vinyl) 22.sp else 20.sp,
           maxLines=1, color=white,
          onTextLayout={ titleOverflow=it.didOverflowWidth })
        Text(artist, Modifier.posterLine(reveal, true).basicMarquee(initialDelayMillis=2400), style=MaterialTheme.typography.titleMedium,
        fontSize=if (layout == PlayerTheme.Vinyl || poster) 14.sp else 18.sp, fontWeight=FontWeight.Medium, maxLines=1, color=muted)
        if (poster || layout == PlayerTheme.Vinyl) {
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
      if(!curved && (lines.isNotEmpty() || (rail && layout == PlayerTheme.Vinyl))) {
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
     if (layout != PlayerTheme.Vinyl) Box { HardwareVolume(compact=widePoster) }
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
       } else Column(Modifier.weight(1f).fillMaxHeight().padding(end=if(rail) 72.dp else 0.dp).then(if (layout == PlayerTheme.Vinyl) Modifier.topChromeInsets().padding(top=52.dp) else Modifier.topChromeInsets()).verticalScroll(scroll), verticalArrangement=Arrangement.Center) { panel() }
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
        .padding(top = if (layout == PlayerTheme.Vinyl) (hero - 120.dp).coerceAtLeast(120.dp) else 12.dp, end = 14.dp).then(controls)) { railButtons() }
    }
   }
    if (layout == PlayerTheme.Video && theme == PlayerTheme.Video) {
     video?.let { session ->
      key(session) { VideoModeSurface(session, p.title, p.artist, p.durationMs, onPrevious, onNext) }
     }
    }
    Column(Modifier.width(if (wide && layout == PlayerTheme.Vinyl) maxWidth - pane else pane).align(if (wide && layout == PlayerTheme.Vinyl) Alignment.TopEnd else Alignment.TopStart).then(controls),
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



@Composable
private fun RailAction(
    symbol: Symbol,
    description: String,
    onClick: () -> Unit,
    tint: Color = Color.White,
    size: Dp = 42.dp,
    iconSize: Dp = 20.dp,
    liked: Boolean = false,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val reduced = LocalReducedEffects.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current

    val pressTarget = if (pressed && !reduced) 0.88f else 1f
    val reboundTarget = if (pressed && !reduced) 1.04f else 1f
    val skip = rememberSkipMotion(symbol)
    val pressScale by animateFloatAsState(
        targetValue = pressTarget,
        animationSpec = if (reduced) tween(0) else MotionTokens.GlassPress,
        label = "rail press",
    )
    val reboundScale by animateFloatAsState(
        targetValue = reboundTarget,
        animationSpec = if (reduced) tween(0) else MotionTokens.GlassRebound,
        label = "rail rebound",
    )

    val burstAnim = remember { Animatable(1f) }
    LaunchedEffect(liked) {
        if (liked && !reduced) {
            burstAnim.animateTo(1.28f, spring(dampingRatio = 0.5f, stiffness = 500f))
            delay(150)
            burstAnim.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
        }
    }

    LaunchedEffect(pressed) {
        if (pressed && !reduced) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = pressScale * reboundScale * burstAnim.value
                scaleY = scaleX
            }
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.16f),
                        Color.White.copy(alpha = 0.08f),
                    ),
                    startY = 0f, endY = size.value * density.density,
                ),
                CircleShape,
            )
            .border(
                0.75.dp,
                Brush.verticalGradient(
                    listOf(
                        Color.White.copy(alpha = 0.42f),
                        Color.White.copy(alpha = 0.12f),
                        Color.White.copy(alpha = 0.26f),
                    ),
                ),
                CircleShape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = { skip?.tap(); onClick() },
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
            if (symbol == Symbol.Play || symbol == Symbol.Pause || skip != null) {
                TransportGlyph(symbol, Modifier.size(iconSize), skip?.progress)
            } else AnimatedContent(
                targetState = symbol,
                modifier = Modifier.size(iconSize),
                transitionSpec = {
                    if (reduced) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    else (fadeIn(tween(140)) + scaleIn(tween(140), initialScale = 0.72f)) togetherWith
                        (fadeOut(tween(110)) + scaleOut(tween(110), targetScale = 1.04f))
                },
                label = "rail symbol",
            ) { sym ->
                Glyph(sym)
            }
        }
    }
}

private fun Modifier.textEdgeFade() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val horizontal = Brush.horizontalGradient(
        0f to Color.Black, .84f to Color.Black, 1f to Color.Transparent,
        startX = 0f, endX = size.width,
    )
    val vertical = Brush.verticalGradient(
        0f to Color.Transparent, .12f to Color.Black, .88f to Color.Black, 1f to Color.Transparent,
        startY = 0f, endY = size.height,
    )
    onDrawWithContent {
        drawContent()
        drawRect(horizontal, blendMode = BlendMode.DstIn)
        drawRect(vertical, blendMode = BlendMode.DstIn)
    }
}

private fun Modifier.textRightEdgeFade() = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
    val width = minOf(size.width * .16f, 28.dp.toPx())
    val mask = Brush.horizontalGradient(
        0f to Color.Black, (size.width - width) / size.width.coerceAtLeast(1f) to Color.Black, 1f to Color.Transparent,
        startX = 0f, endX = size.width,
    )
    onDrawWithContent { drawContent(); drawRect(mask, blendMode = BlendMode.DstIn) }
}


@Composable
private fun PosterCurvedSeekbar(
    id: String?, durationMs: Long, position: () -> Long, onSeek: (Long) -> Unit, modifier: Modifier,
    seamPath: androidx.compose.ui.graphics.Path, wide: Boolean,
) {
    val measure = remember(seamPath) { androidx.compose.ui.graphics.PathMeasure().apply { setPath(seamPath, false) } }
    val pathLength = measure.length
    // The control and its labels follow the same curve, including near its steep right end.
    fun curveY(x: Float): Float {
        if (pathLength <= 0f) return 0f
        var lo = 0f
        var hi = pathLength
        repeat(16) {
            val mid = (lo + hi) / 2f
            if (measure.getPosition(mid).x < x) lo = mid else hi = mid
        }
        return measure.getPosition((lo + hi) / 2f).y
    }
    val seek by rememberUpdatedState(onSeek)
    var preview by remember(id, durationMs) { mutableStateOf<Long?>(null) }
    val shown = remember(position, id, durationMs) {
        derivedStateOf { (preview ?: position()).coerceIn(0, durationMs.coerceAtLeast(0)) }
    }
    BoxWithConstraints(modifier.semantics { contentDescription = "Curved playback position" }
        .pointerInput(id, durationMs, seamPath) {
            if (durationMs <= 0L) return@pointerInput
            val width = size.width.coerceAtLeast(1)
            val band = 22.dp.toPx()
            fun target(x: Float) = ((x.toDouble() / width).coerceIn(0.0, 1.0) * durationMs).toLong()
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                if (kotlin.math.abs(down.position.y - curveY(down.position.x)) > band) return@awaitEachGesture
                try {
                    var committed = false
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            // Tap (no significant move): seek straight to the tap.
                            if (!committed) {
                                change.consume()
                                seek(target(change.position.x))
                            }
                            break
                        }
                        val delta = change.position - down.position
                        if (!committed) {
                            if (delta.getDistance() < viewConfiguration.touchSlop) continue
                            if (kotlin.math.abs(delta.y) > kotlin.math.abs(delta.x)) break
                            committed = true
                        }
                        change.consume()
                        // Commit on every move PAST slop so the playhead (and
                        // the lyrics clock following the same lambda) track
                        // the finger live; a single release-commit left the
                        // slider previewing a position the engine (and lyrics)
                        // never adopted when the panel consumed mid-drag.
                        preview = target(change.position.x)
                        seek(preview!!)
                    }
                } finally { preview = null }
            }
        }) {
        Spacer(Modifier.matchParentSize().clipToBounds().drawWithCache {
            val played = androidx.compose.ui.graphics.Path()
            val trackStroke = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            val fillStroke = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            onDrawBehind {
                val fraction = shown.value.toFloat() / durationMs.coerceAtLeast(1L)
                drawPath(seamPath, Color.White.copy(alpha = .34f), style = trackStroke)
                played.reset()
                measure.getSegment(0f, pathLength * fraction, played, true)
                drawPath(played, Color.White, style = fillStroke)
            }
        })
        val density = LocalDensity.current
        val leftY = remember(measure, density) { curveY(with(density) { 16.dp.toPx() }) }
        val rightY = remember(measure, density, maxWidth) { curveY(with(density) { (maxWidth - 12.dp).toPx() }) }
        fun Modifier.aboveOrBelow(y: Float) = layout { measurable, constraints ->
            val label = measurable.measure(constraints)
            val top = if (wide) y.toInt() - 8.dp.roundToPx() - label.height else y.toInt() + 8.dp.roundToPx()
            layout(label.width, label.height) { label.place(0, top) }
        }
        val elapsed by remember(shown) { derivedStateOf { shown.value / 1000L } }
        val remaining by remember(shown) { derivedStateOf { (durationMs - shown.value).coerceAtLeast(0) / 1000L } }
        val style = MaterialTheme.typography.labelMedium.copy(shadow = Shadow(Color.Black.copy(alpha = .7f), Offset(0f, 2f), 8f))
        Text(time(elapsed * 1000), Modifier.padding(start = 16.dp).aboveOrBelow(leftY), color = Color.White.copy(.95f), style = style)
        Text("-" + time(remaining * 1000), Modifier.align(Alignment.TopEnd).padding(end = 12.dp).aboveOrBelow(rightY), color = Color.White.copy(.95f), style = style)
    }
}

@Composable
private fun PlayerGlassCircleButton(
    onClick: () -> Unit,
    description: String,
    tint: Color,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier.size(44.dp).frostedCircle()
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint, content = content)
    }
}

@Composable
private fun OutputRingGlyph() {
    Canvas(Modifier.size(24.dp)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx())
        drawCircle(Color.White.copy(alpha = .88f), size.minDimension * .40f, style = stroke)
        drawCircle(Color.White.copy(alpha = .76f), size.minDimension * .23f, style = stroke)
        drawCircle(Color.White, size.minDimension * .075f)
    }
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

private data class QueueRowEntry(val key: String, val track: Track)

@Composable
private fun QueueCanvas(
 p: PlaybackState,track: Track?,queueTracks: List<Track>,liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,trackMenu: @Composable () -> Unit,
 onSeek: (Long)->Unit,onToggle: ()->Unit,onPrevious: ()->Unit,onNext: ()->Unit,onShuffle: ()->Unit,onRepeat: ()->Unit,
 onQueue: (Int)->Unit,onMoveQueue: (Int,Int)->Unit,autoPlay: Boolean,onAutoPlay: (Boolean)->Unit,
 onLyrics: ()->Unit,onCloseQueue: ()->Unit,white: Color,muted: Color,headerDrag: Modifier,
 lyrics: List<LyricLine>?,activeLine: Int,positionMs: () -> Long,onInnerListAtTop:(Boolean)->Unit,outputName: String,
 data: OfflineLyrics,mode:String,onRomaji: ()->Unit,onEdit:(String)->Unit,onProviders: ()->Unit,autoHideSuspended: Boolean,offlineShuffleMode: OfflineShuffleMode,
) {
 val firstUpcoming = remember(p.queue, p.currentId, p.queueIndex) { p.firstUpcoming }
 val upcoming = if (lyrics == null) remember(p.queue, firstUpcoming) { p.queue.drop(firstUpcoming) } else emptyList()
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
 val localTracks = if (lyrics == null) remember(queueTracks) { queueTracks.associateBy { it.id } } else emptyMap()
 val listState=key(p.currentId, firstUpcoming, lyrics) { rememberLazyListState() }
 LaunchedEffect(listState) {
  // An empty or non-scrolling list shouldn't hand touches to the player.
  snapshotFlow { !listState.canScrollBackward && listState.canScrollForward }.collect(onInnerListAtTop)
 }
 var selecting by remember(baseEntries, firstUpcoming) { mutableStateOf(false) }
 var dockVisible by remember(listState) { mutableStateOf(true) }
 val interaction = listState.interactionSource
 val manuallyScrolling by interaction.collectIsDraggedAsState()
 var following by remember(listState) { mutableStateOf(true) }
 var focused by remember(listState) { mutableStateOf(false) }
 var touching by remember(listState) { mutableStateOf(false) }
 var touched by remember(listState) { mutableIntStateOf(0) }
 // Frame-rate adaptation must not turn an in-flight lyric glide into a jump.
 val reduced = LocalPersistentLyricsControls.current
 val lyricsFrameClock = if (lyrics?.getOrNull(activeLine)?.hasTrueWordSync == true) {
  rememberLyricsFrameClock(p.currentId, positionMs, p.playing && !p.buffering)
 } else null
 val manualScrollActive = manuallyScrolling || (!following && listState.isScrollInProgress)
 LaunchedEffect(touched, autoHideSuspended, touching, manuallyScrolling, manualScrollActive, reduced, lyrics) {
  // Playback-follow scroll is programmatic and must not keep the footer awake;
  // only a user browse drag/fling suspends this idle timer.
  if (lyrics != null && !focused && !autoHideSuspended && !touching &&
   !manualScrollActive && !reduced) {
   kotlinx.coroutines.delay(3_000)
   if (!touching && !manualScrollActive && !autoHideSuspended) {
    focused = true
   }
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
     if (consumed.y != 0f) {
      following = false
      if (focused) showControls()
     }
    val delta = consumed.y + available.y.coerceAtLeast(0f)
    if (travel * delta < 0f) travel = 0f
    travel += delta
    if (kotlin.math.abs(travel) > 12f * density.density || delta > 0f && !listState.canScrollBackward) {
     if (lyrics == null) dockVisible = travel > 0f else {
      dockVisible = true
      if (focused) showControls()
     }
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
 LaunchedEffect(listState) {
  snapshotFlow { listState.isScrollInProgress to following }.collectLatest { (scrolling, isFollowing) ->
   if (!scrolling && !isFollowing && data.synced) {
    kotlinx.coroutines.delay(2500)
    if (!listState.isScrollInProgress && !following) following = true
   }
  }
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
   showControls()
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
  Column(Modifier.fillMaxSize().then(watchTouches).topChromeInsets().navigationBarsPadding().padding(horizontal=20.dp).padding(bottom=12.dp)
   .onSizeChanged { if (lyrics != null) lyricsHeight = it.height - with(density) { 24.dp.roundToPx() } }) {
  Box(Modifier.fillMaxWidth().height(24.dp).then(headerDrag).semantics {
   contentDescription = "Drag player down"
  },contentAlignment=Alignment.Center) {
   Box(Modifier.size(36.dp,4.dp).background(white.copy(alpha=.45f),CircleShape))
  }
  val focusTransition = androidx.compose.animation.core.updateTransition(focused, label="lyrics focus")
  focusTransition.AnimatedVisibility(visible = { !it || lyrics != null },
   enter=expandVertically(tween(320, easing=androidx.compose.animation.core.FastOutSlowInEasing), expandFrom=Alignment.Top) + fadeIn(tween(260)),
   exit=shrinkVertically(tween(320, easing=androidx.compose.animation.core.FastOutSlowInEasing), shrinkTowards=Alignment.Top) + fadeOut(tween(260)),
  ) {
  Column {
  Row(Modifier.fillMaxWidth().then(headerDrag).clickable(onClickLabel="Show playback controls") { showControls();following=true }.padding(bottom=17.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)) {
   CoverArt(track,Modifier.size(46.dp),cornerRadius=11.dp, pixels=128)
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
     var queueTitleOverflow by remember(p.title) { mutableStateOf(false) }
     Text(p.title,Modifier.then(if(queueTitleOverflow) Modifier.textRightEdgeFade() else Modifier),maxLines=1,
      overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall.copy(fontWeight=FontWeight.Bold),color=white,
      onTextLayout={queueTitleOverflow=it.didOverflowWidth})
    Text(p.artist,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=muted)
   }
   AnimatedVisibility(
    visible = !focused,
    enter = fadeIn(tween(160)) + scaleIn(tween(160), initialScale = .92f),
    exit = fadeOut(tween(130)) + scaleOut(tween(130), targetScale = .92f),
   ) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
     Surface(shape=CircleShape,color=Color.Transparent,modifier=Modifier.frostedCircle()) {CompositionLocalProvider(LocalContentColor provides if(liked) Color(0xFFE3C57E) else white) {SymbolButton(Symbol.Star,"Favorite current track",onFavorite)}}
     Box {
      Surface(shape=CircleShape,color=Color.Transparent,modifier=Modifier.frostedCircle()) {SymbolButton(Symbol.More,"Track options",onMore)}
      trackMenu()
     }
    }
   }
  }
  if (lyrics == null) Row(Modifier.fillMaxWidth().padding(bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
    Text("Queue",style=MaterialTheme.typography.titleLarge.copy(fontWeight=FontWeight.Bold),color=white)
    val currentIsLocal = p.queue.getOrNull(p.queueIndex)?.uri?.let { !it.startsWith("ytm:") && !it.startsWith("addon:") } == true
    val nextFrom = if (p.shuffle && currentIsLocal) "Next from: Local · " +
        if (offlineShuffleMode == OfflineShuffleMode.BY_GENRE) "Genre shuffle" else "Random shuffle"
        else "Next from: " + p.album.ifBlank {"Local queue"}
    Text(if (selecting) "Choose a track to play next" else nextFrom,
        style=MaterialTheme.typography.bodySmall,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
   }
   if (upcoming.size > 1) {
    TextButton({ selecting = !selecting }) { Text(if (selecting) "Cancel" else "Select", color=white) }
   }
   // No Done button: dismiss via drag handle, Back, or the Queue icon.
  }
  }
  }
  if (lyrics != null) BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
   // Keep a tapped line in focus while the audio position catches up to the optimistic seek.
   var tappedFocus by remember(p.currentId, lyrics) { mutableIntStateOf(-1) }
   var tapFocusAt by remember(p.currentId, lyrics) { mutableLongStateOf(0L) }
   LaunchedEffect(tappedFocus, tapFocusAt) {
    if (tappedFocus >= 0) {
     kotlinx.coroutines.delay(420)
     tappedFocus = -1
    }
   }
   val focusedIndex = if (tappedFocus >= 0) tappedFocus else activeLine
   val showReadings = mode != "Original"
   val firstLyricItem = if (showReadings) 1 else 0 // The reading hint is a separate list item.
   var editRowHeight by remember(listState, mode, activeLine) { mutableIntStateOf(0) }
   LaunchedEffect(listState, following, focusedIndex, activeLine, mode, reduced) {
    if (!following || !data.synced || focusedIndex !in lyrics.indices) return@LaunchedEffect
    val itemIndex = firstLyricItem + focusedIndex
    val gap = lyrics.getOrNull(focusedIndex + 1)?.let { it.timeMs - lyrics[focusedIndex].timeMs } ?: 1000L
    if (listState.layoutInfo.visibleItemsInfo.none { it.index == itemIndex }) listState.scrollToItem(itemIndex)
    // Center the measured lyric and its reading together. The edit chips above them
    // are part of the same list item and can appear after tokenization completes.
    snapshotFlow {
     val info = listState.layoutInfo
     val row = info.visibleItemsInfo.firstOrNull { it.index == itemIndex } ?: return@snapshotFlow null
     val toolsHeight = if (focusedIndex == activeLine) editRowHeight else 0
     (info.viewportStartOffset + info.viewportEndOffset - row.size - toolsHeight) / 2
    }.collectLatest { offset ->
     if (offset == null) return@collectLatest
     if (reduced) listState.scrollToItem(itemIndex, -offset)
     else stagger.follow(listState, itemIndex, (gap * .75).toInt().coerceIn(150, 580), offset)
    }
   }
   // During focus changes keep the same measured rows and move their reading anchor.
   val pinned = data.synced && lyricsHeight > 0
   val fullHeight = if (pinned) with(density) { lyricsHeight.toDp() } else maxHeight
   val anchor = if(data.synced) fullHeight / 2 else 24.dp
   val viewport = if (!pinned) Modifier else Modifier.layout { measurable, constraints ->
    val height = maxOf(lyricsHeight, constraints.maxHeight)
    val child = measurable.measure(constraints.copy(minHeight=height, maxHeight=height))
    layout(child.width, constraints.maxHeight) {
      child.placeRelative(0, (constraints.maxHeight - height) / 2)
    }
   }
   // Fade at the visible edges, before the taller pinned list is placed behind the controls.
   LazyColumn(state=listState, modifier=Modifier.fillMaxSize()
     .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
     .drawWithCache {
      val topF = (40.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(.25f)
      val botF = (88.dp.toPx() / size.height.coerceAtLeast(1f)).coerceAtMost(.4f)
      val edgeMask = Brush.verticalGradient(
       0f to Color.Transparent, topF to Color.Black,
       (1f - botF) to Color.Black, 1f to Color.Transparent,
       startY = 0f, endY = size.height,
      )
      onDrawWithContent {
       drawContent()
       drawRect(edgeMask, blendMode = BlendMode.DstIn)
      }
     }.then(viewport).nestedScroll(scrollControl),
    contentPadding=PaddingValues(top=anchor,bottom=if(data.synced) fullHeight-anchor else 84.dp),
    verticalArrangement=Arrangement.spacedBy(10.dp)) {
    if (lyrics.isEmpty()) item { Text("No lyrics here. Choose a lyrics provider.",style=MaterialTheme.typography.bodyMedium,color=muted) }
    if(showReadings) item { Text("$mode · Suggested readings. Hold a word to edit.",color=muted,style=MaterialTheme.typography.labelSmall) }
     itemsIndexed(lyrics) { index, line ->
     val itemIndex = firstLyricItem + index
     if(showReadings && index==activeLine) {
      val words by produceState(emptyList<String>(),line.text) { value=withContext(Dispatchers.Default) { JapaneseRomajiConverter.tokens(line.text).distinct() } }
      Row(Modifier.onSizeChanged { editRowHeight = it.height }.horizontalScroll(rememberScrollState())) {
       words.forEach { word -> Text(word, Modifier.combinedClickable(onClick={onEdit(word)},onLongClick={onEdit(word)}).padding(10.dp),color=muted) }
      }
     }
       SyncedLine(line, lyrics.getOrNull(index+1)?.timeMs, romanized[index], data.synced, index==activeLine,
        index==focusedIndex, positionMs, lyricsFrameClock, { stagger.lagOf(itemIndex) },
        listState, itemIndex, index==focusedIndex, browsing = manuallyScrolling || !following) {
       tappedFocus = index
       tapFocusAt = android.os.SystemClock.uptimeMillis()
      lyricsFrameClock?.seek(line.timeMs.coerceIn(0,p.durationMs.coerceAtLeast(0)))
      onSeek(line.timeMs.coerceIn(0,p.durationMs.coerceAtLeast(0)))
      following=true
     }
    }
   }
   androidx.compose.animation.AnimatedVisibility(!focused, Modifier.align(Alignment.BottomCenter),
    enter=slideInVertically(tween(320, easing=androidx.compose.animation.core.FastOutSlowInEasing)) { it } + fadeIn(tween(280)),
    exit=slideOutVertically(tween(320, easing=androidx.compose.animation.core.FastOutSlowInEasing)) { it } + fadeOut(tween(280)),
   ) {
    val glass = Modifier.frostedCircle(fill = Color.White.copy(alpha = .12f))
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
   } else LazyColumn(state=listState,modifier=Modifier.weight(1f).fillMaxWidth().nestedScroll(scrollControl).queueEdgeFade(showTop = listState.canScrollBackward),contentPadding=PaddingValues(vertical=12.dp)) {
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
      repeat(2) { Box(Modifier.size(17.dp,2.dp).background(Color.White.copy(alpha = if (held) .55f else .40f), CircleShape)) }
     }
    }
    }
   }
  }
  // The weighted list already slides the dock as its height changes.
  AnimatedVisibility(dockVisible && !focused,
   enter = expandVertically(if (lyrics == null) spring(.92f, 520f) else tween(330, easing=androidx.compose.animation.core.FastOutSlowInEasing), expandFrom = Alignment.Top) + fadeIn(tween(if(lyrics == null) 150 else 280)),
   exit = shrinkVertically(if (lyrics == null) spring(1f, 820f) else tween(330, easing=androidx.compose.animation.core.FastOutSlowInEasing), shrinkTowards = Alignment.Bottom) + fadeOut(tween(if(lyrics == null) 160 else 280)),
  ) {
   Column(Modifier.fillMaxWidth().pointerInput(focused) {
    if (focused) awaitEachGesture {
     awaitFirstDown(requireUnconsumed=false).consume()
     do {
      val event = awaitPointerEvent()
      event.changes.forEach { it.consume() }
     } while (event.changes.any { it.pressed })
    }
   }.padding(top=6.dp)) {
   if (lyrics == null && data.lines.isNotEmpty()) {
    Text("♪ " + (data.lines.getOrNull(activeLine)?.text ?: "Lyrics"),Modifier.fillMaxWidth().padding(vertical = 12.dp).clickable(onClick=onLyrics),maxLines=1,overflow=TextOverflow.Ellipsis,color=muted)
   }
   if (lyrics != null) Text("Lyrics by "+data.source.label, Modifier.align(Alignment.CenterHorizontally).clickable(onClick=onProviders), style=MaterialTheme.typography.labelSmall, color=muted, maxLines=1, overflow=TextOverflow.Ellipsis)
   PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek)
   Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
    SkipButton(Symbol.Previous, onPrevious, 29.dp, Modifier.size(52.dp))
    IconButton(onToggle,Modifier.size(66.dp).semantics { contentDescription=if(p.playing) "Pause playback" else "Start playback" }) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(40.dp))}
    SkipButton(Symbol.Next, onNext, 29.dp, Modifier.size(52.dp))
   }
   HardwareVolume()
     Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(12.dp)) {
      Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically) {
       PlayerSectionButton(Symbol.Lyrics,"Toggle lyrics",lyrics != null,onLyrics,white)
       Row(Modifier.weight(1f).padding(horizontal=20.dp).height(44.dp).frostedDeck(),verticalAlignment=Alignment.CenterVertically) {
        PlayerDeckButton(Symbol.Shuffle,"Toggle shuffle",p.shuffle,onShuffle,Modifier.weight(1f).fillMaxHeight(),white)
        Box(Modifier.width(.5.dp).height(24.dp).background(Color.White.copy(alpha=.18f)))
        Box(Modifier.weight(1f).fillMaxHeight()) {
         PlayerDeckButton(Symbol.Repeat,"Repeat mode "+p.repeatMode,p.repeatMode>0,onRepeat,Modifier.fillMaxSize(),white)
         if (p.repeatMode == 1) Text("1",Modifier.align(Alignment.Center).offset(y=5.dp),fontSize=8.sp,color=white)
        }
        Box(Modifier.width(.5.dp).height(24.dp).background(Color.White.copy(alpha=.18f)))
        PlayerDeckButton(null,if(autoPlay) "Autoplay on" else "Turn autoplay on",autoPlay,{onAutoPlay(!autoPlay)},Modifier.weight(1f).fillMaxHeight(),white)
       }
       PlayerSectionButton(Symbol.Queue,"Toggle queue",lyrics == null,onCloseQueue,white)
      }
      Text(outputName,Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall.copy(fontSize=12.sp),color=muted.copy(alpha=.56f), maxLines=1, overflow=TextOverflow.Ellipsis)
     }
  }
  }
 }
}

/** True frosted circle (spec §5.4): translucent fill + vertical rim gradient. */
private fun Modifier.frostedCircle(fill: Color = Color.White.copy(alpha = .14f)): Modifier =
    background(fill, CircleShape).border(0.75.dp,
        Brush.verticalGradient(listOf(Color.White.copy(alpha = .35f), Color.White.copy(alpha = .08f))), CircleShape)

@Composable
private fun Modifier.frostedDeck(shape: RoundedCornerShape = RoundedCornerShape(999.dp)): Modifier =
    shadow(8.dp,shape,clip=false).clip(shape).background(Color.White.copy(alpha=.14f))
        .border(.75.dp, Brush.verticalGradient(listOf(Color.White.copy(.35f),Color.White.copy(.10f),Color.White.copy(.22f))),shape)

@Composable
private fun PlayerSectionButton(symbol: Symbol,label: String,active: Boolean,onClick: ()->Unit,tint: Color) {
    val shape=RoundedCornerShape(10.dp)
    val button = if (active) Modifier.size(44.dp).clip(shape)
        .background(Color.White.copy(.24f),shape)
        .border(.75.dp,Brush.verticalGradient(listOf(Color.White.copy(.36f),Color.White.copy(.10f),Color.White.copy(.22f))),shape)
        else Modifier.size(44.dp)
    Box(button.clickable(onClick=onClick).semantics { contentDescription=label },contentAlignment=Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides if(active) Color.White else tint.copy(alpha=.78f)) { Glyph(symbol,Modifier.size(22.dp)) }
    }
}

@Composable
private fun PlayerDeckButton(symbol: Symbol?,label: String,active: Boolean,onClick: ()->Unit,modifier: Modifier,tint: Color) {
    val shape=RoundedCornerShape(10.dp)
    val infinity = symbol == null
    // Active fill is flush to the slot edges; the capsule's own clip shapes it.
    Box(modifier
        .background(if (active) Color(0xFFE3C57E).copy(.22f) else Color.Transparent)
        .clickable(onClick=onClick).semantics { contentDescription=label },contentAlignment=Alignment.Center) {
        CompositionLocalProvider(LocalContentColor provides if(active) Color(0xFFE3C57E) else tint) {
            if(infinity) InfinityGlyph(Modifier.size(20.dp)) else PlayerDeckGlyph(requireNotNull(symbol),Modifier.size(20.dp))
        }
    }
}

@Composable
private fun InfinityGlyph(modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val path=androidx.compose.ui.graphics.Path().apply {
            moveTo(size.width*.08f,size.height*.5f)
            cubicTo(size.width*.22f,size.height*.12f,size.width*.36f,size.height*.12f,size.width*.5f,size.height*.5f)
            cubicTo(size.width*.64f,size.height*.88f,size.width*.78f,size.height*.88f,size.width*.92f,size.height*.5f)
            cubicTo(size.width*.78f,size.height*.12f,size.width*.64f,size.height*.12f,size.width*.5f,size.height*.5f)
            cubicTo(size.width*.36f,size.height*.88f,size.width*.22f,size.height*.88f,size.width*.08f,size.height*.5f)
        }
        drawPath(path,Color.White,style=androidx.compose.ui.graphics.drawscope.Stroke(
            width=1.8.dp.toPx(),cap=androidx.compose.ui.graphics.StrokeCap.Round,join=androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

@Composable
private fun PlayerDeckGlyph(symbol: Symbol, modifier: Modifier = Modifier) {
    val color=LocalContentColor.current
    Canvas(modifier) {
        val w=size.width; val h=size.height
        val stroke=androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx(),
            cap=androidx.compose.ui.graphics.StrokeCap.Round,join=androidx.compose.ui.graphics.StrokeJoin.Round)
        val p=androidx.compose.ui.graphics.Path()
        if(symbol==Symbol.Shuffle) {
            p.moveTo(w*.12f,h*.28f);p.cubicTo(w*.38f,h*.28f,w*.6f,h*.72f,w*.88f,h*.72f)
            p.moveTo(w*.12f,h*.72f);p.cubicTo(w*.38f,h*.72f,w*.6f,h*.28f,w*.88f,h*.28f)
            drawPath(p,color,style=stroke)
            drawLine(color,Offset(w*.72f,h*.56f),Offset(w*.88f,h*.72f),stroke.width,cap=stroke.cap)
            drawLine(color,Offset(w*.88f,h*.72f),Offset(w*.72f,h*.88f),stroke.width,cap=stroke.cap)
            drawLine(color,Offset(w*.72f,h*.12f),Offset(w*.88f,h*.28f),stroke.width,cap=stroke.cap)
            drawLine(color,Offset(w*.88f,h*.28f),Offset(w*.72f,h*.44f),stroke.width,cap=stroke.cap)
        } else {
            p.moveTo(w*.2f,h*.36f);p.lineTo(w*.78f,h*.36f);p.lineTo(w*.78f,h*.2f)
            p.moveTo(w*.78f,h*.36f);p.lineTo(w*.92f,h*.5f);p.lineTo(w*.78f,h*.64f)
            p.moveTo(w*.8f,h*.64f);p.lineTo(w*.22f,h*.64f);p.lineTo(w*.22f,h*.8f)
            p.moveTo(w*.22f,h*.64f);p.lineTo(w*.08f,h*.5f);p.lineTo(w*.22f,h*.36f)
            drawPath(p,color,style=stroke)
        }
    }
}

/** Queue list edge fade: subtle 18dp top (scrolled) + 48dp bottom DstIn mask, no solid overlays. */
private fun Modifier.queueEdgeFade(showTop: Boolean) = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
  val top = androidx.compose.ui.geometry.Size(size.width, 18.dp.toPx())
  val bottom = androidx.compose.ui.geometry.Size(size.width, 48.dp.toPx())
  val start = Offset(0f, size.height - bottom.height)
  val fadeIn = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = 0f, endY = top.height)
  val fadeOut = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = start.y, endY = size.height)
  onDrawWithContent {
   drawContent()
    if (showTop) drawRect(fadeIn, size = top, blendMode = BlendMode.DstIn)
   drawRect(fadeOut, topLeft = start, size = bottom, blendMode = BlendMode.DstIn)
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

@Composable
private fun LyricsTimingControls(timing: LyricsTiming, spanMs: Long, update: (LyricsTiming) -> Unit) {
 Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha=.07f), RoundedCornerShape(18.dp)).padding(12.dp)) {
  Row(verticalAlignment=Alignment.CenterVertically) {
   Text("Lyrics timing", Modifier.weight(1f), color=Color.White, style=MaterialTheme.typography.titleMedium)
   TextButton(onClick={ update(LyricsTiming()) }) { Text("Reset", color=Color.White) }
  }
  TimingSteps("Delay", timing.delayMs.toLong(), timing, update, timing::stepDelay)
  if (spanMs > 0) TimingSteps("Duration", timing.durationChangeMs(spanMs), timing, update) {
   timing.stepDuration(it, spanMs)
  }
  Text("Positive delay shows lyrics later. Increase duration if lyrics gradually run ahead.",style=MaterialTheme.typography.bodySmall,color=Color.White.copy(alpha=.72f))
 }
}

@Composable
private fun TimingSteps(label: String, valueMs: Long, timing: LyricsTiming, update: (LyricsTiming) -> Unit, step: (Int) -> LyricsTiming) {
 Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically) {
  Column(Modifier.weight(1f)) {
   Text(label, color=Color.White, style=MaterialTheme.typography.labelLarge)
   Text("%+.1f s".format(valueMs / 1000.0), color=Color.White, style=MaterialTheme.typography.bodyMedium)
  }
  for (direction in listOf(-1, 1)) {
   val delta = "%+.1f s".format(direction * LyricsTiming.STEP_MS / 1000.0)
   TextButton(onClick={ update(step(direction)) }, enabled=step(direction) != timing,
    modifier=Modifier.semantics { contentDescription = label + " " + delta },
    colors=ButtonDefaults.textButtonColors(contentColor=Color.White)) {
    Text(delta)
   }
  }
 }
}
