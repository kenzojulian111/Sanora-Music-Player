package com.sonora.ui.nowplaying

import androidx.compose.ui.res.stringResource
import com.sonora.R
import com.sonora.ui.components.FloatingMenuState
import android.content.Context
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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.selected
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import com.sonora.ui.theme.MotionTokens
import com.sonora.ui.theme.rememberReduceMotionEnabled
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.glass.SonoraLiquidGlassSurface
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
import androidx.compose.foundation.combinedClickable
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt


internal data class QueueRowEntry(val key: String, val track: Track)

@Composable
private fun LyricSelectionHeader(selection: LyricSelectionState) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
            SymbolButton(Symbol.Close, stringResource(R.string.lyric_cancel), selection::cancel)
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.lyric_select), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold, color = Color.White)
            Text(stringResource(R.string.lyric_selected, selection.count, MAX_LYRIC_SELECTION),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = SonoraTokens.Accent)
        }
    }
}

/** Keep asynchronous tokenization away from the measured lyric and reading pair. */
@Composable
private fun LyricReadingTools(
    lyrics: List<LyricLine>, activeLine: Int, mode: String, state: LazyListState, muted: Color, edit: (String) -> Unit,
) {
    val index = if (activeLine in lyrics.indices) activeLine else state.firstVisibleItemIndex
    val text = lyrics.getOrNull(index)?.text.orEmpty()
    val words by key(text) {
        produceState(emptyList<String>()) {
            value = withContext(Dispatchers.Default) { JapaneseRomajiConverter.tokens(text).distinct() }
        }
    }
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.readings_help, mode), modifier = Modifier.weight(1f),
            color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (words.isNotEmpty()) key(text) {
            LazyRow(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(words, key = { _, word -> word }) { _, word ->
                    Text(word, Modifier.clip(RoundedCornerShape(12.dp))
                        .combinedClickable(onClick = { edit(word) }, onLongClick = { edit(word) })
                        .padding(12.dp), color = SonoraTokens.Accent)
                }
            }
        }
    }
}

@Composable
internal fun QueueCanvas(
 p: PlaybackState,track: Track?,queueTracks: List<Track>,liked: Boolean,onFavorite: ()->Unit,menu: FloatingMenuState,
 onSeek: (Long)->Unit,onToggle: ()->Unit,onPrevious: ()->Unit,onNext: ()->Unit,onShuffle: ()->Unit,onRepeat: ()->Unit,
 onQueue: (Int)->Unit,onMoveQueue: (Int,Int)->Unit,autoPlay: Boolean,onAutoPlay: (Boolean)->Unit,
 onLyrics: ()->Unit,onCloseQueue: ()->Unit,white: Color,muted: Color,headerDrag: Modifier,
 lyrics: List<LyricLine>?,activeLine: Int,positionMs: () -> Long,onInnerListAtTop:(Boolean)->Unit,outputName: String,
 data: OfflineLyrics,mode:String,onRomaji: ()->Unit,onEdit:(String)->Unit,onProviders: ()->Unit,autoHideSuspended: Boolean,offlineShuffleMode: OfflineShuffleMode,
 selection: LyricSelectionState, offsetMs: Long = 0L, lyricCredit: String? = null,
) {
 val session by PlaybackRuntime.session.collectAsStateWithLifecycle()
 val shuffled = session?.shuffleEnabled?.collectAsStateWithLifecycle()?.value ?: p.shuffle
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
 val selectingLyrics = lyrics != null && selection.selecting
 val listState=key(p.currentId, if (lyrics == null) firstUpcoming else 0, lyrics, lyrics == null && shuffled) { rememberLazyListState() }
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
 val reduced = rememberReduceMotionEnabled()
 val visible = rememberPlaybackVisible() && com.sonora.ui.theme.LocalMotionActive.current
 val visibleHeight = remember(listState) { mutableIntStateOf(0) }
 val visibleItems by rememberVisibleLyrics(listState, visibleHeight)
 val lyricPosition = remember(positionMs, offsetMs) {
  { effectiveLyricsPositionMs(positionMs(), offsetMs) }
 }
 val activeLyric = lyrics?.getOrNull(activeLine)
 val lyricsFrameClock = if (activeLyric?.hasTrueWordSync == true && visible && !reduced && !selectingLyrics) {
  val needsFrames by remember(listState, activeLine, activeLyric, lyricPosition) {
   derivedStateOf(structuralEqualityPolicy()) {
    val words = activeLyric.wordTimings
    val now = lyricPosition()
    words.isNotEmpty() && now >= words.first().startMs && now < words.last().endMs &&
     activeLine in visibleItems
   }
  }
  key(offsetMs) { rememberLyricsFrameClock(p.currentId, lyricPosition, p.playing && !p.buffering && needsFrames) }
 } else null
 val manualScrollActive = manuallyScrolling || (!following && listState.isScrollInProgress)
 LaunchedEffect(touched, autoHideSuspended, touching, manualScrollActive, reduced, lyrics, p.playing, visible, selectingLyrics, following) {
  if (!visible) return@LaunchedEffect
  if (lyrics != null && (!p.playing || reduced || lyrics.isEmpty() || selectingLyrics || !following)) {
   focused = false
   dockVisible = true
   return@LaunchedEffect
  }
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
 val scrollControl = remember(listState, density, selection) {
  object : NestedScrollConnection {
   var travel = 0f
   override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
    if (source != NestedScrollSource.UserInput) return Offset.Zero
     if (consumed.y != 0f) {
      if (lyrics != null && !selection.selecting) following = false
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
 LaunchedEffect(listState, scrollControl) {
  // A bigger viewport can itself reach the start of a short list. Only a gesture should reveal the dock.
  snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
   if (!scrolling) scrollControl.travel = 0f
  }
 }
 val resume = resumeLyricsAfterIdle(lyrics != null && data.synced, visible, following,
  manualScrollActive || touching, selectingLyrics, autoHideSuspended)
 LaunchedEffect(listState, resume, touched) {
  if (resume) {
   delay(LYRIC_IDLE_MS)
   if (!listState.isScrollInProgress && !touching && !selection.selecting) following = true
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
 LaunchedEffect(heldKey, listState, visible) {
  if (heldKey == null || !visible) return@LaunchedEffect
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
 val watchTouches = if (lyrics == null || selectingLyrics) Modifier else Modifier.then(
  if (focused) Modifier.semantics { onClick("Show lyrics controls") { showControls();true } } else Modifier
 ).pointerInput(listState) {
  awaitEachGesture {
   awaitFirstDown(requireUnconsumed=false, pass=PointerEventPass.Initial)
   // Leave the first down available for a long press even when controls are hidden.
   val wake = focused
   if (!wake) showControls()
   touching=true
   try {
    while (awaitPointerEvent(PointerEventPass.Final).changes.any { it.pressed }) Unit
   } finally {
    if (wake) showControls()
    touching=false
    touched++
   }
  }
 }
  var lyricsHeight by remember { mutableIntStateOf(0) }
  val readability = if (lyrics == null) Modifier else Modifier.drawWithCache {
   val shade = Brush.verticalGradient(
    0f to Color.Black.copy(alpha=.60f), .44f to Color.Black.copy(alpha=.55f),
    1f to Color.Black.copy(alpha=.63f),
   )
   onDrawBehind { drawRect(shade) }
  }
  Column(Modifier.fillMaxSize().then(readability).then(watchTouches).topChromeInsets().navigationBarsPadding().padding(horizontal=20.dp).padding(bottom=12.dp)
   .onSizeChanged { if (lyrics != null) lyricsHeight = it.height - with(density) { 24.dp.roundToPx() } }) {
  if (selectingLyrics) LyricSelectionHeader(selection) else {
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
   Box {
    CoverArt(track,Modifier.size(46.dp),cornerRadius=11.dp, pixels=128)
    com.sonora.ui.theme.MiniEqualizer(Modifier.align(Alignment.Center), p.playing && !p.buffering)
   }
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
      SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {CompositionLocalProvider(LocalContentColor provides if(liked) SonoraTokens.Accent else white) {SymbolButton(Symbol.Star,"Favorite current track",onFavorite)}}
     PlayerMenuAnchor(menu) { show ->
       SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {SymbolButton(Symbol.More,stringResource(R.string.menu_track_options),show)}
     }
    }
   }
  }
  if (lyrics == null) Row(Modifier.fillMaxWidth().padding(bottom=4.dp),verticalAlignment=Alignment.CenterVertically) {
   Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
    Text("Queue",style=MaterialTheme.typography.titleLarge.copy(fontWeight=FontWeight.Bold),color=white)
    val currentIsLocal = p.queue.getOrNull(p.queueIndex)?.uri?.let { !it.startsWith("ytm:") && !it.startsWith("addon:") } == true
    val nextFrom = if (shuffled && currentIsLocal) "Next from: Local · " +
        if (offlineShuffleMode == OfflineShuffleMode.BY_GENRE) "Genre shuffle" else "Random shuffle"
        else "Next from: " + p.album.ifBlank {"Local queue"}
    Text(if (selecting) stringResource(R.string.choose_next) else nextFrom,
        style=MaterialTheme.typography.bodySmall,color=muted,maxLines=1,overflow=TextOverflow.Ellipsis)
   }
   if (upcoming.size > 1) {
    TextButton({ selecting = !selecting }) { Text(if (selecting) "Cancel" else "Select", color=white) }
   }
   // No Done button: dismiss via drag handle, Back, or the Queue icon.
  }
  }
  }
  }
  if (lyrics != null && lyrics.isEmpty()) {
   Column(Modifier.weight(1f).fillMaxWidth(), verticalArrangement=Arrangement.Center,
    horizontalAlignment=Alignment.CenterHorizontally) {
    Text(stringResource(R.string.not_found_lyrics),style=MaterialTheme.typography.titleMedium,color=white)
    TextButton(onClick=onProviders) { Text("Search manually", color=white) }
   }
  } else if (lyrics != null) BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds()
   .onSizeChanged { visibleHeight.intValue = it.height }) {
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
   val follower = remember(listState) { LyricFollower() }
   val target = focusedIndex.takeIf {
    visible && following && !manuallyScrolling && !selectingLyrics && !autoHideSuspended &&
     data.synced && it in lyrics.indices
   }
   LaunchedEffect(follower, target, reduced, romanized) {
    if (target != null) follower.follow(listState, target, reduced)
   }
   // Measure a stable list behind the dock. Moving its origin by the same fraction
   // as the lyric anchor keeps the active pair at 31% of the visible viewport.
   val pinned = data.synced && lyricsHeight > 0
   val fullHeight = if (pinned) with(density) { lyricsHeight.toDp() } else maxHeight
   val anchor = if (data.synced) fullHeight * LYRIC_ANCHOR else 24.dp
   val viewport = if (!pinned) Modifier else Modifier.layout { measurable, constraints ->
    val height = maxOf(lyricsHeight, constraints.maxHeight)
    val child = measurable.measure(constraints.copy(minHeight=height, maxHeight=height))
    layout(child.width, constraints.maxHeight) {
      child.placeRelative(0, ((constraints.maxHeight - height) * LYRIC_ANCHOR).roundToInt())
    }
   }
   val blur = rememberLyricBlur(visible)
   val haptic = LocalHapticFeedback.current
   var rejected by remember(selection, selectingLyrics) { mutableIntStateOf(0) }
   LaunchedEffect(rejected) {
    if (rejected != 0) {
     delay(1800)
     rejected = 0
    }
   }
   LazyColumn(state=listState, modifier=Modifier.fillMaxSize().then(viewport).nestedScroll(scrollControl),
    contentPadding=PaddingValues(top=anchor, bottom=if(data.synced) fullHeight - anchor else 84.dp),
    verticalArrangement=Arrangement.spacedBy(10.dp)) {
    itemsIndexed(lyrics, key={ index, _ -> index }, contentType={ _, _ -> "lyric" }) { index, line ->
     SyncedLine(line, lyrics.getOrNull(index+1)?.timeMs, romanized[index], data.synced, index == activeLine,
      focusedIndex, lyricPosition, if (index == activeLine) lyricsFrameClock else null, index,
      browsing = manuallyScrolling || !following, visible = visible, blurCache = blur,
      visibleItems = { visibleItems }, selection = selection, toggle = {
       when (selection.toggle(index, lyrics)) {
        LyricToggle.Limit -> {
         haptic.performHapticFeedback(HapticFeedbackType.Reject)
         rejected++
        }
        LyricToggle.Ignored -> Unit
        else -> {
         rejected = 0
         showControls()
        }
       }
      }) {
       // A tap waking the dock never seeks, while a hold can still start selection.
       if (!focused && !selection.selecting) {
        tappedFocus = index
        tapFocusAt = android.os.SystemClock.uptimeMillis()
        val seekTo = lyricSeekPositionMs(line.timeMs, offsetMs, p.durationMs)
        lyricsFrameClock?.seek(effectiveLyricsPositionMs(seekTo, offsetMs))
        onSeek(seekTo)
        following = true
       }
      }
    }
   }
   if (selectingLyrics) {
    if (rejected != 0) Text(stringResource(R.string.lyric_max_lines, MAX_LYRIC_SELECTION),
     Modifier.align(Alignment.BottomCenter).semantics { liveRegion = LiveRegionMode.Polite }
      .background(Color.Black.copy(.88f), CircleShape)
      .padding(horizontal=16.dp, vertical=10.dp), color=Color.White, style=MaterialTheme.typography.labelLarge)
   } else androidx.compose.animation.AnimatedVisibility(!focused, Modifier.align(Alignment.BottomCenter),
    enter=slideInVertically(tween(320, easing=androidx.compose.animation.core.FastOutSlowInEasing)) { it } + fadeIn(tween(280)),
    exit=slideOutVertically(tween(320, easing=androidx.compose.animation.core.FastOutSlowInEasing)) { it } + fadeOut(tween(280)),
   ) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween, verticalAlignment=Alignment.CenterVertically) {
     SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
      IconButton(onProviders, Modifier.semantics { contentDescription="Search lyrics or change provider" },
       colors=IconButtonDefaults.iconButtonColors(contentColor=Color.White)) { Glyph(Symbol.Globe) }
     }
     if (!following && data.synced) SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
      TextButton({ following = true; showControls() }) { Text("Follow lyrics",color=Color.White) }
     }
     SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
      IconButton(onRomaji, Modifier.semantics {
       contentDescription="Japanese reading mode"
       stateDescription=mode
      }) { Text("\u6587A",color=Color.White.copy(alpha=if(mode!="Original") 1f else .72f),fontWeight=FontWeight.Bold) }
     }
    }
   }
  } else if(upcoming.isEmpty()) {
   Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center) {Text(stringResource(R.string.empty_queue),style=MaterialTheme.typography.bodyMedium,color=muted)}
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
  if (selectingLyrics) {
   Button(onClick = { selection.preview = true },
    enabled = selection.count > 0 && !selection.preview,
    colors = ButtonDefaults.buttonColors(containerColor = SonoraTokens.Accent, contentColor = Color.Black),
    modifier = Modifier.fillMaxWidth().padding(top = 14.dp).heightIn(min = 52.dp)) {
    Text(stringResource(R.string.lyric_continue), fontWeight = FontWeight.Bold)
   }
  } else AnimatedVisibility(dockVisible && !focused,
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
   if (!lyrics.isNullOrEmpty() && mode != "Original") {
    LyricReadingTools(lyrics, activeLine, mode, listState, muted, onEdit)
   }
   if (!lyrics.isNullOrEmpty()) Text(lyricCredit ?: ("Lyrics by " + data.source.label + if (data.lowConfidence) " · Check match" else ""), Modifier.align(Alignment.CenterHorizontally).clickable(onClick=onProviders), style=MaterialTheme.typography.labelSmall, color=muted, maxLines=1, overflow=TextOverflow.Ellipsis)
   PlayerProgress(p.currentId, p.durationMs, positionMs, onSeek)
   Row(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
    SkipButton(Symbol.Previous, onPrevious, 29.dp, Modifier.size(52.dp))
    PlayPauseButton(p.playing, onToggle, Modifier.size(66.dp), 40.dp)
    SkipButton(Symbol.Next, onNext, 29.dp, Modifier.size(52.dp))
   }
   HardwareVolume()
     Column(Modifier.fillMaxWidth(), verticalArrangement=Arrangement.spacedBy(12.dp)) {
      Row(Modifier.fillMaxWidth().height(44.dp),verticalAlignment=Alignment.CenterVertically) {
       PlayerSectionButton(Symbol.Lyrics,"Toggle lyrics",lyrics != null,onLyrics,white)
       SonoraLiquidGlassSurface(Modifier.weight(1f).padding(horizontal=20.dp).height(44.dp), tier = LiquidGlassTier.LENS) {
        Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically) {
        PlayerDeckButton(Symbol.Shuffle,"Toggle shuffle",shuffled,onShuffle,Modifier.weight(1f).fillMaxHeight().semantics { selected = shuffled },white)
        Box(Modifier.width(.5.dp).height(24.dp).background(Color.White.copy(alpha=.18f)))
        Box(Modifier.weight(1f).fillMaxHeight()) {
         PlayerDeckButton(Symbol.Repeat,"Repeat mode "+p.repeatMode,p.repeatMode>0,onRepeat,Modifier.fillMaxSize(),white)
         if (p.repeatMode == 1) Text("1",Modifier.align(Alignment.Center).offset(y=5.dp),fontSize=8.sp,color=white)
        }
        Box(Modifier.width(.5.dp).height(24.dp).background(Color.White.copy(alpha=.18f)))
        PlayerDeckButton(null,if(autoPlay) "Autoplay on" else "Turn autoplay on",autoPlay,{onAutoPlay(!autoPlay)},Modifier.weight(1f).fillMaxHeight(),white)
        }
       }
       PlayerSectionButton(Symbol.Queue,"Toggle queue",lyrics == null,onCloseQueue,white)
      }
      Text(outputName,Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall.copy(fontSize=12.sp),color=muted.copy(alpha=.56f), maxLines=1, overflow=TextOverflow.Ellipsis)
     }
  }
  }
 }
}

