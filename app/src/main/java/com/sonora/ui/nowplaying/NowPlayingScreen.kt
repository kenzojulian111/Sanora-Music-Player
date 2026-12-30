package com.sonora.ui.nowplaying

import androidx.compose.ui.res.stringResource
import com.sonora.R
import android.content.Context
import androidx.core.view.WindowCompat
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
import com.sonora.ui.components.FloatingMenuState
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import com.sonora.ui.glass.*
import com.sonora.ui.replay.ReplayIdentity
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.RectangleShape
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
import com.sonora.ui.theme.SonoraMotion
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
@Composable internal fun NowPlayingScreen(p: PlaybackState,track: Track?,signal: AudioSignalPathDiagnostics,
 liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,motion: PlayerSheetMotion,onToggle: ()->Unit,onSeek: (Long)->Unit,
 onNext: ()->Unit,onPrevious: ()->Unit,onRepeat: ()->Unit,onShuffle: ()->Unit,onBackend: (OutputBackend)->Unit,onQueue: (Int)->Unit,queueTracks: List<Track>,
 onMoveQueue: (Int,Int)->Unit = {_,_->},autoPlay: Boolean = false,onAutoPlay: (Boolean)->Unit = {},
 dynamicArtworkTint: Boolean = true,showTechnicalSpecs: Boolean = true,showReplayGainInfo: Boolean = false, thumbnail: android.graphics.Bitmap? = null,
 positionMs: () -> Long = { p.positionMs },
 theme: PlayerTheme = PlayerTheme.Default, onTheme: (PlayerTheme) -> Unit = {},
 offlineShuffleMode: OfflineShuffleMode = OfflineShuffleMode.RANDOM,
 direction: Int = 1,
 menuLinks: PlayerMenuLinks = PlayerMenuLinks(),
 lyricIdentity: ReplayIdentity? = null,
) {
 val host = androidx.activity.compose.LocalActivity.current
 val context = LocalContext.current.applicationContext
 val configuration = androidx.compose.ui.platform.LocalConfiguration.current
 val landscape = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
 var rotated by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
 DisposableEffect(host) {
  val bars = host?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
  val lightNavigation = bars?.isAppearanceLightNavigationBars
  bars?.isAppearanceLightNavigationBars = false
  onDispose {
   if (lightNavigation != null) bars.isAppearanceLightNavigationBars = lightNavigation
   if (rotated && host != null && !host.isChangingConfigurations) {
    host.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
   }
  }
 }
 var styles by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
 val reducedMenuMotion = rememberUpdatedState(com.sonora.ui.theme.rememberReduceMotionEnabled())
 // A song change removes the overlay and cancels any pending exit action for its previous owner.
 val menu = remember(p.currentId, track?.id) { FloatingMenuState { reducedMenuMotion.value } }
 val moreActions = menu.mounted
 val menuBackdrop = rememberGlassCapture(moreActions)
 var songInfo by remember(p.currentId) { mutableStateOf(false) }
 val videoNotice = remember(track) {
  when {
   track?.isYtmMusicVideo() == true -> null
   track?.isDownloaded != true && track?.uri?.substringBefore(":") in setOf("ytm", "addon", "drive", "qobuz", "http", "https") -> "Audio-only track"
   else -> "No video stream for local track"
  }
 }
 var fullscreen by remember(theme, p.currentId) { mutableStateOf(false) }
 val bitmap = key(p.currentId) { rememberCoverBitmap(track, if (theme == PlayerTheme.Cassette) 512 else 600) } ?: thumbnail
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
  GlassAlertDialog(onDismissRequest={editing=null},title={Text(entry.token)},text={OutlinedTextField(kana,{kana=it.take(80)},label={Text("Kana for this song")})},
   confirmButton={TextButton({save(false)}, enabled=kana.isNotBlank() && kana.all {it in 'ぁ'..'ん'||it in 'ァ'..'ン'||it=='ー'||it.code in 0x4E00..0x9FFF}) { Text("Save") }},
   dismissButton={TextButton({if(entry.kana.isEmpty()) editing=null else save(true)}) { Text(if(entry.kana.isEmpty()) "Cancel" else "Reset") }})
 }
 var providers by remember(p.currentId) { mutableStateOf(false) }
 var manual by remember(p.currentId) { mutableStateOf(false) }
 val store = remember(context) { LyricsOverrideStore(context) }
 val overrideMeta = remember(track?.id, revision) { track?.id?.let(store::meta) }
 val pinned = overrideMeta?.let { it.isManual || it.isNone } == true
 val defaultTitle = remember(track?.title, track?.artist, track?.albumArtist, track?.album) { track?.lyricsSearchTitle().orEmpty() }
 val titleKey = "searchTitle:" + track?.id
 var savedTitle by remember(titleKey, defaultTitle) { mutableStateOf(prefs.getString(titleKey, null) ?: defaultTitle) }
 var request by remember(p.currentId) { mutableStateOf<LyricsRequest?>(null) }
 var failed by remember(p.currentId) { mutableStateOf<LyricsRequest?>(null) }
 var lyrics by remember(p.currentId) { mutableStateOf(OfflineLyrics()) }
 var stored by remember(p.currentId) { mutableStateOf(emptySet<String>()) }
 LaunchedEffect(track?.id, track?.lyrics, track?.artist, track?.album, track?.durationMs, defaultTitle, request, mode, revision) {
  if (track == null) return@LaunchedEffect
  val pending = request
  val saved = prefs.getString(track.id, null)
  val savedSource = LyricsSource.entries.find { it.id == saved }
  val lookup = LyricsLookup(
   title = pending?.title ?: savedTitle,
   durationMs = track.durationMs,
   artist = track.artist.trim(),
   album = track.album.trim(),
   isCover = detectCover(track.title),
   extractedOriginalArtist = extractOriginalArtist(track.title, track.artist),
  )
  try {
   val selected = db.prepareLyrics(store, track, mode=="Romaji", mode=="Furigana")
   if (selected != null) {
    lyrics = selected
    stored = emptySet()
    return@LaunchedEffect
   }
   stored = db.cachedProviderIds(track.id).toSet()
   val loaded = when {
    pending?.source != null -> db.loadLyrics(track, pending.source, true, mode=="Romaji", pending.refresh, mode=="Furigana", lookup, store=store)
    pending == null && savedSource != null && savedSource.id in stored ->
     db.loadLyrics(track, savedSource, false, mode=="Romaji", false, mode=="Furigana", lookup, store=store)
    else -> db.loadLyricsAuto(track, mode=="Romaji", mode=="Furigana", refresh=pending != null, lookup=lookup, store=store)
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
   else if (!pinned && lyrics.lines.isEmpty()) {
    lyrics = withContext(Dispatchers.Default) { OfflineLyrics(lines = lyricLines(track.lyrics.orEmpty())) }
   }
  }
  request = null
 }
 val timingKey = lyrics.source.id + ":" + track?.id
 val originMs = if (pinned) 0L else track?.lyricOrigin(lyrics.source) ?: 0L
 val spanMs = remember(lyrics.lines, originMs) { lyricSpanMs(lyrics.lines, originMs) }
 var timing by remember(timingKey, revision) {
  val original = LyricsTiming.read(prefs, timingKey)
  val delay = track?.id?.let { store.offsetMs(it, original.delayMs.toLong()) } ?: 0L
  mutableStateOf(original.copy(delayMs=delay.toInt()))
 }
 // Delay is baked into the lyric cues below (timing.applyTo), so the
  // position offset stays zero: active line, word sweep, tap-to-seek and
  // the frame clock all read the same delayed timeline.
  val offsetMs = 0L
 var showTiming by remember(timingKey) { mutableStateOf(false) }
 if (songInfo && track != null) PlayerSongInfo(track) { songInfo = false }
 if (showTiming) GlassModalSheet({ showTiming=false }) {
  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp)) {
   LyricsTimingControls(timing, spanMs) {
    timing = it
    it.copy(delayMs=0).save(prefs, timingKey)
    track?.id?.let { id -> store.setOffsetMs(id, offsetMs = timing.delayMs.toLong()) }
   }
  }
 }
 if (manual && track != null) key(track.id) {
  LyricsOverrideSheet(track, savedTitle, pinned, { manual=false }, { manual=false; providers=true }) { raw, source ->
   db.replaceLyrics(store, track.id, raw, source)
   prefs.edit { remove(track.id); remove(titleKey) }
   savedTitle = defaultTitle
   lyrics = OfflineLyrics()
   request = null
   failed = null
   manual = false
   revision++
  }
 }
 if (providers) GlassModalSheet({ providers=false;request=null }, showHandle = false) {
  Column(Modifier.fillMaxWidth()
   .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal=22.dp,vertical=12.dp)) {
   Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom=18.dp).size(36.dp,4.dp).background(Color.White.copy(alpha=.45f),CircleShape))
   Text("Lyrics provider", style=MaterialTheme.typography.headlineSmall, color=Color.White)
   var title by remember(savedTitle) { mutableStateOf(savedTitle) }
   TextButton(onClick = { providers=false; manual=true }, enabled = request == null) { Text(stringResource(R.string.import_lrc)) }
   val query = title.trim()
   val busy = request != null
   val canSearch = !busy && track != null && query.isNotEmpty()
   fun search(source: LyricsSource?, refresh: Boolean) {
    failed = null
    request = LyricsRequest(source, query, refresh)
   }
   OutlinedTextField(title, { title=it.take(256); failed=null },
    modifier=Modifier.fillMaxWidth().padding(top=12.dp), singleLine=true, enabled=!busy,
    label={ Text(stringResource(R.string.song_title)) }, shape=RoundedCornerShape(16.dp))
   Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
    .clickable(enabled=canSearch) { search(null, true) }
    .heightIn(min=64.dp).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
    Glyph(Symbol.Search)
    Column(Modifier.weight(1f).padding(start=12.dp)) {
     Text(stringResource(R.string.match_duration),style=MaterialTheme.typography.titleMedium,color=Color.White)
     Text(when {
      busy && request?.source == null -> stringResource(R.string.finding_lyrics)
      failed != null && failed?.source == null -> stringResource(R.string.edit_title)
      else -> stringResource(R.string.refresh_lyrics)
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
    if (source == LyricsSource.Unison && !available) return@forEach
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
     .background(if(selected) Color.White.copy(alpha=.1f) else Color.Transparent)
     .selectable(selected, enabled=!busy && track!=null && available && (!searchesTitle || canSearch), role=Role.RadioButton) {
      search(source, changed)
     }.heightIn(min=64.dp).padding(horizontal=12.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
     RadioButton(selected,onClick=null,colors=RadioButtonDefaults.colors(selectedColor=Color.White,unselectedColor=Color.White.copy(alpha=.55f)))
     Column(Modifier.weight(1f).padding(start=12.dp)) {
      Text(source.label,style=MaterialTheme.typography.titleMedium,color=Color.White)
      Text(when {
       request?.source==source -> stringResource(R.string.loading_lyrics)
       failed?.source==source && source.id in stored -> stringResource(R.string.saved_lyrics)
       failed?.source==source -> stringResource(R.string.retry_lyrics)
       changed && query.isNotEmpty() -> stringResource(R.string.search_title)
       source == LyricsSource.Unison && !available -> stringResource(R.string.needs_artist)
       selected -> when {
        lyrics.hasTrueWordSync -> "Current provider · Word sync"
        lyrics.synced -> "Current provider · Line sync"
        else -> "Current provider · Plain text"
       }
       !available -> stringResource(R.string.not_found_lyrics)
       source.id in stored || source==LyricsSource.Local -> stringResource(R.string.use_lyrics)
       else -> stringResource(R.string.fetch_lyrics)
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
 val selection = remember(p.currentId, track?.id, lyrics.source, lines) { LyricSelectionState() }
 val active by remember(lines, lyrics.synced, positionMs, offsetMs) {
  activeLyricIndex(lines, lyrics.synced, positionMs, offsetMs)
 }
 val white=Color(0xFFF9F8FC);val muted=white.copy(alpha=if (theme == PlayerTheme.Vinyl || theme == PlayerTheme.Cassette) .84f else .65f)
 val reducedMotion = reducedMenuMotion.value
 // The timing sheet intentionally keeps the player "visible": lyrics must
  // keep following and reacting live behind it while delay/duration change.
  val playerVisible = !selection.preview && !styles && !moreActions && !songInfo && !manual && !providers && editing == null
 val loopsEnabled = com.sonora.ui.theme.rememberLoopEnabled(p.playing && playerVisible && section == 0)
 val moving = loopsEnabled && !p.buffering
 val reducedLyricsMotion = LocalPersistentLyricsControls.current
 val dismiss = motion::close
 androidx.activity.compose.BackHandler {
  when {
   selection.preview -> selection.preview = false
   selection.selecting -> selection.cancel()
   section != 0 -> section = 0
   else -> dismiss()
  }
 }
 // The header can collapse the player even when synced lyrics are mid-song.
 // Leave gestures in the scrolling area to the list and its nested scroll connection.
 VideoFullscreenEffect(fullscreen) { fullscreen = false }
 val dragHandle = if (selection.selecting) Modifier else Modifier.playerSheetGestures(motion) { true }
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
 CompositionLocalProvider(LocalContentColor provides white,
  com.sonora.ui.components.LocalGlassAmbient provides palette.accent.copy(.13f)) {
 CompositionLocalProvider(LocalSkipDirection provides direction, com.sonora.ui.theme.LocalActiveTrack provides p.currentId,
  com.sonora.ui.theme.LocalMotionActive provides (playerVisible && com.sonora.ui.theme.LocalMotionActive.current)) {
 Box(Modifier.fillMaxSize().then(if (fullscreen || selection.selecting) Modifier else Modifier.nestedScroll(sheetScrollConnection).playerSheetGestures(motion))
  .onSizeChanged { motion.height = it.height.coerceAtLeast(1).toFloat() }.graphicsLayer {
  val progress = motion.progress
  translationY = (1f - progress) * motion.travel
  alpha = playerFade(progress, 0f, if (reducedMotion || section != 0 || theme == PlayerTheme.Video) .25f else .08f)
  shape=RoundedCornerShape(28.dp * (1f - progress))
  clip=true
 }.then(if (moreActions || selection.preview) Modifier.clearAndSetSemantics { } else Modifier)
  .then(if (menuBackdrop != null) Modifier.layerBackdrop(menuBackdrop) else Modifier)) {
  val showBackdrop = theme != PlayerTheme.Cassette || section == 1 || section == 3
  val artLayer = rememberGlassCapture(showBackdrop)
  if (showBackdrop) {
   PlayerBackdrop(artwork, Modifier.fillMaxSize().then(if (artLayer != null) Modifier.layerBackdrop(artLayer) else Modifier)
    .graphicsLayer { alpha = motion.progress },
   lyrics = section == 1, portraitPoster = theme == PlayerTheme.Poster && !landscape && section != 1 && section != 3,
   drift = if (theme != PlayerTheme.Default || !moving) null else {
    { kotlin.math.sin(positionMs() * Math.PI / 16000.0).toFloat() * motion.progress }
   })
  }
  CompositionLocalProvider(LocalSonoraBackdropLayer provides artLayer) {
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
   if(page==3 || page==1) QueueCanvas(p,track,queueTracks,liked,onFavorite,menu,onSeek,onToggle,onPrevious,onNext,onShuffle,onRepeat,onQueue,onMoveQueue,autoPlay,onAutoPlay,{section=if(page==1) 0 else 1},{section=if(page==3) 0 else 3},white,muted,dragHandle,if(page==1) lines else null,if (selection.selecting) -1 else active,positionMs,{ innerListAtTop = it },signal.outputName(),
    lyrics,mode,{ mode=modes[(modes.indexOf(mode)+1)%3]; prefs.edit { putString("readingMode",mode) } },{ token -> track?.id?.let { id -> editorScope.launch { val entries=db.readings(id); if(p.currentId==id) editing=entries.find {it.token==token} ?: ReadingOverride(id,token,"") } } },{failed=null;manual=true},manual || providers || styles || moreActions || showTiming || editing != null,offlineShuffleMode,
    selection=selection, offsetMs=offsetMs, lyricCredit=when {
     overrideMeta?.sourceId?.startsWith("local:") == true -> "Imported lyrics"
     overrideMeta?.isManual == true -> "LRCLIB · Manual selection"
     else -> null
    })
   else {
   val scroll = rememberScrollState()
   val videoLayout = layout == PlayerTheme.Video
   val videoEngine = if (videoLayout && theme == layout && videoNotice == null && section != 1 && section != 3) {
    com.sonora.playback.PlaybackRuntime.musicVideo.collectAsStateWithLifecycle().value?.takeIf { it.videoId == p.currentId?.removePrefix("ytm:") }
   } else null
   val videoState = key(videoEngine) { videoEngine?.presentation?.collectAsStateWithLifecycle()?.value }
   val immersiveTape = layout == PlayerTheme.Cassette && landscape && configuration.screenWidthDp >= 540
   val gestures = Modifier.playerSheetGestures(motion) { !scroll.canScrollBackward }
   BoxWithConstraints(Modifier.fillMaxSize().then(when {
    fullscreen -> Modifier
    immersiveTape -> gestures
    else -> gestures.navigationBarsPadding().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
   })) {
   val wide = maxWidth > maxHeight && maxWidth >= 540.dp
   val wideVinyl = wide && (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette)
   val cassette = layout == PlayerTheme.Cassette && !wide
   val poster = layout == PlayerTheme.Poster
   val rail = !videoLayout && layout != PlayerTheme.Default && maxWidth >= 300.dp
   val widePoster = wide && poster
   val wideDefault = wide && layout == PlayerTheme.Default
   val curved = poster && (rail || wide)
   val pane = if (wide && !videoLayout) minOf(maxWidth * (if (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) .52f else .46f), maxWidth - 320.dp) else maxWidth
   val hero = if (wide) maxHeight else if (poster) maxHeight * .49f else if (layout == PlayerTheme.Cassette) (maxHeight * 0.435f + maxWidth * 0.39f + 12.dp).coerceAtMost(maxHeight * 0.68f) else if (layout == PlayerTheme.Vinyl) minOf(maxWidth * 1.28f, maxHeight * .63f) else (maxHeight - 416.dp).coerceIn(220.dp, maxOf(220.dp, maxWidth * 1.16f))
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
    val playingFrom = if (videoLayout && videoNotice == null) "Playing from Music videos" else "Playing from " + p.album.ifBlank {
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
   val hiResNow = track?.isHiRes == true || signal.source?.let {
    isHiResFlac(it.mimeType, it.bitsPerSample, it.sampleRate)
   } == true
   val cover: @Composable () -> Unit = {
    // Artwork breath (spec §8.2): full size playing, eased down paused.
    val breathScale by animateFloatAsState(if (p.playing) 1f else .935f,
     if (reducedMotion) androidx.compose.animation.core.snap() else SonoraMotion.GlassGlide, label = "artwork breath")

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
     if (hiResNow) HiResMark(Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 84.dp).then(controls))
     // Keep drawing and hit testing in artwork coordinates, above the sharp cover.
     PosterCurvedSeekbar(p.currentId, p.durationMs, positionMs, onSeek, Modifier.matchParentSize().then(controls), artSeamPath, wide)
       } else if (poster) Box(Modifier.width(pane).height(hero)) {
        if (hiResNow) HiResMark(Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 84.dp).then(controls))
       } else if (layout == PlayerTheme.Cassette && !wide) Spacer(Modifier.width(pane).height(hero))
       else Box(Modifier.width(pane).height(hero)) {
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
      } else {
       // Keep the image square while the visible crop morphs from the dock into the hero.
       PlayerCover(bitmap, Modifier.matchParentSize().wrapContentSize(unbounded = true).size(side).graphicsLayer {
        val mini = motion.miniCover
        val t = if (mini.isEmpty || reducedMotion) 1f else motion.progress
        val start = mini.width / size.width.coerceAtLeast(1f)
        shadowElevation = (3f + 15f * ((breathScale - .935f) / .065f).coerceIn(0f, 1f)).dp.toPx() * t
        shape = RoundedCornerShape(18.dp)
        val zoom = lerp(start, breathScale, t)
        scaleX = zoom / lerp(start / widthFraction, 1f, t)
        scaleY = zoom / lerp(start / heightFraction, 1f, t)
       })
      }
      if (hiResNow && layout == PlayerTheme.Video) HiResMark(
       Modifier.align(Alignment.TopEnd).padding(end = 16.dp, top = 84.dp).then(controls)
      )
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
     PlayerMenuAnchor(menu) { show ->
      PlayerGlassCircleButton(show, stringResource(R.string.menu_track_options), white) { Glyph(Symbol.More,Modifier.size(21.dp)) }
     }
   }
   val transport: @Composable () -> Unit = {
      Row(Modifier.padding(horizontal=4.dp, vertical=2.dp),
       verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(4.dp)) {
       SkipButton(Symbol.Previous, onPrevious, 27.dp)
       PlayPauseButton(p.playing, onToggle, Modifier, 34.dp)
       SkipButton(Symbol.Next, onNext, 27.dp)
      }
   }
   val posterRail: @Composable () -> Unit = {
    Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
     RailAction(Symbol.Album,"Player layout",{styles=true},size=42.dp)
     PlayerMenuAnchor(menu) { show ->
      RailAction(Symbol.More, stringResource(R.string.menu_track_options), show, size=42.dp)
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
       PlayerMenuAnchor(menu) { show ->
        RailAction(Symbol.More, stringResource(R.string.menu_track_options), show, size = buttonSize, iconSize = iconSize)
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
    val panelSize = if (videoLayout) Modifier.fillMaxHeight() else if (widePoster) Modifier.fillMaxHeight().verticalScroll(scroll)
     else Modifier.heightIn(min=deck.coerceAtLeast(0.dp))
    Column(Modifier.fillMaxWidth().then(panelSize).then(controls)

      .padding(horizontal=if (poster) 20.dp else if (wide || layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) 16.dp else 28.dp)
     .padding(bottom=if (widePoster) 2.dp else 8.dp),verticalArrangement=Arrangement.SpaceBetween) {
    val source=signal.source
    val format=if(source!=null && source.sampleRate>0) buildList {
      add(if (videoLayout) videoAudioCodec(source.mimeType) else source.mimeType?.substringAfter('/')?.uppercase() ?: "Audio");source.bitsPerSample?.let {add("$it-bit")};add(rateLabel(source.sampleRate) + if (source.sampleRate % 1000 == 0) ".0 kHz" else " kHz")
     (videoState?.audioKbps?.toLong() ?: track?.bitrate)?.let {add("$it kbps")};add(when(source.channels) {1->"Mono";2->"Stereo";else->"${source.channels}ch"})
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
     Row(Modifier.fillMaxWidth().padding(end = if (!wide && rail && !poster) 56.dp else 0.dp)
      .padding(vertical=if (wide) 0.dp else 6.dp), verticalAlignment=Alignment.CenterVertically) {
     PlayerCredits(p.title, p.artist, Modifier.weight(1f).padding(end=8.dp), direction) { title, artist ->
       Column {
        val reveal = if (poster && !reducedMotion) rememberPosterReveal() else null
        var titleOverflow by remember(title) { mutableStateOf(false) }
         Text(title, Modifier.then(if(videoLayout) Modifier.videoTitleFade() else if(titleOverflow) Modifier.textRightEdgeFade() else Modifier).posterLine(reveal, false)
          .then(if (moving) Modifier.basicMarquee() else Modifier),
          style=if (poster && !wide) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold,
            fontSize=if (poster) 21.sp else if (wideVinyl || layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) 22.sp else 20.sp,
           maxLines=1, color=white,
          onTextLayout={ titleOverflow=it.didOverflowWidth })
        Text(artist, Modifier.posterLine(reveal, true).then(if (moving) Modifier.basicMarquee(initialDelayMillis=2400) else Modifier), style=MaterialTheme.typography.titleMedium,
        fontSize=if (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette || poster) 14.sp else 18.sp, fontWeight=FontWeight.Medium, maxLines=1, color=muted)
        if (poster || layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette) {
         Text(playingFrom, Modifier.padding(top=2.dp),
          style=MaterialTheme.typography.labelMedium, color=muted.copy(alpha=.78f), maxLines=1, overflow=TextOverflow.Ellipsis)
        }
      }
     }
     if ((!wide || videoLayout) && !rail && !poster) { favorite(); more() }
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
       // Portrait Poster only: the elapsed label is drawn 8dp below the
        // curve's left end (leftY = .47 * availableHeight in portrait) and
        // is ~20dp tall. Keep the title at least 22dp below that label's
        // bottom edge instead of the old fixed 16dp below the curve point,
        // which put the title inside the timestamp's own box.
        val metadataDy = ((availableHeight * .47f + 8.dp + 20.dp + 22.dp) - panelTop).coerceAtLeast(28.dp)
        // Specs -> lyrics breathing room, gently clamped on short screens.
        val lyricsGap = (availableHeight * .02f).coerceIn(12.dp, 20.dp)
       val railDy = ((availableHeight * .39f + 12.dp) - panelTop).coerceAtLeast(0.dp)
       Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.Top) {
       // Left column matches the rail's 292dp (6 x 42dp buttons + 8dp gaps):
        // title block centred on the "..." button, lyrics top-aligned with
        // the pause button, so text and rail read as one grid.
        Box(Modifier.weight(1f).height(292.dp).padding(end=12.dp)) {
         Column(Modifier.align(Alignment.TopStart).fillMaxSize()) {
           // The flexible space lives ABOVE the metadata block (below the
           // curve/timestamp), never between metadata and lyrics.
           Spacer(Modifier.height(metadataDy))
          metadata()
          specs()
          replayGain()
          Spacer(Modifier.height(lyricsGap))
          posterLyrics(Modifier.fillMaxWidth())
         }
        }
       Box(Modifier.padding(top = railDy)) { posterRail() }
      }
      Spacer(Modifier.height(10.dp))
     } else {
      if (!(layout == PlayerTheme.Cassette && !wide)) {
       specs()
       replayGain()
      }
      metadata()
     }
     if (!widePoster) Column {
       if (layout == PlayerTheme.Cassette && !wide && showTechnicalSpecs) {
        Text(
         format,
         Modifier.fillMaxWidth().clickable { section = 2 }.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
         style = MaterialTheme.typography.labelSmall,
         color = white.copy(alpha = .62f),
         textAlign = TextAlign.Center,
         maxLines = 1,
         overflow = TextOverflow.Ellipsis,
        )
        replayGain()
       }
       if(!curved && (lines.isNotEmpty() || (rail && (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette)))) {
         Row(Modifier.fillMaxWidth().padding(end=if (rail && !poster) 68.dp else 0.dp).clickable { section=1 }
        .padding(vertical=if (wide) 6.dp else 10.dp), verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("\u266a", color=muted, style=MaterialTheme.typography.bodyMedium)
        PlayerLyricPreview(lines.getOrNull(active)?.text?.takeIf { it.isNotBlank() } ?: "Lyrics", muted, Modifier.weight(1f))
        Text("\u203a", color=muted, style=MaterialTheme.typography.bodyMedium)
       }
      }
       if (wide && !rail && !videoLayout) {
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
    if ((!wide || videoLayout) && !rail) Row(Modifier.fillMaxWidth().padding(horizontal=10.dp, vertical=4.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
     SkipButton(Symbol.Previous, onPrevious, 34.dp, Modifier.size(58.dp))
     PlayPauseButton(p.playing, onToggle, Modifier.size(72.dp), 48.dp)
     SkipButton(Symbol.Next, onNext, 34.dp, Modifier.size(58.dp))
    }
     if ((layout != PlayerTheme.Vinyl && layout != PlayerTheme.Cassette) || (signal.observedUsb() && !wideVinyl)) Box { HardwareVolume(compact=widePoster) }
    Column(Modifier.fillMaxWidth().padding(bottom=if (widePoster) 0.dp else 12.dp),
     verticalArrangement=Arrangement.spacedBy(if (widePoster) 0.dp else 10.dp)) {
     Row(Modifier.fillMaxWidth().padding(top=if (wide) 0.dp else 4.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
      Box(Modifier.weight(1f), contentAlignment=Alignment.Center) { SymbolButton(Symbol.Lyrics,"Synchronized lyrics",{section=1}) }
      Box(Modifier.weight(1f), contentAlignment=Alignment.Center) {
       IconButton(onClick={section=4}, modifier=Modifier.semantics { contentDescription="Audio output" }) { OutputRingGlyph() }
      }
      Box(Modifier.weight(1f), contentAlignment=Alignment.Center) { SymbolButton(Symbol.Queue,"Up Next queue",{section=3}) }
     }
     val outputLabel = if (signal.hasObservedOutput()) signal.outputName() else "• Output unverified"
     Text(if (videoEngine != null) "$outputLabel · Media3 (not Direct USB)" else outputLabel, Modifier.align(Alignment.CenterHorizontally).clickable { section=4 }.padding(horizontal=8.dp),
      style=MaterialTheme.typography.labelSmall, color=muted, maxLines=1, overflow=TextOverflow.Ellipsis)
    }
    if (p.buffering) {
     if (loopsEnabled) LinearProgressIndicator(Modifier.fillMaxWidth())
     else Spacer(Modifier.fillMaxWidth().height(4.dp).progressSemantics().background(muted))
    }
    p.error?.let {Text(it,color=Color(0xFFFFA4A4))}
   }
   }
    val railButtons: @Composable () -> Unit = {
     val badge = hiResNow && layout == PlayerTheme.Vinyl
     val spacing = if (wide) ((availableHeight - (if (badge) 284.dp else 252.dp)) / 5).coerceIn(0.dp, 8.dp) else 8.dp
     Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(spacing)) {
      if (badge) HiResMark(Modifier.align(Alignment.End))
      RailAction(Symbol.Album, "Player layout", { styles = true }, size = 42.dp)
      PlayerMenuAnchor(menu) { show ->
       RailAction(Symbol.More, stringResource(R.string.menu_track_options), show, size = 42.dp)
      }
      RailAction(Symbol.Star, if (liked) "Remove from liked music" else "Like track", onFavorite,
                 if (liked) Color(0xFFE3C57E) else white, size = 42.dp, liked = liked)
      RailAction(Symbol.Previous, "Previous track", onPrevious, size = 42.dp)
      RailAction(if (p.playing) Symbol.Pause else Symbol.Play, if (p.playing) "Pause playback" else "Start playback", onToggle, size = 42.dp)
      RailAction(Symbol.Next, "Next track", onNext, size = 42.dp)
     }
    }
    if (videoLayout) {
     VideoModeSurface(videoEngine, videoState, bitmap, p, videoNotice, fullscreen, { fullscreen = it },
      onToggle, positionMs, onSeek, scroll, panel)
    } else if (wide && layout == PlayerTheme.Cassette) {
     val specLine = signal.source?.takeIf { it.sampleRate > 0 }?.let { s ->
      buildList {
       add(s.mimeType?.substringAfter('/')?.uppercase() ?: "Audio")
       s.bitsPerSample?.let { add("$it-bit") }
       add(rateLabel(s.sampleRate) + if (s.sampleRate % 1000 == 0) ".0 kHz" else " kHz")
      }.joinToString(" · ")
     } ?: track?.formatLabel() ?: "Format unavailable"
     CassetteLandscapeDeck(
      title = p.title,
      artist = p.artist,
      specLine = specLine,
      cover = bitmap,
      wash = artwork.wash,
      accent = palette.accent,
      playing = p.playing && !p.buffering && !styles && section == 0,
      liked = liked,
      positionMsProvider = positionMs,
      durationMs = p.durationMs,
      onToggle = onToggle,
      onSeek = onSeek,
      onPrevious = onPrevious,
      onNext = onNext,
      onFavorite = onFavorite,
      onExit = dismiss,
      onLayoutSwitch = { styles = true },
      menu = menu,
      onOpenLyrics = { section = 1 },
      onOpenOutput = { section = 2 },
      onOpenQueue = { section = 3 },
     )
    } else if (wide) {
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
    if (layout == PlayerTheme.Cassette && !wide) ReelDeck(
     cover = bitmap, playing = p.playing && !p.buffering && !styles && section == 0, positionMsProvider = positionMs, durationMs = p.durationMs, onSeek = onSeek, hiRes = hiResNow,
     modifier = Modifier.matchParentSize().semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name },
     tint = if (dynamicArtworkTint) androidx.compose.ui.graphics.lerp(palette.container,palette.accent,.32f).copy(alpha=.07f) else Color.Transparent,
    )
    if (poster && !curved) Box(Modifier.matchParentSize().then(if (reducedMotion) Modifier else Modifier.dockedCover(motion, null)).semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }) {
     PlayerCover(bitmap, Modifier.matchParentSize())
    }
     Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
      Column {
       cover()
       Box(Modifier.fillMaxWidth().offset(y=if (poster) (-28).dp else 0.dp)) { panel() }
      }
        if (rail && !poster) Box(Modifier.align(Alignment.TopEnd)
        .padding(top = (hero - 168.dp).coerceAtLeast(96.dp) -
         (if (hiResNow && layout == PlayerTheme.Vinyl) 32.dp else 0.dp), end = 14.dp).then(controls)) { railButtons() }
    }
   }
    if (!fullscreen && !(wide && layout == PlayerTheme.Cassette)) Column(Modifier.width(if (wide && (layout == PlayerTheme.Vinyl || layout == PlayerTheme.Cassette)) maxWidth - pane else pane).align(if (wide && layout == PlayerTheme.Vinyl) Alignment.TopEnd else Alignment.TopStart).then(controls),
     horizontalAlignment=Alignment.CenterHorizontally) {
     Box(Modifier.fillMaxWidth().statusBarsPadding().height(24.dp),contentAlignment=Alignment.Center) {
      Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(white.copy(alpha=.28f)))
     }
     Row(Modifier.fillMaxWidth().padding(horizontal=if (wide) 8.dp else 16.dp,vertical=if (wide) 0.dp else 4.dp),verticalAlignment=Alignment.CenterVertically) {
      SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
       IconButton(dismiss, Modifier.size(48.dp).semantics { contentDescription="Close Now Playing" }) {
       Glyph(Symbol.Down, Modifier.size(21.dp).graphicsLayer {
        shadowElevation = 8.dp.toPx()
        ambientShadowColor = Color.Black.copy(alpha = .45f)
        spotShadowColor = Color.Black.copy(alpha = .45f)
        shape = CircleShape
        clip = false
       })
       }
      }
      if (layout == PlayerTheme.Default || layout == PlayerTheme.Video) {
       var playingFromOverflow by remember(playingFrom) { mutableStateOf(false) }
       Text(playingFrom,Modifier.weight(1f).padding(horizontal=8.dp).then(if(playingFromOverflow) Modifier.textRightEdgeFade() else Modifier),
        style=MaterialTheme.typography.labelMedium.copy(shadow=Shadow(Color.Black.copy(alpha=.85f), Offset(0f,1.5f), 7f)),
        maxLines=1,overflow=TextOverflow.Ellipsis,textAlign=TextAlign.Center,color=muted,onTextLayout={playingFromOverflow=it.didOverflowWidth})
       if (layout == PlayerTheme.Default && hiResNow) HiResMark(Modifier.padding(end = 8.dp))
       SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
        SymbolButton(Symbol.Album, "Player layout", { styles = true })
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
 }
 // Sibling of the player so its gestures and backdrop never include the open menu.
 if (moreActions) PlayerOverflowMenu(menu, menuBackdrop, track, theme, lyrics.synced, liked, autoPlay, menuLinks) { action, stage ->
  when (action) {
   PlayerAction.Like -> onFavorite()
   PlayerAction.Share -> sharePlayerTrack(host ?: context, p.title, p.artist, track)
   PlayerAction.Style -> styles = true
   PlayerAction.Video -> onTheme(PlayerTheme.Video)
   PlayerAction.Playlist -> onMore()
   PlayerAction.Radio -> onAutoPlay(true)
   PlayerAction.Next -> menuLinks.enqueue?.invoke(true)
   PlayerAction.Queue -> menuLinks.enqueue?.invoke(false)
   PlayerAction.Download -> if (showExistingDownload(menuLinks.downloaded, stage)) menuLinks.openDownloads?.invoke()
    else if (track?.streamVideoId != null) {
     YtmDownloadWorker.enqueue(context, track, retry = stage is DownloadStage.Failed)
     android.widget.Toast.makeText(context, R.string.menu_queued, android.widget.Toast.LENGTH_SHORT).show()
    }
   PlayerAction.Album -> menuLinks.openAlbum?.invoke()
   PlayerAction.Artist -> menuLinks.openArtist?.invoke()
   PlayerAction.Info -> songInfo = true
   PlayerAction.Search -> manual = true
   PlayerAction.Timing -> showTiming = true
  }
 }
 key(selection) {
  LyricCardPreview(selection, lines, track, bitmap, track?.title ?: p.title, track?.artist ?: p.artist, lyricIdentity)
 }
 if(styles) PlayerThemeSheet(theme, bitmap, p.title, p.artist, videoNotice, { styles=false }) { styles=false; onTheme(it) }
 if(section==2) SignalPathSheet(signal,onBackend,track?.bitrate) { section=0 }
 if(section==4) AudioOutputSheet(signal,onBackend,track?.bitrate) { section=0 }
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
  content(line, Modifier)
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
 // Undo the hero's unequal scales so its corners meet the circular thumbnail.
 shape = if (t == 1f) RectangleShape else {
  val radius = mini.width * .5f * (1f - t)
  val corner = CornerRadius(radius / scaleX, radius / scaleY)
  GenericShape { bounds, _ -> addRoundRect(RoundRect(bounds.toRect(), corner)) }
 }
 clip = true
 if (masked) compositingStrategy = CompositingStrategy.Offscreen
}

