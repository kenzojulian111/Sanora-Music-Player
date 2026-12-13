package com.sonora.ui.nowplaying

import android.media.AudioManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.ui.layout.onSizeChanged
import androidx.core.graphics.get
import androidx.core.content.edit
import com.sonora.ui.components.topChromeInsets
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.blur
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.zIndex
import androidx.lifecycle.repeatOnLifecycle
import com.sonora.core.audio.*
import com.sonora.data.*
import com.sonora.playback.PlaybackState
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun NowPlayingScreen(p: PlaybackState,track: Track?,signal: AudioSignalPathDiagnostics,backend: OutputBackend,
 liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,onClose: ()->Unit,onToggle: ()->Unit,onSeek: (Long)->Unit,
 onNext: ()->Unit,onPrevious: ()->Unit,onRepeat: ()->Unit,onShuffle: ()->Unit,onBackend: (OutputBackend)->Unit,onQueue: (Int)->Unit,queueTracks: List<Track>,
 onMoveQueue: (Int,Int)->Unit = {_,_->},autoPlay: Boolean = false,onAutoPlay: (Boolean)->Unit = {},
 dynamicArtworkTint: Boolean = true,showTechnicalSpecs: Boolean = true,showReplayGainInfo: Boolean = false) {
 val bitmap=rememberCoverBitmap(track)
 val tint by produceState(Color(0xFF29252E),bitmap,dynamicArtworkTint) {
  value=withContext(Dispatchers.Default) {
   if(!dynamicArtworkTint || bitmap==null) Color(0xFF29252E) else {
    var r=0L;var g=0L;var b=0L;var n=0
    for(y in 0 until bitmap.height step maxOf(1,bitmap.height/24)) for(x in 0 until bitmap.width step maxOf(1,bitmap.width/24)) {
     val pixel=bitmap[x,y];r+=(pixel ushr 16) and 255;g+=(pixel ushr 8) and 255;b+=pixel and 255;n++
    }
    Color((r/n/255f*.42f).coerceIn(.035f,.4f),(g/n/255f*.42f).coerceIn(.035f,.4f),(b/n/255f*.42f).coerceIn(.035f,.4f))
   }
  }
 }
 var section by remember {mutableIntStateOf(0)}
 var seeking by remember(p.currentId) {mutableStateOf<Float?>(null)}
 val context = LocalContext.current.applicationContext
 val prefs = remember { context.getSharedPreferences("lyrics", Context.MODE_PRIVATE) }
 var romaji by remember { mutableStateOf(prefs.getBoolean("romaji", false)) }
 var providers by remember(p.currentId) { mutableStateOf(false) }
 var requested by remember(p.currentId) { mutableStateOf<LyricsSource?>(null) }
 var error by remember(p.currentId) { mutableStateOf<String?>(null) }
 var lyrics by remember(p.currentId) { mutableStateOf(OfflineLyrics()) }
 var stored by remember(p.currentId) { mutableStateOf(emptySet<String>()) }
 LaunchedEffect(track?.id, track?.lyrics, requested,romaji) {
  if (track == null) return@LaunchedEffect
  val saved = prefs.getString(track.id, null)
  val source = requested ?: LyricsSource.entries.find { it.id == saved } ?: LyricsSource.Local

  val dao = LibraryDatabase.get(context).library()
  try {
   val loaded = dao.loadLyrics(track, source, requested != null,romaji)
   if (com.sonora.BuildConfig.DEBUG) android.util.Log.d("SonoraLyrics", "source=" + source.id + " lines=" + loaded.lines.size + " cached=" + (source.id in dao.cachedProviderIds(track.id)))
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
   error = "Could not load " + source.label + ". Try another source."
   if (requested == null && source != LyricsSource.Local) lyrics = OfflineLyrics(lines = lyricLines(track.lyrics.orEmpty()))
   requested = null
  }
 }
 if (providers) ModalBottomSheet(onDismissRequest={ providers=false;requested=null },
  sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=Color(0xFF16161A)) {
  Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal=22.dp,vertical=12.dp)) {
   Text("Lyrics provider", style=MaterialTheme.typography.headlineSmall)
   Text("Online sources receive song details when you select them. Saved lyrics work offline.",style=MaterialTheme.typography.bodySmall)
   LyricsSource.entries.forEach { source ->
    Row(Modifier.fillMaxWidth().clickable(enabled=requested==null && track!=null) { error=null;requested=source }.heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically) {
     RadioButton(lyrics.source==source,onClick=null)
     Column(Modifier.weight(1f).padding(start=12.dp)) {
      Text(source.label)
      Text(when {
       source==lyrics.source && lyrics.lines.isNotEmpty() -> "Current provider"
       source==LyricsSource.Local && track?.lyrics.isNullOrBlank() -> "Lyrics not found"
       source.id in stored || source==LyricsSource.Local -> "Lyrics found · Tap to use"
       else -> "Tap to fetch"
      },style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
     }
     if(requested==source) CircularProgressIndicator(Modifier.size(20.dp))
    }
   }
   error?.let {Text(it,color=MaterialTheme.colorScheme.error)}
  }
 }
 val lines=lyrics.lines
 val lyricPosition=p.positionMs+(if(lyrics.source==LyricsSource.Local && track!=null && track.sampleRate>0) track.startFrame*1000/track.sampleRate else 0)
 val active=if(lyrics.synced) LrcParser.activeIndex(lines,lyricPosition) else -1
 val white=Color(0xFFF9F8FC);val muted=white.copy(alpha=.65f)
 val artworkScale by animateFloatAsState(if(p.playing) 1f else .94f, spring(.78f, 260f), label="artwork scale")
 val offset = remember { Animatable(1f) }
 var height by remember { mutableIntStateOf(1) }
 var drag by remember { mutableStateOf<Float?>(null) }
 val close by rememberUpdatedState(onClose)
 val scope = rememberCoroutineScope()
 suspend fun settle(dismiss: Boolean, velocity: Float = 0f) {
  drag?.let { offset.snapTo(it) }
  drag = null
  offset.animateTo(if(dismiss) 1f else 0f, sheetSpring, initialVelocity = velocity)
  if(dismiss) close()
 }
 val dismiss: () -> Unit = { scope.launch { settle(true) } }
 androidx.activity.compose.BackHandler { if(section != 0) section=0 else dismiss() }
 val dragHandle = Modifier.draggable(
  state = rememberDraggableState { delta -> drag = ((drag ?: offset.value) + delta / height).coerceIn(0f,1f) },
  orientation = Orientation.Vertical,
  onDragStarted = { offset.stop() },
  onDragStopped = { velocity ->
   val speed = velocity / height
   settle(shouldDismissPlayer(drag ?: offset.value, speed), speed.coerceIn(-3f,3f))
  },
 )
 val sheetScrollConnection = remember {
  object : NestedScrollConnection {
   override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    if (available.y <= 0f) return Offset.Zero
    if (drag == null) scope.launch { offset.stop() }
    drag = ((drag ?: offset.value) + available.y / height).coerceIn(0f, 1f)
    return Offset(0f, available.y)
   }

   override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
    val current = drag ?: return Offset.Zero
    if (available.y >= 0f || current <= 0f) return Offset.Zero
    val consumedY = minOf(-available.y, current * height)
    drag = (current - consumedY / height).coerceAtLeast(0f)
    return Offset(0f, -consumedY)
   }

   override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
    val current = drag ?: return Velocity.Zero
    val speed = available.y / height
    settle(shouldDismissPlayer(current, speed), speed.coerceIn(-3f, 3f))
    return available
   }
  }
 }
 LaunchedEffect(Unit) { settle(false) }
 CompositionLocalProvider(LocalContentColor provides white) {
 Box(Modifier.fillMaxSize().nestedScroll(sheetScrollConnection).onSizeChanged { height = it.height.coerceAtLeast(1) }.graphicsLayer {
  translationY=(drag ?: offset.value).coerceIn(0f,1f)*size.height
  shape=RoundedCornerShape((24f*(translationY/300.dp.toPx()).coerceIn(0f,1f)).dp)
  clip=true
 }.background(tint)) {
  bitmap?.let {Image(it.asImageBitmap(),null,Modifier.fillMaxSize().blur(28.dp),contentScale=ContentScale.Crop)}
  Box(Modifier.fillMaxSize().background(tint.copy(alpha=.78f)))
   AnimatedContent(
    targetState=if(section==2) 0 else section,
    transitionSpec={
     val direction = if(targetState == 0) -1 else 1
     (fadeIn(tween(180)) + slideInVertically(tween(250, easing=panelEasing)) { direction * it / 14 }) togetherWith
      (fadeOut(tween(120)) + slideOutVertically(tween(180, easing=panelEasing)) { -direction * it / 18 })
    },
    label="now-playing-queue-transition",
   ) { page ->
   if(page==3 || page==1) QueueCanvas(p,track,queueTracks,liked,onFavorite,onMore,onSeek,onToggle,onPrevious,onNext,onShuffle,onRepeat,onQueue,onMoveQueue,autoPlay,onAutoPlay,{section=if(page==1) 0 else 1},{section=if(page==3) 0 else 3},white,muted,dragHandle,if(page==1) lines else null,active,lyricPosition-p.positionMs,signal.outputName(),
     lyrics,romaji,{ romaji=!romaji; prefs.edit { putBoolean("romaji",romaji) } },{error=null;providers=true})
   else Box(Modifier.fillMaxSize()) {
   Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
   Box(Modifier.fillMaxWidth().heightIn(min=340.dp,max=520.dp).aspectRatio(.95f)) {
    Box(Modifier.fillMaxSize().graphicsLayer {
     scaleX=artworkScale;scaleY=artworkScale;compositingStrategy=CompositingStrategy.Offscreen
    }.drawWithCache {
     val mask=Brush.verticalGradient(0f to Color.Black,.56f to Color.Black,.78f to Color.Black.copy(alpha=.7f),1f to Color.Transparent)
     onDrawWithContent { drawContent();drawRect(mask,blendMode=BlendMode.DstIn) }
    }) {
    bitmap?.let {Image(it.asImageBitmap(),"Album artwork",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)} ?: CoverArt(track,Modifier.fillMaxSize())
    }
    Box(Modifier.fillMaxSize().drawWithCache {
     val dissolve=Brush.verticalGradient(listOf(Color.Black.copy(alpha=.38f),Color.Transparent,Color.Transparent))
     onDrawBehind {drawRect(dissolve)}
    })
   }
   Column(Modifier.fillMaxWidth().padding(horizontal=26.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    val source=signal.source
    val format=if(source!=null && source.sampleRate>0) buildList {
     add(source.mimeType?.substringAfter('/')?.uppercase() ?: "Audio");source.bitsPerSample?.let {add("$it-bit")};add("${rateLabel(source.sampleRate)} kHz")
     track?.bitrate?.let {add("$it kbps")};add(when(source.channels) {1->"Mono";2->"Stereo";else->"${source.channels}ch"})
    }.joinToString(" · ") else track?.formatLabel() ?: "Format unavailable"
    if(showTechnicalSpecs) Text(format,Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    if(showReplayGainInfo) {
     val replayGain=track?.let {listOfNotNull(it.replayGainTrack?.let {gain -> "Track $gain"},it.replayGainAlbum?.let {gain -> "Album $gain"})}.orEmpty()
     if(replayGain.isNotEmpty()) Text("ReplayGain tags · ${replayGain.joinToString(" · ")}",Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    }
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
     Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
      Text(p.title,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold,color=white)
      Text(p.artist,style=MaterialTheme.typography.titleMedium,color=muted)
     }
     Surface(shape=CircleShape,color=white.copy(alpha=.10f)) {CompositionLocalProvider(LocalContentColor provides if(liked) MaterialTheme.colorScheme.primary else white) {SymbolButton(Symbol.Heart,if(liked) "Remove from liked music" else "Like track",onFavorite)}}
    }
    Column {
     lines.getOrNull(active)?.let { line -> Text("♪  "+line.text, Modifier.fillMaxWidth().clickable { section=1 }, maxLines=1, overflow=TextOverflow.Ellipsis, style=MaterialTheme.typography.bodySmall,color=muted) }
     SlimSlider(value=seeking ?: p.positionMs.toFloat().coerceIn(0f,p.durationMs.coerceAtLeast(1).toFloat()),
      onValueChange={seeking=it},onValueChangeFinished={seeking?.let {onSeek(it.toLong())};seeking=null},
      valueRange=0f..p.durationMs.coerceAtLeast(1).toFloat(),enabled=p.durationMs>0,
      color=white)
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
      Text(time(seeking?.toLong() ?: p.positionMs),style=MaterialTheme.typography.labelSmall,color=muted)
      TextButton({section=2}) {Glyph(Symbol.Route,Modifier.size(16.dp));Spacer(Modifier.width(5.dp));Text(if(signal.source?.mimeType=="audio/flac" && (signal.source?.bitsPerSample ?: 0)>=24) "Hi-Res Lossless" else "Signal Path",style=MaterialTheme.typography.labelSmall,color=white)}
      Text("-${time((p.durationMs-(seeking?.toLong() ?: p.positionMs)).coerceAtLeast(0))}",style=MaterialTheme.typography.labelSmall,color=muted)
     }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
     IconButton(onPrevious,Modifier.size(58.dp).semantics {contentDescription="Previous track"}) {Glyph(Symbol.Previous,Modifier.size(34.dp))}
     IconButton(onToggle,Modifier.size(80.dp).semantics {contentDescription=if(p.playing) "Pause playback" else "Start playback"}) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(54.dp))}
     IconButton(onNext,Modifier.size(58.dp).semantics {contentDescription="Next track"}) {Glyph(Symbol.Next,Modifier.size(34.dp))}
    }
    HardwareVolume(white)
    Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
     SymbolButton(Symbol.Lyrics,"Synchronized lyrics",{section=1})
     SymbolButton(Symbol.Route,"Output route and signal path",{section=2})
     SymbolButton(Symbol.Queue,"Up Next queue",{section=3})
    }
    Text(signal.outputName()+" · "+signal.fidelityLabel(),Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    if(p.buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
    p.error?.let {Text(it,color=Color(0xFFFFA4A4))}
    Spacer(Modifier.height(32.dp))
   }
    Column(Modifier.fillMaxWidth().topChromeInsets().then(dragHandle),horizontalAlignment=Alignment.CenterHorizontally) {
     Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(white.copy(alpha=.45f)).clickable(onClick=dismiss))
     Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
      SymbolButton(Symbol.Down,"Close Now Playing",dismiss)
      Text("Playing from ${p.album.ifBlank {"Local collection"}}",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,maxLines=1,color=white)
      SymbolButton(Symbol.More,"Track options",onMore)
     }
    }
   }
  }
  }
  }
 }
 if(section==2) SignalPathSheet(signal,backend,onBackend,{section=0})
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun SlimSlider(value:Float,onValueChange:(Float)->Unit,modifier:Modifier=Modifier,
 valueRange:ClosedFloatingPointRange<Float>,onValueChangeFinished:()->Unit,color:Color,enabled:Boolean=true) {
 Slider(value=value,onValueChange=onValueChange,modifier=modifier,enabled=enabled,valueRange=valueRange,onValueChangeFinished=onValueChangeFinished,
  thumb={Box(Modifier.size(10.dp).background(color,CircleShape))},
  track={state ->
   Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(color.copy(alpha=.22f))) {
    Box(Modifier.fillMaxHeight().fillMaxWidth((state.value/valueRange.endInclusive).coerceIn(0f,1f)).background(color))
   }
  })
}

@Composable private fun HardwareVolume(color: Color) {
 val manager=LocalContext.current.getSystemService(Context.AUDIO_SERVICE) as AudioManager
 var value by remember {mutableFloatStateOf(manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat())}
 val max=manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
 var dragging by remember {mutableStateOf(false)}
 val lifecycleOwner=androidx.lifecycle.compose.LocalLifecycleOwner.current
 LaunchedEffect(manager,lifecycleOwner) {lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {while(true) {if(!dragging) value=manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat();delay(500)}}}
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
  Glyph(Symbol.SpeakerLow,Modifier.size(18.dp))
  SlimSlider(value.coerceIn(0f,max.toFloat()),{value=it;dragging=true},Modifier.weight(1f),valueRange=0f..max.toFloat(),onValueChangeFinished={manager.setStreamVolume(AudioManager.STREAM_MUSIC,value.toInt(),0);dragging=false},color=color)
  Glyph(Symbol.SpeakerHigh,Modifier.size(18.dp))
 }
}

private data class QueueRowEntry(val key: String, val track: Track)

@Composable
private fun QueueCanvas(
 p: PlaybackState,track: Track?,queueTracks: List<Track>,liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,
 onSeek: (Long)->Unit,onToggle: ()->Unit,onPrevious: ()->Unit,onNext: ()->Unit,onShuffle: ()->Unit,onRepeat: ()->Unit,
 onQueue: (Int)->Unit,onMoveQueue: (Int,Int)->Unit,autoPlay: Boolean,onAutoPlay: (Boolean)->Unit,
 onLyrics: ()->Unit,onCloseQueue: ()->Unit,white: Color,muted: Color,modifier: Modifier,
 lyrics: List<LyricLine>?,activeLine: Int,lyricOffset: Long,outputName: String,
 data: OfflineLyrics,romaji: Boolean,onRomaji: ()->Unit,onProviders: ()->Unit,
) {
 val currentIndex=remember(p.queue,p.currentId){ p.queue.indexOfFirst {it.id==p.currentId} }
 val firstUpcoming=if(currentIndex>=0) currentIndex+1 else 0
 val upcoming=remember(p.queue,firstUpcoming) { p.queue.drop(firstUpcoming) }
 val queueEntries=remember(upcoming) {
  val occurrences=mutableMapOf<String,Int>()
  upcoming.map { item ->
   val occurrence=occurrences[item.id] ?: 0
   occurrences[item.id]=occurrence+1
   QueueRowEntry(item.id + ":" + occurrence,item)
  }
 }
 val listState=rememberLazyListState()
 var dockVisible by remember(p.currentId, lyrics) { mutableStateOf(true) }
 val interaction = listState.interactionSource
 val manuallyScrolling by interaction.collectIsDraggedAsState()
 var following by remember(p.currentId, lyrics) { mutableStateOf(true) }
 val romanized = if (romaji) data.romanized else emptyMap()
 LaunchedEffect(manuallyScrolling) { if(manuallyScrolling) following=false }
 LaunchedEffect(activeLine,following,lyrics) { if(lyrics!=null && following && activeLine in lyrics.indices) listState.animateScrollToItem(activeLine) }
 LaunchedEffect(listState) {
  var previous=0L
  snapshotFlow { listState.firstVisibleItemIndex.toLong().shl(32)+listState.firstVisibleItemScrollOffset }.collect { current ->
   if((lyrics==null || !following) && (current!=previous || current==0L)) dockVisible=current<=previous
   previous=current
  }
 }
 val latestOnMove by rememberUpdatedState(onMoveQueue)
 val latestFirstUpcoming by rememberUpdatedState(firstUpcoming)
 var heldKey by remember {mutableStateOf<String?>(null)}
 var heldCenter by remember {mutableFloatStateOf(0f)}
 var heldIndex by remember {mutableIntStateOf(-1)}
 var seeking by remember(p.currentId) {mutableStateOf<Float?>(null)}
 Column(Modifier.fillMaxSize().topChromeInsets().navigationBarsPadding().padding(horizontal=20.dp).padding(bottom=4.dp)) {
  Box(Modifier.fillMaxWidth().height(24.dp).then(modifier),contentAlignment=Alignment.Center) {
   Box(Modifier.size(36.dp,4.dp).background(white.copy(alpha=.45f),CircleShape))
  }
  Row(Modifier.fillMaxWidth().clickable { dockVisible=true;following=true }.padding(bottom=17.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp)) {
   CoverArt(track,Modifier.size(44.dp),cornerRadius=11.dp, pixels=128)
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
    Text(if(lyrics==null) "Next from: "+p.album.ifBlank {"Local queue"} else "Lyrics by "+data.source.label,modifier=Modifier.clickable(enabled=lyrics!=null,onClick=onProviders),style=MaterialTheme.typography.bodySmall,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
   }
   if(lyrics!=null) {
    FilterChip(romaji,onRomaji,label={Text("文A")},modifier=Modifier.semantics { contentDescription="Romanize Japanese" })
   }
   if(lyrics!=null) IconButton(onProviders, Modifier.semantics { contentDescription="Lyrics provider" }) { Text("🌐") }
   TextButton(if(lyrics==null) onCloseQueue else onLyrics) {Text("Done",color=white)}
  }
  if(lyrics!=null) LazyColumn(state=listState,modifier=Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(vertical=32.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
   if(lyrics.isEmpty()) item { Text("No lyrics here. Choose a lyrics provider.",color=muted) }
   itemsIndexed(lyrics) { index,line ->
    val emphasis by animateFloatAsState(if(!data.synced || index==activeLine) 1f else .42f,sheetSpring,label="lyric emphasis")
    Column(Modifier.fillMaxWidth().clickable(enabled=data.synced) { following=true;onSeek((line.timeMs-lyricOffset).coerceIn(0,p.durationMs)) }.graphicsLayer { alpha=emphasis }) {
     Text(line.text,style=MaterialTheme.typography.headlineMedium,color=white)
     romanized[index]?.let {Text(it,style=MaterialTheme.typography.titleMedium,color=muted)}
    }
   }
  } else if(upcoming.isEmpty()) {
   Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {Text("Your queue is empty.",style=MaterialTheme.typography.bodyMedium,color=muted)}
  } else LazyColumn(state=listState,modifier=Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(bottom=12.dp)) {
   itemsIndexed(queueEntries,key={_,entry -> entry.key}) {index,entry ->
    val item=entry.track
    val localTrack=queueTracks.find {it.id==item.id} ?: item
    val held=heldKey==entry.key
    Row(
     Modifier.fillMaxWidth().heightIn(min=60.dp)
      .animateItem(fadeInSpec=null,fadeOutSpec=null,placementSpec=tween(210,easing=FastOutSlowInEasing))
      .graphicsLayer {translationY=if(held) listState.layoutInfo.visibleItemsInfo.firstOrNull {it.key==entry.key}?.let {heldCenter-it.offset-it.size/2f} ?: 0f else 0f
       scaleX=if(held) 1.025f else 1f;scaleY=if(held) 1.025f else 1f}
      .then(if(held) Modifier.zIndex(1f) else Modifier)
      .clickable {onQueue(firstUpcoming+index)}.padding(vertical=6.dp),
     verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(11.dp),
    ) {
     CoverArt(localTrack,Modifier.size(44.dp),cornerRadius=10.dp, pixels=128)
     Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
      Text(item.title,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall,color=white)
      Text(item.artist,maxLines=1,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.bodySmall,color=muted)
     }
    Box(
     Modifier.size(44.dp).semantics {contentDescription="Drag to reorder " + item.title}.pointerInput(entry.key) {
      detectDragGestures(
       onDragStart={
        listState.layoutInfo.visibleItemsInfo.firstOrNull {it.key==entry.key}?.let {info ->
         heldKey=entry.key;heldIndex=info.index;heldCenter=info.offset+info.size/2f
        }
       },
       onDragEnd={heldKey=null;heldIndex=-1},
       onDragCancel={heldKey=null;heldIndex=-1},
       onDrag={change,amount ->
        change.consume()
        if(heldKey==entry.key) {
         heldCenter+=amount.y
         val visible=listState.layoutInfo.visibleItemsInfo
         val dragged=visible.firstOrNull {it.key==entry.key}
         val target=visible.filter {it.key!=entry.key && it.index in 0 until queueEntries.size}
          .minByOrNull {kotlin.math.abs(it.offset+it.size/2f-heldCenter)}
         if(dragged!=null && target!=null && dragged.index==heldIndex && target.index!=heldIndex) {
          latestOnMove(latestFirstUpcoming+heldIndex,latestFirstUpcoming+target.index)
          heldIndex=target.index
         } else if(dragged!=null && dragged.index!=heldIndex) heldIndex=dragged.index
        }
       },
      )
     },
     contentAlignment=Alignment.Center,
    ) {Text("⠿",style=MaterialTheme.typography.titleLarge,color=if(held) white else muted)}
    }
   }
  }
  AnimatedVisibility(dockVisible,enter=slideInVertically(tween(230,easing=panelEasing)) { it/3 }+fadeIn()+androidx.compose.animation.expandVertically(tween(230,easing=panelEasing)),exit=slideOutVertically(tween(170)) { it/3 }+fadeOut()+androidx.compose.animation.shrinkVertically(tween(170))) {
  Column(Modifier.fillMaxWidth().padding(top=8.dp),verticalArrangement=Arrangement.spacedBy(5.dp)) {
   SlimSlider(value=seeking ?: p.positionMs.toFloat().coerceIn(0f,p.durationMs.coerceAtLeast(1).toFloat()),
    onValueChange={seeking=it},onValueChangeFinished={seeking?.let {onSeek(it.toLong())};seeking=null},
    valueRange=0f..p.durationMs.coerceAtLeast(1).toFloat(),enabled=p.durationMs>0,
    color=white)
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
    Text(time(seeking?.toLong() ?: p.positionMs),style=MaterialTheme.typography.labelSmall,color=muted)
    Text("-"+time((p.durationMs-(seeking?.toLong() ?: p.positionMs)).coerceAtLeast(0)),style=MaterialTheme.typography.labelSmall,color=muted)
   }
   Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
    IconButton(onPrevious,Modifier.size(52.dp)) {Glyph(Symbol.Previous,Modifier.size(29.dp))}
    IconButton(onToggle,Modifier.size(66.dp)) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(40.dp))}
    IconButton(onNext,Modifier.size(52.dp)) {Glyph(Symbol.Next,Modifier.size(29.dp))}
   }
   HardwareVolume(white)
   Row(Modifier.fillMaxWidth().padding(top=2.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
    TextButton(onLyrics) {Glyph(Symbol.Lyrics,Modifier.size(18.dp));Spacer(Modifier.width(5.dp));Text("Lyrics",color=white)}
    Surface(shape=RoundedCornerShape(26.dp),color=white.copy(alpha=.11f)) {
     Row(verticalAlignment=Alignment.CenterVertically) {
      CompositionLocalProvider(LocalContentColor provides if(p.shuffle) MaterialTheme.colorScheme.primary else white) {SymbolButton(Symbol.Shuffle,"Toggle shuffle",onShuffle)}
      CompositionLocalProvider(LocalContentColor provides if(p.repeatMode>0) MaterialTheme.colorScheme.primary else white) {SymbolButton(Symbol.Repeat,"Repeat mode "+p.repeatMode,onRepeat)}
      TextButton({onAutoPlay(!autoPlay)}) {Text(if(autoPlay) "AUTO ON" else "AUTO",style=MaterialTheme.typography.labelSmall,color=if(autoPlay) MaterialTheme.colorScheme.primary else white)}
     }
    }
    TextButton(onCloseQueue) {Glyph(Symbol.Queue,Modifier.size(18.dp));Spacer(Modifier.width(5.dp));Text("Queue",color=white)}
   }
   Text(outputName,Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
  }
  }
 }
}


internal fun shouldDismissPlayer(fraction: Float, velocity: Float) =
 fraction >= .18f && velocity > -.7f || fraction >= .025f && velocity > 1f
