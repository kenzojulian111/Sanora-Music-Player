package com.sonora.ui.nowplaying

import android.content.Context
import com.sonora.player.PlayerTheme
import com.sonora.player.OfflineShuffleMode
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
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import com.sonora.ui.components.dockGlass
import com.sonora.ui.components.backdrop.backdrops.LayerBackdrop
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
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
import androidx.compose.ui.draw.drawWithContent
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
 var moreActions by remember { mutableStateOf(false) }
 val videoPlayer = remember(context) { androidx.media3.exoplayer.ExoPlayer.Builder(context)
   .setTrackSelector(androidx.media3.exoplayer.trackselection.DefaultTrackSelector(context).apply {
    setParameters(buildUponParameters().setMaxVideoSize(1920, 1080).setMaxVideoBitrate(8_000_000).build())
   }).build().apply {
   setWakeMode(androidx.media3.common.C.WAKE_MODE_NETWORK)
   repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
  setAudioAttributes(androidx.media3.common.AudioAttributes.Builder()
   .setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.CONTENT_TYPE_MUSIC).build(), true)
 } }
  var videoAvailable by remember(track?.id) { mutableStateOf<Boolean?>(null) }
  var videoLoading by remember(track?.id) { mutableStateOf(false) }
  var videoBuffering by remember(track?.id) { mutableStateOf(false) }
  var videoFailure by remember(track?.id) { mutableStateOf<String?>(null) }
  var videoWasPlaying by remember { mutableStateOf(false) }
  var videoPosition by remember { mutableLongStateOf(0L) }
  var videoProgress by remember { mutableLongStateOf(0L) }
  var videoReturnTheme by remember { mutableStateOf(PlayerTheme.Vinyl) }
  var activeVideoTrackId by remember { mutableStateOf<String?>(null) }
  var videoIsPlaying by remember { mutableStateOf(false) }
  var videoAspect by remember { mutableFloatStateOf(16f / 9f) }
  var videoRetryTick by remember { mutableIntStateOf(0) }
  var videoCorePaused by remember { mutableStateOf(false) }
  var videoScrubbing by remember { mutableStateOf(false) }
  val currentTheme by androidx.compose.runtime.rememberUpdatedState(theme)
  val currentOnSeek by androidx.compose.runtime.rememberUpdatedState(onSeek)
  val currentOnToggle by androidx.compose.runtime.rememberUpdatedState(onToggle)
  val currentOnNext by androidx.compose.runtime.rememberUpdatedState(onNext)
  val currentOnPrevious by androidx.compose.runtime.rememberUpdatedState(onPrevious)
  val corePausedNow by androidx.compose.runtime.rememberUpdatedState(videoCorePaused)
  DisposableEffect(videoPlayer) {
   val listener = object : androidx.media3.common.Player.Listener {
    override fun onPlaybackStateChanged(state: Int) {
     videoBuffering = state == androidx.media3.common.Player.STATE_BUFFERING
     if (state == androidx.media3.common.Player.STATE_READY) videoLoading = false
     if (state == androidx.media3.common.Player.STATE_ENDED) currentOnNext()
    }
    override fun onIsPlayingChanged(isPlaying: Boolean) { videoIsPlaying = isPlaying }
    override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
     if (videoSize.width > 0 && videoSize.height > 0) videoAspect = videoSize.width.toFloat() / videoSize.height
    }
    override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
     videoLoading = false
     videoFailure = "Video playback failed: ${error.errorCodeName}. Tap to retry."
     videoBuffering = false
     videoIsPlaying = false
     track?.uri?.let { runCatching { android.net.Uri.parse(it).lastPathSegment }.getOrNull()?.let { vid -> com.sonora.ytm.YtmStreamResolver.forget(vid) } }
    }
   }
   videoPlayer.addListener(listener)
   onDispose {
    // Sheet collapse/recreation must hand position + play state back to core
    // instead of leaving it paused at the entry position.
    if (currentTheme == PlayerTheme.Video) {
     if (videoPlayer.mediaItemCount > 0 && !videoLoading) runCatching { currentOnSeek(videoPlayer.currentPosition.coerceAtLeast(0L)) }
     if (corePausedNow && videoPlayer.playWhenReady) runCatching { currentOnToggle() }
    }
    videoPlayer.removeListener(listener)
    videoPlayer.clearVideoTextureView(null)
    videoPlayer.release()
   }
  }
  DisposableEffect(theme, videoPlayer) {
   com.sonora.playback.PlaybackRuntime.videoTransport = if (theme == PlayerTheme.Video) { code ->
    when (code) {
     android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK -> if (videoPlayer.isPlaying) videoPlayer.pause() else videoPlayer.play()
     android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> currentOnNext()
     android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> currentOnPrevious()
     android.view.KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (videoPlayer.currentPosition > 0) videoPlayer.seekTo(videoPlayer.currentPosition + 10_000L)
     android.view.KeyEvent.KEYCODE_MEDIA_REWIND -> if (videoPlayer.currentPosition > 0) videoPlayer.seekTo((videoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
     android.view.KeyEvent.KEYCODE_MEDIA_PAUSE, android.view.KeyEvent.KEYCODE_MEDIA_STOP -> videoPlayer.pause()
    }
   } else null
   onDispose { com.sonora.playback.PlaybackRuntime.videoTransport = null }
  }
  LaunchedEffect(styles, track?.id) {
  if (styles) {
   if (track?.uri?.startsWith("ytm://") == true) {
    videoAvailable = null
    val id = runCatching { android.net.Uri.parse(track.uri).lastPathSegment }.getOrNull()
    videoAvailable = id?.let { runCatching { withContext(Dispatchers.IO) { com.sonora.ytm.YtmStreamResolver.extract(context, it)?.videoUrl != null } }.getOrDefault(false) } ?: false
   } else {
    videoAvailable = false
   }
  }
 }
  fun exitVideo(returnTheme: PlayerTheme, adoptPosition: Boolean) {
   val hasUsablePosition = videoPlayer.mediaItemCount > 0 && !videoLoading && activeVideoTrackId == track?.id
   val resume = if (hasUsablePosition) videoPlayer.playWhenReady else videoWasPlaying
   val pos = if (adoptPosition && hasUsablePosition) videoPlayer.currentPosition.coerceAtLeast(0L) else videoPosition
   videoPlayer.pause(); videoPlayer.clearMediaItems()
   videoPlayer.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
   if (adoptPosition) onSeek(pos.coerceAtLeast(0L))
   if (videoCorePaused && resume) onToggle()
   videoCorePaused = false
   videoFailure = null; videoLoading = false; videoBuffering = false; videoIsPlaying = false
   onTheme(returnTheme)
  }
  LaunchedEffect(theme, track?.id, videoRetryTick) {
   if (theme == PlayerTheme.Video) {
    val ytm = track?.uri?.startsWith("ytm://") == true
    val id = track?.let { runCatching { android.net.Uri.parse(it.uri).lastPathSegment }.getOrNull() }
    val localVideo = track?.videoUri?.takeIf { it.isNotBlank() }
    if (!ytm && localVideo == null) {
     exitVideo(videoReturnTheme, adoptPosition = false)
     android.widget.Toast.makeText(context, "Music video is only available for YouTube Music tracks", android.widget.Toast.LENGTH_SHORT).show()
    } else {
     val isNewTrack = activeVideoTrackId != null && activeVideoTrackId != track?.id
     if (activeVideoTrackId != track?.id) {
      videoPosition = if (isNewTrack) 0L else positionMs().coerceAtLeast(0L)
      activeVideoTrackId = track?.id
     }
     videoPlayer.clearMediaItems()
     videoPlayer.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
     videoLoading = true; videoBuffering = false; videoFailure = null
     if (!videoCorePaused && p.playing) { onToggle(); videoCorePaused = true }
     kotlinx.coroutines.delay(120)
     val source = if (ytm && id != null) {
      val extracted = runCatching { withContext(Dispatchers.IO) { kotlinx.coroutines.withTimeoutOrNull(25_000L) { com.sonora.ytm.YtmStreamResolver.extract(context, id) } } }.getOrNull()
      val videoUrl = extracted?.videoUrl
      if (videoUrl.isNullOrBlank() || extracted == null) null else {
       val mediaFactory = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
        androidx.media3.datasource.DefaultDataSource.Factory(context,
         androidx.media3.datasource.DefaultHttpDataSource.Factory().setDefaultRequestProperties(extracted.headers)))
       val videoMedia = mediaFactory.createMediaSource(androidx.media3.common.MediaItem.Builder().setUri(videoUrl)
        .setMimeType(extracted.videoMimeType).build())
       val audioMedia = mediaFactory.createMediaSource(androidx.media3.common.MediaItem.Builder().setUri(extracted.url)
        .setMimeType(extracted.mimeType).build())
       androidx.media3.exoplayer.source.MergingMediaSource(true, videoMedia, audioMedia)
      }
     } else if (localVideo != null) {
      androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
       .createMediaSource(androidx.media3.common.MediaItem.Builder().setUri(localVideo).build())
     } else null
     if (source == null) {
      exitVideo(videoReturnTheme, adoptPosition = false)
      android.widget.Toast.makeText(context, "No music video available", android.widget.Toast.LENGTH_SHORT).show()
     } else {
      videoPlayer.setMediaSource(source)
      videoPlayer.prepare()
      videoPlayer.seekTo(videoPosition.coerceAtLeast(0L))
      videoPlayer.playWhenReady = videoWasPlaying
     }
    }
   }
  }
  LaunchedEffect(theme, videoPlayer) {
  if (theme == PlayerTheme.Video) while (true) {
   if (!videoScrubbing) videoProgress = videoPlayer.currentPosition.coerceAtLeast(0L)
   kotlinx.coroutines.delay(80)
  }
 }
  fun selectPlayerTheme(next: PlayerTheme) {
   if (next == PlayerTheme.Video && theme != PlayerTheme.Video) {
    videoReturnTheme = theme
    videoWasPlaying = p.playing
    videoPosition = positionMs().coerceAtLeast(0L)
    if (p.playing && !videoCorePaused) { onToggle(); videoCorePaused = true }
    onTheme(next)
   } else if (theme == PlayerTheme.Video && next != PlayerTheme.Video) {
    exitVideo(next, adoptPosition = true)
   } else {
    onTheme(next)
   }
  }
 val bitmap = key(p.currentId) { rememberCoverBitmap(track) } ?: thumbnail
 val artwork by produceState(PlayerArtwork(), bitmap, dynamicArtworkTint) {
  value = if (dynamicArtworkTint && bitmap != null) withContext(Dispatchers.Default) {
   PlayerArtwork.from(bitmap)
  } else PlayerArtwork()
 }
 val palette = artwork.palette
 val playerGlassBackdrop = rememberLayerBackdrop()
 var section by androidx.compose.runtime.saveable.rememberSaveable {mutableIntStateOf(0)}
 var innerListAtTop by remember { mutableStateOf(true) }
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
        lyrics.hasTrueWordSync -> "Current provider · Word sync"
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
 val dragHandle = Modifier
 val sheetDrag = if (section == 0) Modifier.draggable(
  enabled = motion.expandProgress.value > 0f,
  state = rememberDraggableState { motion.dragPlayer(it) },
  orientation = Orientation.Vertical,
  onDragStopped = { motion.release(it) },
 ) else Modifier
 val sheetScrollConnection = remember(motion) {
  object : NestedScrollConnection {
   override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    if ((section != 0 && !innerListAtTop) || source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
    return Offset(0f, motion.dragPlayer(available.y))
   }

   override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
    if ((section != 0 && !innerListAtTop) || !motion.dragging || available.y >= 0f || source != NestedScrollSource.UserInput) return Offset.Zero
    return Offset(0f, motion.dragPlayer(available.y))
   }

   override suspend fun onPreFling(available: Velocity): Velocity {
    if ((section != 0 && !innerListAtTop) || !motion.dragging) return Velocity.Zero
    motion.release(available.y)
    return Velocity(0f, available.y)
   }
  }
 }
 CompositionLocalProvider(LocalContentColor provides white) {
 Box(Modifier.fillMaxSize().layerBackdrop(playerGlassBackdrop).nestedScroll(sheetScrollConnection).then(sheetDrag)
  .onSizeChanged { motion.height = it.height.coerceAtLeast(1).toFloat() }.graphicsLayer {
  val progress = motion.expandProgress.value
  translationY = (1f - progress) * size.height
  alpha = 1f
  shape=RoundedCornerShape(28.dp * (1f - progress))
  clip=true
 }) {
  PlayerBackdrop(artwork, Modifier.fillMaxSize().graphicsLayer { alpha = (motion.expandProgress.value * 1.65f).coerceAtMost(1f) },
   drift = if (theme != PlayerTheme.Default || section != 0 || styles) null else {
    { kotlin.math.sin(positionMs() * Math.PI / 16000.0).toFloat() * motion.expandProgress.value }
   })
   AnimatedContent(
    targetState=(if(section==2 || section==4) 0 else section) to theme,
    modifier = Modifier.graphicsLayer {
     alpha = if (section == 1 || section == 3) ((motion.expandProgress.value - .12f) / .65f).coerceIn(0f, 1f) else 1f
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
   if(page==3 || page==1) QueueCanvas(p,track,queueTracks,liked,onFavorite,onMore,onSeek,onToggle,onPrevious,onNext,onShuffle,onRepeat,onQueue,onMoveQueue,autoPlay,onAutoPlay,{section=if(page==1) 0 else 1},{section=if(page==3) 0 else 3},white,muted,dragHandle,playerGlassBackdrop,if(page==1) lines else null,active,lyricOffset,positionMs,{ innerListAtTop = it },signal.outputName(),
    lyrics,mode,{ mode=modes[(modes.indexOf(mode)+1)%3]; prefs.edit { putString("readingMode",mode) } },{ token -> track?.id?.let { id -> editorScope.launch { val entries=db.readings(id); if(p.currentId==id) editing=entries.find {it.token==token} ?: ReadingOverride(id,token,"") } } },{failed=null;providers=true},providers || styles || moreActions || editing != null,offlineShuffleMode)
   else BoxWithConstraints(Modifier.fillMaxSize().navigationBarsPadding()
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
   val scroll = rememberScrollState()
    val controls = Modifier.graphicsLayer {
     alpha = if (reducedMotion) 1f else ((motion.expandProgress.value - .38f) / .62f).coerceIn(0f, 1f)
      alpha = alpha * alpha * (3f - 2f * alpha)
      translationY = (1f - alpha) * 12.dp.toPx()
    }
    val density = LocalDensity.current
    val artSeamPath = remember(pane, maxHeight, wide) {
        val wPx = with(density) { (if (wide) pane else maxWidth).toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val leftY = if (wide) hPx * 0.86f else hPx * 0.47f
        val rightY = if (wide) hPx * 0.72f else hPx * 0.39f
        val rise = leftY - rightY
        androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, leftY)
            cubicTo(
                wPx * 0.35f, leftY - rise * 0.04f,
                wPx * 0.72f, leftY - rise * 0.22f,
                wPx, rightY
            )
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
       val density = LocalDensity.current
       val wPx = with(density) { pane.toPx() }
       val hPx = with(density) { availableHeight.toPx() }
       val leftYFrac = if (wide) 0.86f else 0.47f
       val rightYFrac = if (wide) 0.72f else 0.39f
       val leftY = hPx * leftYFrac
       val rightY = hPx * rightYFrac
       val rise = leftY - rightY
        val leftYDp = availableHeight * leftYFrac
        val artHeightDp = leftYDp + 12.dp
        val washHeightDp = leftYDp + 120.dp
        val washHeightPx = leftY + 120f * density.density
        val featherStartPx = leftY - 28f * density.density

       // Closed artwork clip path: (0,0)->(w,0)->(w,rightY)->reversed curve->(0,leftY)->close().
       val seamClip = androidx.compose.ui.graphics.Path().apply {
        moveTo(0f, 0f)
        lineTo(wPx, 0f)
        lineTo(wPx, rightY)
        cubicTo(
         wPx * 0.72f, leftY - rise * 0.22f,
         wPx * 0.35f, leftY - rise * 0.04f,
         0f, leftY
        )
        close()
       }

       // Subtle uniform curve-parallel shadow ribbon directly behind seamClip so
       // every column x has the exact same soft depth into the unified backdrop.
       Canvas(Modifier.align(Alignment.TopStart).fillMaxWidth().height(artHeightDp)) {
        val ribbon = androidx.compose.ui.graphics.Path().apply {
         moveTo(0f, leftY)
         cubicTo(wPx * 0.35f, leftY - rise * 0.04f, wPx * 0.72f, leftY - rise * 0.22f, wPx, rightY)
        }
        val steps = listOf(16.dp to 0.03f, 11.dp to 0.04f, 7.dp to 0.05f, 3.dp to 0.06f)
        for ((widthDp, alpha) in steps) {
         drawPath(ribbon, Color.Black.copy(alpha = alpha), style = androidx.compose.ui.graphics.drawscope.Stroke(widthDp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
       }

       // Layer 2: Sharp cover artwork (ZERO BLUR), clipped strictly by seamClip.
       // In landscape, feather the right edge softly into the unified full-screen backdrop.
       PlayerCover(bitmap, Modifier.align(Alignment.TopStart).fillMaxWidth().height(artHeightDp)
        .then(if (wide) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen } else Modifier)
        .drawWithCache {
         val rightFade = if (wide) Brush.horizontalGradient(
          0f to Color.Black,
          0.86f to Color.Black,
          1f to Color.Transparent,
          startX = 0f, endX = wPx
         ) else null
         onDrawWithContent {
          clipPath(seamClip) { this@onDrawWithContent.drawContent() }
          if (rightFade != null) drawRect(rightFade, blendMode = BlendMode.DstIn)
         }
        }
        .semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name })

       // Layer 3: Very subtle bottom inner edge feather inside seamClip.
       // Narrow 16dp edge, max alpha 0.10f — barely perceptible, avoids dark band.
       Canvas(Modifier.align(Alignment.TopStart).fillMaxWidth().height(artHeightDp)) {
        clipPath(seamClip) {
         drawRect(Brush.verticalGradient(
          listOf(Color.Transparent, Color.Black.copy(alpha = 0.10f)),
          startY = leftY - 16f * density.density, endY = leftY
         ))
        }
       }
     } else if (poster) Spacer(Modifier.width(pane).height(hero)) else Box(Modifier.width(pane).height(hero)) {
      if (wideDefault && bitmap != null && !reducedMotion) {
       val nativeBlur = android.os.Build.VERSION.SDK_INT >= 31
       PlayerCover(if (nativeBlur) bitmap else artwork.wash ?: bitmap, Modifier.matchParentSize().graphicsLayer {
        alpha = motion.expandProgress.value * .82f
        compositingStrategy = CompositingStrategy.Offscreen
       }.featherArtwork(outer = true).then(if (nativeBlur) Modifier.blur(18.dp) else Modifier))
      }
      Box(Modifier.matchParentSize()
       .then(if (!reducedMotion) Modifier.dockedCover(motion, if (wide) null else scroll, layout == PlayerTheme.Default)
        else Modifier.graphicsLayer { clip=true; compositingStrategy=CompositingStrategy.Offscreen })
       .semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }
        .then(if (layout == PlayerTheme.Default) Modifier.featherArtwork(outer=false) else Modifier)) {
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
       val t = if (mini.isEmpty || reducedMotion) 1f else motion.expandProgress.value
       val start = mini.width / size.width.coerceAtLeast(1f)
       val zoom = lerp(1f, if (wideDefault) 1f else artworkScale, t) * lerp(start, 1f, t)
       scaleX = zoom / lerp(start / widthFraction, 1f, t) * artworkEntrance.value * breathScale
       scaleY = zoom / lerp(start / heightFraction, 1f, t) * artworkEntrance.value * breathScale
       alpha *= ((artworkEntrance.value - .96f) / .04f).coerceIn(0f, 1f)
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
      DropdownMenu(expanded=moreActions, onDismissRequest={moreActions=false}, containerColor=Color(0xF018181D)) {
       DropdownMenuItem(text={ Text("Player style") }, onClick={ moreActions=false; styles=true }, leadingIcon={ Glyph(Symbol.Palette) })
       DropdownMenuItem(text={ Text("Add to playlist") }, onClick={ moreActions=false; onMore() }, leadingIcon={ Glyph(Symbol.Plus) })
       if (track?.uri?.startsWith("ytm://") == true) DropdownMenuItem(text={ Text("Download for offline") }, onClick={
        moreActions=false; com.sonora.data.YtmDownloadWorker.enqueue(context, track)
        android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
       }, leadingIcon={ Glyph(Symbol.Download) })
      }
     }
   }
   val transport: @Composable () -> Unit = {
      Row(Modifier.padding(horizontal=4.dp, vertical=2.dp),
       verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(4.dp)) {
       IconButton(onPrevious, Modifier.semantics { contentDescription="Previous track" }) { Glyph(Symbol.Previous, Modifier.size(27.dp)) }
       IconButton(onToggle, Modifier.semantics { contentDescription=if(p.playing) "Pause playback" else "Start playback" }) { Glyph(if(p.playing) Symbol.Pause else Symbol.Play, Modifier.size(34.dp)) }
       IconButton(onNext, Modifier.semantics { contentDescription="Next track" }) { Glyph(Symbol.Next, Modifier.size(27.dp)) }
      }
   }
   val posterRail: @Composable () -> Unit = {
    Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
     RailAction(Symbol.Album,"Player layout",{styles=true},size=42.dp)
     Box {
      RailAction(Symbol.More,"Track options",{moreActions=true},size=42.dp)
      DropdownMenu(expanded=moreActions,onDismissRequest={moreActions=false},containerColor=Color(0xD8141418)) {
       DropdownMenuItem(text={Text("Player style")},onClick={moreActions=false;styles=true},leadingIcon={Glyph(Symbol.Palette)})
       DropdownMenuItem(text={Text("Add to playlist")},onClick={moreActions=false;onMore()},leadingIcon={Glyph(Symbol.Plus)})
       if (track?.uri?.startsWith("ytm://") == true) DropdownMenuItem(text={Text("Download for offline")},onClick={
        moreActions=false; com.sonora.data.YtmDownloadWorker.enqueue(context, track)
        android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
       },leadingIcon={Glyph(Symbol.Download)})
      }
     }
      RailAction(Symbol.Star,if(liked) "Remove from liked music" else "Like track",onFavorite,if(liked) Color(0xFFE3C57E) else white,size=42.dp)
      RailAction(Symbol.Previous,"Previous track",onPrevious,size=42.dp)
      RailAction(if(p.playing) Symbol.Pause else Symbol.Play,if(p.playing) "Pause playback" else "Start playback",onToggle,size=42.dp,iconSize=23.dp)
      RailAction(Symbol.Next,"Next track",onNext,size=42.dp)
    }
   }
   val panel: @Composable () -> Unit = {
   Column(Modifier.fillMaxWidth().heightIn(min=deck.coerceAtLeast(0.dp)).then(controls)
     .padding(horizontal=if (poster) 20.dp else if (wide || layout == PlayerTheme.Vinyl) 16.dp else 28.dp).padding(bottom=8.dp),verticalArrangement=Arrangement.SpaceBetween) {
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
          style=if (poster) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.titleLarge, fontWeight=FontWeight.Bold,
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
     if (poster) {
      // Anchors derived from the shared seam (47%/39% of H), not fixed Y:
// metadata sits below curveLeftY+16dp, rail top below curveRightY+12dp.
       val panelTop = if (wide) 0.dp else hero - 28.dp
       val metadataDy = if (wide) 36.dp else ((availableHeight * .47f + 16.dp) - panelTop).coerceAtLeast(8.dp)
       val railDy = if (wide) 0.dp else ((availableHeight * .39f + 12.dp) - panelTop).coerceAtLeast(0.dp)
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
     Column {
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
     IconButton(onPrevious,Modifier.size(58.dp).semantics {contentDescription="Previous track"}) {Glyph(Symbol.Previous,Modifier.size(34.dp))}
     IconButton(onToggle,Modifier.size(72.dp).semantics {contentDescription=if(p.playing) "Pause playback" else "Start playback"}) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(48.dp))}
     IconButton(onNext,Modifier.size(58.dp).semantics {contentDescription="Next track"}) {Glyph(Symbol.Next,Modifier.size(34.dp))}
    }
     if (layout != PlayerTheme.Vinyl) Box { HardwareVolume(compact=widePoster) }
    Column(Modifier.fillMaxWidth().padding(bottom=12.dp), verticalArrangement=Arrangement.spacedBy(10.dp)) {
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
    val sideButtons: @Composable () -> Unit = {
     BoxWithConstraints(Modifier.fillMaxWidth()) {
      // One straight horizontal row of 6 single-layer Liquid Glass circles,
      // responsively sized so nothing clips on narrow right panes.
      val paneW = maxWidth
      val gap = (paneW * 0.025f).coerceIn(6.dp, 12.dp)
      val buttonSize = ((paneW - gap * 5) / 6f).coerceIn(34.dp, 42.dp)
      val iconSize = buttonSize * 0.48f
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(gap)) {
       RailAction(Symbol.Album, "Player layout", { styles = true }, size = buttonSize, iconSize = iconSize)
       Box {
        RailAction(Symbol.More, "Track options", { moreActions = true }, size = buttonSize, iconSize = iconSize)
        DropdownMenu(expanded=moreActions,onDismissRequest={moreActions=false},containerColor=Color(0xD8141418)) {
         DropdownMenuItem(text={Text("Player style")},onClick={moreActions=false;styles=true},leadingIcon={Glyph(Symbol.Palette)})
         DropdownMenuItem(text={Text("Add to playlist")},onClick={moreActions=false;onMore()},leadingIcon={Glyph(Symbol.Plus)})
         if (track?.uri?.startsWith("ytm://") == true) DropdownMenuItem(text={Text("Download for offline")},onClick={
          moreActions=false; com.sonora.data.YtmDownloadWorker.enqueue(context, track)
          android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
         },leadingIcon={Glyph(Symbol.Download)})
        }
       }
       RailAction(Symbol.Star, if (liked) "Remove from liked music" else "Like track", onFavorite,
                  if (liked) Color(0xFFE3C57E) else white, size = buttonSize, iconSize = iconSize, liked = liked)
       RailAction(Symbol.Previous, "Previous track", onPrevious, size = buttonSize, iconSize = iconSize)
       RailAction(if (p.playing) Symbol.Pause else Symbol.Play, if (p.playing) "Pause playback" else "Start playback", onToggle, size = buttonSize, iconSize = iconSize)
       RailAction(Symbol.Next, "Next track", onNext, size = buttonSize, iconSize = iconSize)
      }
     }
    }

    /** Portrait / narrow rail: original vertical column, untouched by the landscape change. */
    val railButtons: @Composable () -> Unit = {
     Column(horizontalAlignment=Alignment.CenterHorizontally, verticalArrangement=Arrangement.spacedBy(8.dp)) {
      RailAction(Symbol.Album, "Player layout", { styles = true }, size = 42.dp)
      Box {
       RailAction(Symbol.More, "Track options", { moreActions = true }, size = 42.dp)
       DropdownMenu(expanded=moreActions,onDismissRequest={moreActions=false},containerColor=Color(0xD8141418)) {
        DropdownMenuItem(text={Text("Player style")},onClick={moreActions=false;styles=true},leadingIcon={Glyph(Symbol.Palette)})
        DropdownMenuItem(text={Text("Add to playlist")},onClick={moreActions=false;onMore()},leadingIcon={Glyph(Symbol.Plus)})
        if (track?.uri?.startsWith("ytm://") == true) DropdownMenuItem(text={Text("Download for offline")},onClick={
         moreActions=false; com.sonora.data.YtmDownloadWorker.enqueue(context, track)
         android.widget.Toast.makeText(context, "Download queued", android.widget.Toast.LENGTH_SHORT).show()
        },leadingIcon={Glyph(Symbol.Download)})
       }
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
     if (poster && curved) {
      val fraction by remember(p.durationMs, positionMs) { derivedStateOf { if (p.durationMs > 0) (positionMs().toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f } }
      PosterCurvedSeekbar(fraction, p.durationMs, positionMs, onSeek, Modifier.width(pane).fillMaxHeight().align(Alignment.TopStart), artSeamPath)
     }
     Row(Modifier.fillMaxSize()) {
     cover()
       Column(Modifier.weight(1f).fillMaxHeight().padding(end=if(rail) 72.dp else 0.dp).then(if (layout == PlayerTheme.Vinyl) Modifier.topChromeInsets().padding(top=52.dp) else Modifier.topChromeInsets()).verticalScroll(scroll), verticalArrangement=Arrangement.Center) { panel() }
    }
      if (rail && !poster) Box(Modifier.align(Alignment.CenterEnd)
       .padding(end = 14.dp).then(controls)) { railButtons() }
     }
   } else {
    if (poster && !curved) Box(Modifier.matchParentSize().then(if (reducedMotion) Modifier else Modifier.dockedCover(motion, null)).semantics { contentDescription = "Now Playing artwork"; stateDescription = layout.name }) {
     PlayerCover(bitmap, Modifier.matchParentSize())
    }
     if (poster && curved) {
      val fraction by remember(p.durationMs, positionMs) { derivedStateOf { if (p.durationMs > 0) (positionMs().toFloat() / p.durationMs).coerceIn(0f, 1f) else 0f } }
      PosterCurvedSeekbar(fraction, p.durationMs, positionMs, onSeek, Modifier.fillMaxSize(), artSeamPath)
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
    if (layout == PlayerTheme.Video) {
     VideoModeSurface(videoPlayer, videoLoading, videoBuffering, videoFailure, p.title, p.artist,
      (videoPlayer.duration.takeIf { it > 0 } ?: p.durationMs).coerceAtLeast(0L), videoProgress,
       videoIsPlaying, videoAspect,
      onPrevious, onNext, { pos -> videoProgress = pos; videoPlayer.seekTo(pos) },
      { videoRetryTick++; videoLoading = true; videoFailure = null },
      { videoScrubbing = it })
    }
   // Curved seekbar above the artwork; its handler runs in the Initial pass
   // and only consumes gestures that start on the curve band itself.
   // (Curved seekbar is drawn under the panel — see the wide/portrait
   // branches above — so its full-height hit canvas can never swallow
   // taps destined for Lyrics / Queue / Signal controls.)
    Column(Modifier.width(if (wide && layout == PlayerTheme.Vinyl) maxWidth - pane else pane).align(if (wide && layout == PlayerTheme.Vinyl) Alignment.TopEnd else Alignment.TopStart).then(controls)
     .then(dragHandle),horizontalAlignment=Alignment.CenterHorizontally) {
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
  if(styles) PlayerThemeSheet(theme, bitmap, p.title, p.artist, videoAvailable, { styles=false }) { styles=false; selectPlayerTheme(it) }
 if(section==2) SignalPathSheet(signal,backend,onBackend,track?.bitrate) { section=0 }
  if(section==4) AudioOutputSheet(signal,backend,onBackend,track?.bitrate) { section=0 }
}

@Composable
private fun Modifier.playerGlass(backdrop: LayerBackdrop, allowRefraction: Boolean = true): Modifier =
    dockGlass(RoundedCornerShape(999.dp), backdrop, allowRefraction = allowRefraction)

@Composable
private fun VideoModeSurface(
    player: androidx.media3.exoplayer.ExoPlayer, loading: Boolean, buffering: Boolean, failure: String?, title: String, artist: String,
    durationMs: Long, positionMs: Long, playing: Boolean, aspect: Float, onPrevious: () -> Unit, onNext: () -> Unit, onSeek: (Long) -> Unit, onRetry: () -> Unit, onScrubbing: (Boolean) -> Unit,
) {
    val cfg = androidx.compose.ui.platform.LocalConfiguration.current
    val videoHeight = minOf(cfg.screenHeightDp.dp * .67f, cfg.screenWidthDp.dp / aspect.coerceIn(.5f, 3f)).coerceAtLeast(180.dp)
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) player.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubValue by remember { mutableFloatStateOf(0f) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (player.mediaItemCount > 0 && !loading && failure == null) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { context -> android.view.TextureView(context).apply {
                    contentDescription = "Music video"
                    player.setVideoTextureView(this)
                } },
                modifier = Modifier.fillMaxWidth().height(videoHeight).align(Alignment.TopCenter)
                    .clickable { if (playing) player.pause() else player.play() },
                onRelease = { player.clearVideoTextureView(it) },
            )
        }
        if (loading || buffering || failure != null || player.mediaItemCount == 0) {
            Column(Modifier.align(Alignment.Center).padding(28.dp), horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                if (loading || buffering || failure == null) CircularProgressIndicator(color=Color(0xFFE3C57E))
                if (failure != null) {
                    Text(failure, color=Color.White, style=MaterialTheme.typography.bodyMedium)
                    Button(onRetry) { Text("Retry") }
                } else {
                    Text(failure ?: "Loading music video…", color=Color.White, style=MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(.58f), Color.Black.copy(.88f))))
            .navigationBarsPadding().padding(start=22.dp, end=22.dp, top=36.dp, bottom=16.dp),
            verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(title, maxLines=1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.titleMedium, color=Color.White)
            Text(artist, maxLines=1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.bodySmall, color=Color.White.copy(.70f))
            Slider(value=if (scrubbing) scrubValue else if (durationMs > 0) (positionMs.toFloat()/durationMs).coerceIn(0f,1f) else 0f,
                onValueChange={ scrubValue=it; scrubbing=true; onScrubbing(true) },
                onValueChangeFinished={ if (durationMs > 0) onSeek((scrubValue*durationMs).toLong()); scrubbing=false; onScrubbing(false) },
                enabled=durationMs>0 && player.mediaItemCount>0,
                colors=SliderDefaults.colors(thumbColor=Color(0xFFE3C57E),activeTrackColor=Color(0xFFE3C57E),inactiveTrackColor=Color.White.copy(.28f)))
            Row(Modifier.fillMaxWidth(), verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.SpaceEvenly) {
                CompositionLocalProvider(LocalContentColor provides Color.White) {
                    IconButton(onPrevious) { Glyph(Symbol.Previous, Modifier.size(28.dp)) }
                    IconButton(onClick={ if (playing) player.pause() else player.play() }) {
                        Glyph(if(playing) Symbol.Pause else Symbol.Play, Modifier.size(38.dp))
                    }
                    IconButton(onNext) { Glyph(Symbol.Next, Modifier.size(28.dp)) }
                }
            }
        }
    }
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
    val fillTarget = if (pressed && !reduced) 0.28f else 0.12f
    val pressScale by animateFloatAsState(
        targetValue = pressTarget,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.65f, stiffness = 620f),
        label = "rail press",
    )
    val reboundScale by animateFloatAsState(
        targetValue = reboundTarget,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.55f, stiffness = 460f),
        label = "rail rebound",
    )
    val fillAlpha by animateFloatAsState(
        targetValue = fillTarget,
        animationSpec = if (reduced) tween(0) else spring(dampingRatio = 0.65f, stiffness = 620f),
        label = "rail fill flare",
    )

    val burstAnim = remember { Animatable(1f) }
    LaunchedEffect(liked) {
        if (liked && !reduced) {
            burstAnim.animateTo(1.28f, spring(dampingRatio = 0.5f, stiffness = 500f))
            delay(150)
            burstAnim.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
        }
    }
    val burstScale = burstAnim.value

    LaunchedEffect(pressed) {
        if (pressed && !reduced) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = pressScale * reboundScale * burstScale
                scaleY = pressScale * reboundScale * burstScale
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
                onClick = onClick,
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
                AnimatedContent(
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
    progress: Float, durationMs: Long, position: () -> Long, onSeek: (Long) -> Unit, modifier: Modifier,
    seamPath: androidx.compose.ui.graphics.Path, interactive: Boolean = true,
) {
    val density = LocalDensity.current
    BoxWithConstraints(modifier.semantics { contentDescription = "Curved playback position" }) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val bandH = maxHeight
        val hitBandH = maxHeight
        val measure = androidx.compose.ui.graphics.PathMeasure().apply { setPath(seamPath, false) }
        val pathLength = measure.length

        // Sample the actual Y coordinate directly from the active seamPath using
        // PathMeasure (binary search along arc length where pos.x == targetX).
        fun curveYAtX(targetX: Float): Float {
            if (pathLength <= 0f) return 0f
            var lo = 0f; var hi = pathLength
            for (i in 0..16) {
                val mid = (lo + hi) * 0.5f
                val pos = measure.getPosition(mid)
                if (pos.x < targetX) lo = mid else hi = mid
            }
            return measure.getPosition((lo + hi) * 0.5f).y
        }

        val leftAnchorX = 16f * density.density
        val rightAnchorX = (wPx - 12f * density.density).coerceAtLeast(leftAnchorX)
        val leftCurveY = curveYAtX(leftAnchorX)
        val rightCurveY = curveYAtX(rightAnchorX)
        val bottomSafePx = 12f * density.density
        val maxLabelYPx = (hPx - 24f * density.density - bottomSafePx).coerceAtLeast(0f)

        // Visual layer: no pointerInput, so drawing never blocks taps.
        Canvas(Modifier.fillMaxWidth().height(bandH)) {
            // Brighter unplayed stroke so the full arc reads cleanly on dark backgrounds.
            drawPath(seamPath, Color.White.copy(alpha = .34f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            val played = androidx.compose.ui.graphics.Path()
            measure.getSegment(0f, pathLength * progress.coerceIn(0f, 1f), played, true)
            drawPath(played, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }

        // Hit layer: queries the exact same cubic seamPath (not a linear formula).
        if (interactive) Canvas(Modifier.fillMaxWidth().height(hitBandH).pointerInput(durationMs, maxWidth, maxHeight) {
            val slop = viewConfiguration.touchSlop
            val bandPx = with(density) { 22.dp.toPx() }
            // Initial pass: judge the down position first. Taps far from the
            // curve are left unconsumed so the panel underneath (Lyrics /
            // Queue / Signal) receives them; only curve scrubbing consumes.
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val curveY = curveYAtX(down.position.x)
                if (kotlin.math.abs(down.position.y - curveY) > bandPx || durationMs <= 0) {
                    while (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed && it.id == down.id }) Unit
                } else {
                    down.consume()
                    onSeek((down.position.x / wPx.coerceAtLeast(1f) * durationMs).toLong().coerceIn(0L, durationMs))
                    var horizontalDrag = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val delta = change.position - down.position
                        if (!horizontalDrag && kotlin.math.abs(delta.x) > slop && kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)) {
                            horizontalDrag = true
                        }
                        if (horizontalDrag) {
                            change.consume()
                            onSeek((change.position.x / wPx.coerceAtLeast(1f) * durationMs).toLong().coerceIn(0L, durationMs))
                        } else if (kotlin.math.abs(delta.y) > slop) break
                    }
                }
            }
        }) {}

        // Left elapsed timestamp: top edge strictly 8dp below seamPath at left anchor.
        Text(time(position()),
            Modifier
                .padding(start = 16.dp)
                .offset(y = ((leftCurveY + 8f * density.density).coerceAtMost(maxLabelYPx) / density.density).dp),
            color = Color.White.copy(.95f),
            style = MaterialTheme.typography.labelMedium.copy(shadow = Shadow(Color.Black.copy(alpha = .7f), Offset(0f, 2f), 8f)))

        // Right remaining timestamp: top edge strictly 8dp below seamPath at right anchor.
        Text("-" + time((durationMs - position()).coerceAtLeast(0L)),
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = 12.dp)
                .offset(y = ((rightCurveY + 8f * density.density).coerceAtMost(maxLabelYPx) / density.density).dp),
            color = Color.White.copy(.95f),
            style = MaterialTheme.typography.labelMedium.copy(shadow = Shadow(Color.Black.copy(alpha = .7f), Offset(0f, 2f), 8f)))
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
private fun Modifier.featherArtwork(outer: Boolean) =
 if (outer) drawWithCache {
  val edge = .06f
  val horizontal = Brush.horizontalGradient(0f to Color.Black, edge to Color.Transparent,
   .78f to Color.Transparent, 1f to Color.Black)
  val vertical = Brush.verticalGradient(0f to Color.Black, edge to Color.Transparent,
   1f-edge to Color.Transparent, 1f to Color.Black)
  onDrawWithContent { drawContent(); drawRect(horizontal, blendMode=BlendMode.DstOut); drawRect(vertical, blendMode=BlendMode.DstOut) }
 } else graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
  // Keep the upper 55% of the sharp cover fully opaque, then feather it into
  // the shared blurred artwork over the next 35% (no horizontal seam).
  val mask = Brush.verticalGradient(
   0f to Color.Black, .55f to Color.Black, .90f to Color.Transparent, 1f to Color.Transparent,
   startY = 0f, endY = size.height,
  )
  onDrawWithContent { drawContent(); drawRect(mask, blendMode=BlendMode.DstIn) }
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
 val t = if (mini.isEmpty) 1f else motion.expandProgress.value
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
 onLyrics: ()->Unit,onCloseQueue: ()->Unit,white: Color,muted: Color,modifier: Modifier,backdrop: LayerBackdrop,
 lyrics: List<LyricLine>?,activeLine: Int,lyricOffset: Long,positionMs: () -> Long,onInnerListAtTop:(Boolean)->Unit,outputName: String,
 data: OfflineLyrics,mode:String,onRomaji: ()->Unit,onEdit:(String)->Unit,onProviders: ()->Unit,autoHideSuspended: Boolean,offlineShuffleMode: OfflineShuffleMode,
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
 LaunchedEffect(listState) {
  snapshotFlow { !listState.canScrollBackward }.collect(onInnerListAtTop)
 }
 var selecting by remember(baseEntries, firstUpcoming) { mutableStateOf(false) }
 var dockVisible by remember(listState) { mutableStateOf(true) }
 val interaction = listState.interactionSource
 val manuallyScrolling by interaction.collectIsDraggedAsState()
 var following by remember(listState) { mutableStateOf(true) }
 var focused by remember(listState) { mutableStateOf(false) }
 var touching by remember(listState) { mutableStateOf(false) }
 var touched by remember(listState) { mutableIntStateOf(0) }
 val reduced = com.sonora.ui.theme.LocalReducedEffects.current
 val keepControlsVisible = com.sonora.ui.theme.LocalPersistentLyricsControls.current
 val lyricsFrameClock = if (lyrics != null) rememberLyricsFrameClock(p.currentId, positionMs(), p.playing) else null
 val manualScrollActive = manuallyScrolling || (!following && listState.isScrollInProgress)
 LaunchedEffect(touched, autoHideSuspended, touching, manuallyScrolling, manualScrollActive, reduced, lyrics) {
  // Playback-follow scroll is programmatic and must not keep the footer awake;
  // only a user browse drag/fling suspends this idle timer.
  if (lyrics != null && !focused && !autoHideSuspended && !touching &&
   !manualScrollActive && !keepControlsVisible) {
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
 LaunchedEffect(activeLine,following,lyrics,listState,romanized,reduced) {
  if (lyrics == null || !following || activeLine !in lyrics.indices) return@LaunchedEffect
  val gap = lyrics.getOrNull(activeLine + 1)?.let { it.timeMs - lyrics[activeLine].timeMs } ?: 1000L
  if (reduced) listState.scrollToItem(activeLine)
  else stagger.follow(listState, activeLine, (gap * .75).toInt().coerceIn(150, 580),
   listState.layoutInfo.viewportStartOffset +
    ((listState.layoutInfo.viewportEndOffset - listState.layoutInfo.viewportStartOffset) * .20f).toInt())
 }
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
  Box(Modifier.fillMaxWidth().height(24.dp).then(modifier).semantics {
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
  Row(Modifier.fillMaxWidth().clickable(onClickLabel="Show playback controls") { showControls();following=true }.padding(bottom=17.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)) {
   CoverArt(track,Modifier.size(46.dp),cornerRadius=11.dp, pixels=128)
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
     var queueTitleOverflow by remember(p.title) { mutableStateOf(false) }
     Text(p.title,Modifier.then(if(queueTitleOverflow) Modifier.textRightEdgeFade() else Modifier),maxLines=1,
      overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall.copy(fontWeight=FontWeight.Bold),color=white,
      onTextLayout={queueTitleOverflow=it.didOverflowWidth})
    Text(p.artist,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=muted)
   }
   Surface(shape=CircleShape,color=Color.Transparent,modifier=Modifier.frostedCircle()) {CompositionLocalProvider(LocalContentColor provides if(liked) Color(0xFFE3C57E) else white) {SymbolButton(Symbol.Star,"Favorite current track",onFavorite)}}
   Surface(shape=CircleShape,color=Color.Transparent,modifier=Modifier.frostedCircle()) {SymbolButton(Symbol.More,"Track options",onMore)}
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
   val lyricScope = rememberCoroutineScope()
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
   // During focus changes keep the same measured rows and move their reading anchor.
   val pinned = data.synced && lyricsHeight > 0
   val fullHeight = if (pinned) with(density) { lyricsHeight.toDp() } else maxHeight
   val anchor = if(data.synced) fullHeight * .20f else 24.dp
   val viewport = if (!pinned) Modifier else Modifier.layout { measurable, constraints ->
    val height = maxOf(lyricsHeight, constraints.maxHeight)
    val child = measurable.measure(constraints.copy(minHeight=height, maxHeight=height))
    layout(child.width, constraints.maxHeight) {
      child.placeRelative(0, -((height - constraints.maxHeight) * .20f).toInt())
    }
   }
   LazyColumn(state=listState, modifier=Modifier.fillMaxSize().then(viewport).nestedScroll(scrollControl)
     .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
     .drawWithContent {
      drawContent()
      val topF = 40.dp.toPx() / size.height.coerceAtLeast(1f)
      val botF = 88.dp.toPx() / size.height.coerceAtLeast(1f)
      drawRect(Brush.verticalGradient(0f to Color.Transparent, topF to Color.Black, (1f - botF) to Color.Black, 1f to Color.Transparent, startY = 0f, endY = size.height), blendMode = BlendMode.DstIn)
     },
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
        index==focusedIndex, { positionMs()+lyricOffset }, lyricsFrameClock, { stagger.lagOf(index) },
        listState, index, index==focusedIndex, manuallyScrolling || (listState.isScrollInProgress && !following)) {
       tappedFocus = index
       tapFocusAt = android.os.SystemClock.uptimeMillis()
      lyricsFrameClock?.seek((line.timeMs-lyricOffset).coerceIn(0,p.durationMs.coerceAtLeast(0)))
      onSeek((line.timeMs-lyricOffset).coerceIn(0,p.durationMs.coerceAtLeast(0)))
      following=true
      val anchorOffset = listState.layoutInfo.viewportStartOffset + with(density) { (maxHeight * .20f).roundToPx() }
      lyricScope.launch { listState.animateScrollToItem(index, scrollOffset = -anchorOffset) }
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
    IconButton(onPrevious,Modifier.size(52.dp).semantics { contentDescription="Previous track" }) {Glyph(Symbol.Previous,Modifier.size(29.dp))}
    IconButton(onToggle,Modifier.size(66.dp).semantics { contentDescription=if(p.playing) "Pause playback" else "Start playback" }) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(40.dp))}
    IconButton(onNext,Modifier.size(52.dp).semantics { contentDescription="Next track" }) {Glyph(Symbol.Next,Modifier.size(29.dp))}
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
