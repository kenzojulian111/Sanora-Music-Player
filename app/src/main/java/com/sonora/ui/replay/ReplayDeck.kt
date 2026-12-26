package com.sonora.ui.replay

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.sonora.R
import android.graphics.Bitmap
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.*
import androidx.lifecycle.compose.*
import com.sonora.data.history.*
import com.sonora.player.ReplayState
import kotlinx.coroutines.*
import kotlin.math.abs

@Composable internal fun ReplayDeck(stats: ReplayState, years: List<Int>, select: (ReplayRange)->Unit, close: ()->Unit) {
    Dialog(close, DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        val year = requireNotNull(stats.range.year)
        key(year) { DeckBody(stats,year,years,select,close) }
    }
}

@Composable private fun DeckBody(stats: ReplayState, year: Int, years: List<Int>, select: (ReplayRange)->Unit, close: ()->Unit) {
    val resources = LocalResources.current
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val life by lifecycle.currentStateAsState()
    val active = life.isAtLeast(Lifecycle.State.STARTED)
    val resolver = context.contentResolver
    fun canAnimate() = Settings.Global.getFloat(resolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f) != 0f
    var motion by remember { mutableStateOf(canAnimate()) }
    DisposableEffect(resolver) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { motion = canAnimate() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),false,observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    val haptic = LocalHapticFeedback.current
    val s = stats.summary
    val theme = remember { ReplayThemeSpec(year) }
    val pager = rememberPagerState { 9 }
    val cards = rememberPagerState { 3 }
    val page = pager.settledPage
    val scope = rememberCoroutineScope()
    val toast = remember { SnackbarHostState() }
    var paused by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pull by remember { mutableFloatStateOf(0f) }
    val offset by animateFloatAsState(pull,if (motion) spring(.76f,320f) else snap(),label="Dismiss")
    val zoom by animateFloatAsState(if (held && motion) .985f else 1f,label="Hold")
    val clock = remember(page,s.unlocked) { mutableFloatStateOf(if (paused) 1.6f else 0f) }
    val artTracks = remember(s) { (s.covers()+s.artists+s.songs).map { it.track } }
    val art by key(artTracks) { produceState<Covers?>(null) {
        value = try { withContext(Dispatchers.IO) { s.loadArt(context) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    } }
    val spot = remember(stats) { s.spotlight(year,stats.previous) }
    val poster = remember(s,spot,art) { ReplayPoster(s,theme,spot,art.orEmpty(),context.applicationContext) }
    val running = active && motion && !paused && !held && !busy && !pager.isScrollInProgress && page < 8
    LaunchedEffect(running,clock) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            clock.floatValue += (now-last).coerceAtMost(100_000_000L)/1e9f
            last = now
            if (s.unlocked && clock.floatValue >= 7f) {
                scope.launch { pager.animateScrollToPage(page+1) }
                break
            }
        }
    }
    LaunchedEffect(page) { if (page != 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    fun go(dest: Int) { scope.launch {
        if (motion) pager.animateScrollToPage(dest.coerceIn(0,8)) else pager.scrollToPage(dest.coerceIn(0,8))
    } }
    fun export(kind: Poster, save: Boolean, uri: android.net.Uri? = null) {
        if (busy || art == null) return
        busy = true
        scope.launch {
            try {
                val bitmap = withContext(Dispatchers.Default) { poster.render(kind,1080) }
                try {
                    if (!save) shareReplay(context,bitmap,"$year-${kind.name}")
                    else withContext(Dispatchers.IO) {
                        if (uri != null) writeReplay(context,uri,bitmap)
                        else if (android.os.Build.VERSION.SDK_INT >= 29) saveReplay(context,bitmap)
                    }
                } finally { bitmap.recycle() }
                if (save) scope.launch { toast.showSnackbar(resources.getString(R.string.replay_saved)) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { scope.launch { toast.showSnackbar(resources.getString(R.string.replay_failed)) } }
            catch (_: OutOfMemoryError) { scope.launch { toast.showSnackbar(resources.getString(R.string.replay_memory)) } }
            finally { busy = false }
        }
    }
    val selected = Poster.entries[cards.settledPage]
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) export(selected,true,uri)
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationY=offset; scaleX=zoom; scaleY=zoom }.background(Color(INK))
        .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd={
            if (pull > size.height*.16f) close()
            pull=0f
        },onDragCancel={pull=0f}) { _, dy -> pull=(pull+dy).coerceAtLeast(0f) } }) {
        if (page < 8) ReplayAuraBackground(theme,clock,if (page==2) s.genres.firstOrNull()?.name else null,
            Modifier.fillMaxSize().graphicsLayer {
                translationX = -pager.currentPageOffsetFraction*size.width*.3f
                val grow = if (motion && page==0) (1f-clock.floatValue).coerceAtLeast(0f) else 0f
                scaleX=1.32f-grow*.32f; scaleY=scaleX
            })
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(.64f),Color.Black.copy(.18f),Color(INK)))))
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (s.unlocked) Row(Modifier.fillMaxWidth().padding(14.dp,8.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                repeat(9) { i -> Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(Color.White.copy(.24f))) {
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        transformOrigin=TransformOrigin(0f,.5f)
                        scaleX=when { i<page -> 1f; i>page -> 0f; !motion || page==8 -> 1f; else -> (clock.floatValue/7).coerceAtMost(1f) }
                    }.background(Color.White))
                } }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=10.dp),verticalAlignment=Alignment.CenterVertically) {
                Row(Modifier.clip(CircleShape).background(Color.White.copy(.13f)).horizontalScroll(rememberScrollState())) {
                    (listOf(year)+years).distinct().forEach { y ->
                        Text(y.toString(), Modifier.clip(CircleShape).background(if (year==y) Color.White else Color.Transparent)
                            .clickable(enabled=y!=year) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); select(ReplayRange(y)) }
                            .padding(12.dp,9.dp),color=if (year==y) Color.Black else Color.White,fontWeight=FontWeight.Bold)
                    }
                }
                if (s.unlocked && page<8) {
                    if (motion) TextButton({ paused=!paused }) { Text(if (paused) "Play" else "Pause",color=Color.White) }
                    TextButton({ when (page) {
                        3 -> if (s.artists.isNotEmpty()) export(Poster.Artist,false) else go(8)
                        7 -> export(Poster.Number,false)
                        else -> go(8)
                    } },enabled=!busy && art!=null) { Text("Share",color=Color.White) }
                }
                TextButton(close) { Text("Close",color=Color.White) }
            }
            if (!s.unlocked) {
                Column(Modifier.fillMaxSize().padding(28.dp),verticalArrangement=Arrangement.Center) {
                    Text(ReplayYear(year).signature,color=Color.White,fontWeight=FontWeight.Black, fontSize=26.sp)
                    Text(stringResource(R.string.unlock_replay),color=Color.White,fontSize=36.sp,lineHeight=40.sp,fontWeight=FontWeight.Bold)
                    Spacer(Modifier.height(26.dp))
                    LinearProgressIndicator({ minOf(1f,s.plays/3f,s.listenedMs/60000f) },Modifier.fillMaxWidth())
                    Text(stringResource(R.string.replay_progress, s.plays, s.listenedMs / 1000),color=Color.White)
                }
            } else HorizontalPager(pager,Modifier.weight(1f).fillMaxWidth()) { i ->
                if (i==8) {
                    Column(Modifier.fillMaxSize(),horizontalAlignment=Alignment.CenterHorizontally) {
                        Text("${cards.currentPage+1} / 3    ${Poster.entries[cards.currentPage].title}",color=Color.White,fontWeight=FontWeight.Bold)
                        HorizontalPager(cards,Modifier.weight(1f).padding(vertical=12.dp),contentPadding=PaddingValues(horizontal=26.dp),pageSpacing=12.dp) { index ->
                            val kind = Poster.entries[index]
                            val preview by produceState<Bitmap?>(null,poster,art!=null) {
                                value=null
                                if (art!=null) value=try { withContext(Dispatchers.Default) { poster.render(kind,540) } }
                                catch (e: CancellationException) { throw e }
                                catch (_: Exception) { toast.showSnackbar(resources.getString(R.string.preview_error)); null }
                            }
                            Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
                                preview?.let { Image(it.asImageBitmap(),kind.title,Modifier.aspectRatio(9f/16).clip(RoundedCornerShape(20.dp))) }
                            }
                        }
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            val enabled = !busy && !cards.isScrollInProgress && art!=null
                            TextButton({ go(0) }) { Text("Restart",color=Color.White) }
                            OutlinedButton({ if (android.os.Build.VERSION.SDK_INT >= 29) export(selected,true)
                                else destination.launch(replayFilename("$year-${selected.name}")) },enabled=enabled) { Text("Save",color=Color.White) }
                            Spacer(Modifier.width(8.dp))
                            Button({ export(selected,false) },enabled=enabled) { Text(if (busy) "…" else "Share PNG") }
                        }
                    }
                } else Box(Modifier.fillMaxSize().graphicsLayer {
                    val d=abs(pager.getOffsetDistanceInPages(i)).coerceAtMost(1f)
                    if (motion) { scaleX=1f+d*(if (i==page) -.06f else .04f); scaleY=scaleX; alpha=1f-.4f*d }
                }.pointerInput(i) { detectTapGestures(onPress={
                    held=true
                    try { tryAwaitRelease() } finally { held=false }
                },onLongPress={ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },onTap={ go(i+if(it.x<size.width/2) -1 else 1) }) }) {
                    Story(i,s,poster,clock,motion && page==i, pager)
                }
            }
        }
        SnackbarHost(toast,Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}
