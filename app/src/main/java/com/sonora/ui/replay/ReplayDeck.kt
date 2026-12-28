package com.sonora.ui.replay

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.sonora.R
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.sonora.BuildConfig
import com.sonora.ui.glass.SonoraLiquidGlassSurface
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import com.sonora.ui.glass.rememberGlassCapture
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import androidx.compose.ui.res.painterResource

// null while decoding, LoadedAvatar(null) when the initial is the final result.
private class LoadedAvatar(val bitmap: Bitmap?)

@Composable internal fun ReplayDeck(stats: ReplayState, years: List<Int>, select: (ReplayRange)->Unit, close: ()->Unit,
                                    identity: ReplayIdentity?, showName: MutableState<Boolean>, reducedEffects: Boolean = false) {
    val year = requireNotNull(stats.range.year)
    var previewSlide by rememberSaveable(year) { mutableStateOf(false) }
    Dialog({ if (previewSlide) previewSlide = false else close() }, DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)) {
        key(year) { DeckBody(stats,year,years,select,close,identity,showName,reducedEffects,previewSlide) { previewSlide = it } }
    }
}

@Composable private fun DeckBody(stats: ReplayState, year: Int, years: List<Int>, select: (ReplayRange)->Unit, close: ()->Unit,
                                 identity: ReplayIdentity?, showNameState: MutableState<Boolean>, reducedEffects: Boolean,
                                 previewSlide: Boolean, setPreviewSlide: (Boolean) -> Unit) {
    var showName by showNameState
    val resources = LocalResources.current
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val life by lifecycle.currentStateAsState()
    val active = life.isAtLeast(Lifecycle.State.RESUMED)
    val resolver = context.contentResolver
    fun canAnimate() = Settings.Global.getFloat(resolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f) != 0f
    var systemMotion by remember { mutableStateOf(canAnimate()) }
    val motion = systemMotion && !reducedEffects
    DisposableEffect(resolver) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { systemMotion = canAnimate() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),false,observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    val haptic = LocalHapticFeedback.current
    val s = remember(stats) {
        stats.story?.let { calendar ->
            stats.summary.copy(peakHour = calendar.peakHour, hourlyListeningMs = calendar.hours,
                peakDay = calendar.peakDate?.toString(), peakDayMs = calendar.days[calendar.peakDate] ?: 0L)
        } ?: stats.summary
    }
    val theme = remember { ReplayThemeSpec(year) }
    val slides = remember(s, stats.story) { chapters(s, stats.story) }
    val pager = rememberPagerState { slides.size }
    val cards = rememberPagerState { 3 }
    val page = pager.settledPage.coerceIn(slides.indices)
    val slideKind = s.storyPoster(slides[page].legacy)
    val slidePreview = slideKind.takeIf { previewSlide }
    val visiblePage = pager.currentPage.coerceIn(slides.indices)
    val visible = slides[visiblePage]
    val backdrop = rememberGlassCapture()
    var style by remember { mutableStateOf(ReplayTransitionStyle.CardStack) }
    val scope = rememberCoroutineScope()
    val toast = remember { SnackbarHostState() }
    var paused by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var pull by remember { mutableFloatStateOf(0f) }
    val offset by animateFloatAsState(pull,if (motion) spring(.76f,320f) else snap(),label="Dismiss")
    val zoom by animateFloatAsState(if (held && motion) .985f else 1f, if (motion) spring() else snap(), label="Hold")
    // Progress belongs to a settled slide. The reveal starts as soon as the incoming
    // slide becomes current, not while it's merely being composed by the pager.
    val clock = remember(page,s.unlocked) { mutableFloatStateOf(0f) }
    val timeline = remember(visiblePage, motion, s.unlocked) { ReplayTimeline(motion && s.unlocked && !paused) }
    val drift = remember(motion) { mutableFloatStateOf(0f) }
    val highlights = stats.story?.highlights.orEmpty()
    val artTracks = remember(s, highlights) { (s.covers()+s.artists+s.songs+s.genres.take(1)+s.albums.take(1)+highlights).map { it.artworkCandidates } }
    val art by key(artTracks) { produceState<Covers?>(null) {
        value = try { withContext(Dispatchers.IO) { s.loadArt(context, highlights) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    } }
    val spot = remember(stats) { s.spotlight(year,stats.previous) }
    val visibleIdentity = identity.takeIf { showName }
    val avatar by key(visibleIdentity?.avatar) { produceState<LoadedAvatar?>(null) {
        value = LoadedAvatar(visibleIdentity?.loadAvatar(context))
    } }
    val logoBitmap = remember { appLogoBitmap(context.applicationContext, 96) }
    val poster = remember(s,spot,art,visibleIdentity,avatar) {
        ReplayPoster(s,theme,spot,art.orEmpty(),context.applicationContext,visibleIdentity,avatar = avatar?.bitmap)
    }
    val ready = art != null && avatar != null
    val previews = remember(poster) { mutableStateMapOf<Poster, Bitmap>() }
    @Composable fun card(kind: Poster) {
        val preview = previews[kind]
        LaunchedEffect(poster,kind,ready) {
            if (ready && preview == null) try {
                previews[kind] = withContext(Dispatchers.Default) { poster.render(kind,1080) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { toast.showSnackbar(resources.getString(R.string.preview_error)) }
            catch (_: OutOfMemoryError) { toast.showSnackbar(resources.getString(R.string.replay_memory)) }
        }
        DisposableEffect(poster,kind) { onDispose { previews.remove(kind) } }
        Box(Modifier.fillMaxSize(),contentAlignment=Alignment.Center) {
            if (preview != null) Image(preview.asImageBitmap(),kind.title,Modifier.aspectRatio(9f/16))
            else if (!ready) CircularProgressIndicator()
        }
    }
    @Composable fun privacy() {
        if (identity != null) FilterChip(showName, { showName = !showName }, enabled = !busy,
            label = { Text(stringResource(R.string.replay_show_name)) },
            leadingIcon = { Text(if (showName) "✓" else "○") })
    }
    fun go(dest: Int) {
        if (pager.isScrollInProgress || dest !in slides.indices) return
        scope.launch {
            if (motion) pager.animateScrollToPage(dest, animationSpec = tween(500, easing = FastOutSlowInEasing))
            else pager.scrollToPage(dest)
        }
    }
    val running = active && motion && s.unlocked && !paused && !held && !busy && slidePreview == null && visible != Chapter.Hub
    LaunchedEffect(running, clock, timeline) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val delta = (now - last).coerceIn(0L, 100_000_000L)
            last = now
            timeline.advance(delta)
            drift.floatValue += delta / 1e9f
            if (!pager.isScrollInProgress && page == visiblePage) {
                clock.floatValue += delta / 1e9f
                if (clock.floatValue >= 7f) {
                    go(page + 1)
                }
            }
        }
    }
    LaunchedEffect(page) { if (page != 0) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
    fun notifySaved() { scope.launch { toast.showSnackbar(resources.getString(R.string.replay_saved)) } }
    val destination = rememberReplaySavePicker(::notifySaved) { message -> scope.launch { toast.showSnackbar(message) } }
    fun export(kind: Poster, save: Boolean) {
        if (busy) return
        val bitmap = previews[kind] ?: return
        val name = "$year-${kind.name}"
        busy = true
        scope.launch {
            try {
                if (!save) shareReplay(context,bitmap,name)
                else if (android.os.Build.VERSION.SDK_INT >= 29) {
                    withContext(Dispatchers.IO) { saveReplay(context,bitmap) }
                    notifySaved()
                } else destination(replayFilename(name),bitmap)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { scope.launch { toast.showSnackbar(resources.getString(R.string.replay_failed)) } }
            catch (_: OutOfMemoryError) { scope.launch { toast.showSnackbar(resources.getString(R.string.replay_memory)) } }
            finally { busy = false }
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { translationY=offset; scaleX=zoom; scaleY=zoom }.background(Color(INK))
        .pointerInput(Unit) { detectVerticalDragGestures(onDragEnd={
            if (pull > size.height*.16f) close()
            pull=0f
        },onDragCancel={pull=0f}) { _, dy -> pull=(pull+dy).coerceAtLeast(0f) } }) {
        Box(Modifier.fillMaxSize().then(if (backdrop == null) Modifier else Modifier.layerBackdrop(backdrop)).background(Color(INK))) {
            if (visible != Chapter.Hub) RecapMeshBackdrop(theme, s, poster.art, visible.legacy, timeline, drift, !motion)
            if (visible.editorial) Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                Color(0xFF000000.toInt() or visible.color).copy(.77f), Color.Black.copy(.28f)))))
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            val previewStyle = if (BuildConfig.DEBUG) Modifier.pointerInput(Unit) {
                detectTapGestures(onLongPress = {
                    val options = ReplayTransitionStyle.entries
                    style = options[(style.ordinal + 1) % options.size]
                    scope.launch { toast.showSnackbar(style.name) }
                })
            } else Modifier
            if (s.unlocked) Row(Modifier.fillMaxWidth().then(previewStyle).padding(14.dp,8.dp),horizontalArrangement=Arrangement.spacedBy(4.dp)) {
                repeat(slides.size) { i -> Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(Color.White.copy(.24f))) {
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        transformOrigin=TransformOrigin(0f,.5f)
                        scaleX=when { i<page -> 1f; i>page -> 0f; !motion || page==slides.lastIndex -> 1f; else -> (clock.floatValue/7).coerceAtMost(1f) }
                    }.background(Color.White))
                } }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("Replay '" + ReplayYear(year).short, Modifier.weight(1f), color=Color.White, fontWeight=FontWeight.Bold)
                logoBitmap?.let { Image(it.asImageBitmap(), null, Modifier.size(23.dp)) }
                Text("SONORA",Modifier.padding(start=6.dp),color=Color.White,fontWeight=FontWeight.Black,letterSpacing=1.sp)
            }
            Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    SonoraLiquidGlassSurface(Modifier.wrapContentWidth(), CircleShape, LiquidGlassTier.LENS, backdrop) {
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            (listOf(year)+years).distinct().forEach { y ->
                                Text(y.toString(), Modifier.clip(CircleShape).background(if (year==y) Color.White else Color.Transparent)
                                    .clickable(enabled=y!=year) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); select(ReplayRange(y)) }
                                    .padding(12.dp,9.dp),color=if (year==y) Color.Black else Color.White,fontWeight=FontWeight.Bold)
                            }
                        }
                    }
                }
                Spacer(Modifier.width(6.dp))
                if (s.unlocked && page<slides.lastIndex && slidePreview == null) {
                    if (motion) TextButton({ paused=!paused }) {
                        Text(stringResource(if (paused) R.string.story_play else R.string.story_pause), color=Color.White, maxLines=1)
                    }
                    TextButton({ if (slideKind != null) setPreviewSlide(true) else go(slides.lastIndex) },
                        enabled=!busy && !pager.isScrollInProgress) {
                        Text(stringResource(if (slideKind != null) R.string.story_preview else R.string.story_summary), color=Color.White, maxLines=1)
                    }
                }
                SonoraLiquidGlassSurface(Modifier.size(46.dp),CircleShape,LiquidGlassTier.LENS,backdrop) {
                    SymbolButton(Symbol.Close, stringResource(R.string.story_close), close)
                }
            }
            if (s.unlocked && slideKind != null && slidePreview == null) Box(Modifier.align(Alignment.CenterHorizontally)) { privacy() }
            if (!s.unlocked) {
                Column(Modifier.fillMaxSize().padding(28.dp),verticalArrangement=Arrangement.Center) {
                    Text(ReplayYear(year).signature,color=Color.White,fontWeight=FontWeight.Black, fontSize=26.sp)
                    Text(stringResource(R.string.unlock_replay),color=Color.White,fontSize=36.sp,lineHeight=40.sp,fontWeight=FontWeight.Bold)
                    Spacer(Modifier.height(26.dp))
                    LinearProgressIndicator({ minOf(1f,s.plays/3f,s.listenedMs/60000f) },Modifier.fillMaxWidth())
                    Text(stringResource(R.string.replay_progress, s.plays, s.listenedMs / 1000),color=Color.White)
                }
            } else HorizontalPager(pager,Modifier.weight(1f).fillMaxWidth(), key={ slides[it].name }, userScrollEnabled = slidePreview == null) { i ->
                val slide = Modifier.fillMaxSize().replayPageTransition(pager, i, style, !motion)
                val single = slidePreview.takeIf { i == page }
                val chapter = slides[i]
                if (chapter == Chapter.Hub || single != null) {
                    Column(slide,horizontalAlignment=Alignment.CenterHorizontally) {
                        if (single != null) {
                            Text(if (single == Poster.Artist) stringResource(R.string.replay_top_artist) else spot.label,
                                color=Color.White,fontWeight=FontWeight.Bold)
                            Box(Modifier.weight(1f).padding(26.dp,12.dp)) { card(single) }
                        } else {
                            Text("${cards.currentPage+1} / 3    ${Poster.entries[cards.currentPage].title}",color=Color.White,fontWeight=FontWeight.Bold)
                            HorizontalPager(cards,Modifier.weight(1f).padding(vertical=12.dp),contentPadding=PaddingValues(horizontal=26.dp),pageSpacing=12.dp) { index ->
                                card(Poster.entries[index])
                            }
                        }
                        privacy()
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            val selected = single ?: Poster.entries[cards.settledPage]
                            val enabled = !busy && !pager.isScrollInProgress && !cards.isScrollInProgress && previews[selected] != null
                            TextButton({ if (single != null) setPreviewSlide(false) else go(0) }) {
                                Text(if (single != null) "Back" else "Restart",color=Color.White)
                            }
                            OutlinedButton({ export(selected,true) },enabled=enabled) { Text("Save",color=Color.White) }
                            Spacer(Modifier.width(8.dp))
                            Button({ export(selected,false) },enabled=enabled) { Text(if (busy) "…" else "Share PNG") }
                        }
                    }
                } else Box(slide.pointerInput(i, motion) { detectTapGestures(onPress={
                    held=true
                    try { tryAwaitRelease() } finally { held=false }
                },onLongPress={ haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },onTap={ go(i+if(it.x<size.width/2) -1 else 1) }) }) {
                    if (chapter.editorial) {
                        val drawing = remember(poster,chapter,stats.story,resources.configuration.locales) {
                            StoryDrawing(context, chapter, poster, stats.story)
                        }
                        EditorialStory(drawing, visiblePage == i, !motion, timeline)
                    } else Story(chapter.legacy, s, poster, timeline, isActive = visiblePage == i, reduceMotion = !motion, pager = pager, index = i)
                }
            }
            if (s.unlocked && slidePreview == null && slides[page] != Chapter.Hub) {
                Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    if (slideKind == null) privacy()
                    Spacer(Modifier.weight(1f))
                    SonoraLiquidGlassSurface(Modifier.size(50.dp), CircleShape, LiquidGlassTier.LENS, backdrop) {
                        SymbolButton(Symbol.Share, stringResource(R.string.story_share), {
                            val chapter = slides[page]
                            busy = true
                            scope.launch {
                                try {
                                    val drawing = StoryDrawing(context, chapter, poster, stats.story)
                                    val image = withContext(Dispatchers.Default) { drawing.export(context) }
                                    shareReplay(context, image, year.toString() + "-" + chapter.name)
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { toast.showSnackbar(resources.getString(R.string.replay_failed)) }
                                catch (_: OutOfMemoryError) { toast.showSnackbar(resources.getString(R.string.replay_memory)) }
                                finally { busy = false }
                            }
                        }, ready && !busy && !pager.isScrollInProgress)
                    }
                }
            }
        }
        SnackbarHost(toast,Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }
}
