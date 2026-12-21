package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sonora.player.PlayerTheme
import com.sonora.ui.CoverBitmap
import com.sonora.ui.components.liquidGlass
import com.sonora.ui.components.dockGlass
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import com.sonora.ui.theme.LocalReducedEffects
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

private val discCache = android.util.LruCache<DiscTexture, ImageBitmap>(2)

private data class DiscTexture(val edge: Int, val density: Float, val tint: Color) {
    fun render(): ImageBitmap {
        val disc = ImageBitmap(edge, edge)
        val bounds = androidx.compose.ui.geometry.Size(edge.toFloat(), edge.toFloat())
        CanvasDrawScope().draw(Density(density), androidx.compose.ui.unit.LayoutDirection.Ltr, Canvas(disc), bounds) {
            // The artwork is the rotating disc face. Cache only the subtle,
            // stationary groove/specular overlay so it never masks the cover.
            drawGrooves()
            if (tint.alpha > 0f) drawCircle(tint.copy(alpha = tint.alpha * .12f))
            drawCircle(Color.Black.copy(alpha = .22f), style = androidx.compose.ui.graphics.drawscope.Stroke(edge * .009f))
            drawCircle(Color.White.copy(alpha = .20f), style = androidx.compose.ui.graphics.drawscope.Stroke(edge * .0025f))
        }
        disc.prepareToDraw()
        discCache.put(this, disc)
        return disc
    }
}

@Composable
internal fun PlayerCover(cover: Bitmap?, modifier: Modifier) {
    val reduced = LocalReducedEffects.current
    AnimatedContent(
        targetState = cover,
        modifier = modifier,
        transitionSpec = {
            if (reduced) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
            else (fadeIn(tween(420)) + scaleIn(tween(460), initialScale = .92f)) togetherWith
                (fadeOut(tween(250)) + scaleOut(tween(300), targetScale = 1.04f))
        },
        label = "artwork track transition",
    ) { artwork ->
        CoverBitmap(artwork, Modifier.fillMaxSize(), 0.dp)
    }
}

internal fun platterAngle(angle: Float, elapsedNs: Long, speed: Float): Float = 
    (angle + elapsedNs.coerceIn(0L, 50_000_000L) * 30f / 1_000_000_000f * speed) % 360f

@Composable
internal fun VinylDeck(cover: Bitmap?, playing: Boolean, modifier: Modifier, trackId: String? = null, suspended: Boolean = false, wide: Boolean = false, tint: Color = Color.Transparent, progress: () -> Float = { 0f }, onPlayPause: () -> Unit = {}) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val reduced = LocalReducedEffects.current
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var longPressed by remember { mutableStateOf(false) }
    var pressStartNs by remember { mutableLongStateOf(0L) }
    var wasPressed by remember { mutableStateOf(false) }
    var impulsePrevId by remember { mutableStateOf(trackId) }
    val brake by animateFloatAsState(
        targetValue = if (longPressed && !reduced) 0f else 1f,
        animationSpec = if (reduced) tween(0) else tween(180),
        label = "vinyl brake",
    )
    val impulse = remember { Animatable(1f) }
    val vinylScale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.975f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "vinyl tap dip",
    )
    var angle by rememberSaveable { mutableFloatStateOf(0f) }
    // Platter spin is the Vinyl layout's core motion: it follows playback
    // state only, not the reduced-effects gate. A visual brake/impulse layer
    // sits on top for touch interaction — it never touches :core-audio.
    val speed = animateFloatAsState(if (playing && !suspended) 1f else 0f,
        spring(dampingRatio = if (reduced) 0f else if (playing) 0.72f else 0.55f, stiffness = if (reduced) 0f else 260f), label = "platter speed")
    val spinning by remember { derivedStateOf { speed.value > 0f } }
    LaunchedEffect(lifecycle, spinning, suspended) {
        if (spinning && !suspended) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                angle = platterAngle(angle, now - previous, speed.value * brake * impulse.value)
                previous = now
            }
        }
    }
    val playAngle = if (wide) 35f else 25f
    val restAngle = if (wide) 29f else 19f
    val arm = remember { Animatable(restAngle) }
    val lift = remember { Animatable(1f) }
    var played by remember(trackId) { mutableStateOf(false) }
    var previousId by remember { mutableStateOf(trackId) }
    LaunchedEffect(trackId, playing, suspended, reduced, playAngle) {
        if (suspended) return@LaunchedEffect
        val changed = previousId != trackId
        previousId = trackId
        val target = if (playing) playAngle else if (played) playAngle - 2f else restAngle
        if (reduced) {
            arm.snapTo(target)
            lift.snapTo(if (playing) 0f else 1f)
        } else {
            if ((!playing || changed) && lift.value < 1f) lift.animateTo(1f, tween(95))
            if (playing && changed) arm.animateTo(restAngle, tween(140))
            if (arm.value != target) arm.animateTo(target, tween(if (played) 145 else if (changed) 190 else 330))
            if (playing && lift.value > 0f) lift.animateTo(0f, tween(110))
        }
        if (playing) played = true
    }
    // Track-change speed kick: brief inertia impulse transferred to the platter.
    LaunchedEffect(trackId, playing, suspended, reduced) {
        if (playing && !suspended && !reduced && impulsePrevId != trackId) {
            impulsePrevId = trackId
            launch {
                impulse.animateTo(1.28f, tween(90, easing = FastOutLinearInEasing))
                delay(420)
                if (impulsePrevId == trackId) {
                    impulse.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 180f))
                }
            }
        }
    }
    // Touch interaction on the disc: tap dips + toggles play/pause; long-press brakes visually.
    LaunchedEffect(pressed) {
        if (pressed && !reduced) {
            pressStartNs = System.nanoTime()
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            launch {
                delay(if (reduced) 0 else 400)
                if (pressed) longPressed = true
            }
        } else if (!pressed) {
            val wasLong = longPressed
            longPressed = false
            val justReleased = wasPressed
            wasPressed = pressed
            if (justReleased && !wasLong && !reduced) {
                onPlayPause()
            }
        }
        wasPressed = pressed
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val span = minOf(maxWidth, maxHeight)
        val diameter = minOf(maxHeight * .997f, maxWidth * if (wide) 1.02f else 1.22f)
        val centerX = if (wide) maxWidth * .245f else maxWidth * .17f
        val pivotX = if (wide) .925f else .9f
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.align(Alignment.Center).absoluteOffset(x = centerX - this@BoxWithConstraints.maxWidth / 2)
                .requiredSize(diameter).testTag("vinyl-disc")
                .graphicsLayer { shadowElevation = 8.dp.toPx(); shape = CircleShape; scaleX = vinylScale; scaleY = vinylScale }
                .clickable(interactionSource = interactionSource, indication = null, onClick = { }),
                contentAlignment = Alignment.Center) {
                val density = LocalDensity.current
                val texture = DiscTexture(with(density) { diameter.roundToPx().coerceIn(1, 1024) }, density.density, tint)
                val disc by produceState(discCache.get(texture), texture) {
                    value = discCache.get(texture) ?: withContext(Dispatchers.Default) { texture.render() }
                }
                Canvas(Modifier.matchParentSize()) {
                    val image = disc
                    if (image != null) drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                    else drawCircle(Color(0xFF111113))
                }
                PlayerCover(cover, Modifier.fillMaxSize().graphicsLayer {
                    rotationZ = angle
                    shape = CircleShape
                    clip = true
                })
                Canvas(Modifier.matchParentSize().graphicsLayer { alpha = 0.55f + 0.45f * brake }) {
                    val image = disc
                    if (image != null) drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                    // Fine stationary rainbow sheen over the moving artwork.
                    drawCircle(
                        Brush.linearGradient(
                            0f to Color(0xFF7CE6FF).copy(alpha = .055f),
                            .34f to Color.Transparent,
                            .68f to Color(0xFFE3C57E).copy(alpha = .045f),
                            1f to Color(0xFFB68BFF).copy(alpha = .055f),
                            start = Offset(size.width * .08f, size.height * .12f),
                            end = Offset(size.width * .92f, size.height * .88f),
                        ),
                    )
                }
                Canvas(Modifier.size(4.dp).testTag("vinyl-spindle")) {
                    drawCircle(Color.LightGray, size.width * .5f)
                    drawCircle(Color.Black, size.width * .3f)
                }
            }
            Canvas(Modifier.fillMaxSize().graphicsLayer {
                transformOrigin = TransformOrigin(pivotX, .13f)
                val groove = if (reduced) 0f else progress().coerceIn(0f, 1f)
                rotationZ = arm.value + 6f * groove * (1f - lift.value)
            }) {
                val d = span.toPx()
                val pivot = Offset(pivotX * size.width, .13f * size.height)
                val shadow = pivot + Offset(.012f, .016f + .015f * lift.value) * d
                rotate(90f, shadow) { drawArm(shadow, size.height * .71f, d * .86f, Color.Black.copy(.33f)) }
                rotate(90f, pivot) { drawArm(pivot, size.height * .71f, d * .86f, null) }
            }
        }
    }
}

@Composable
internal fun PlayerThemeSheet(applied: PlayerTheme, cover: Bitmap?, title: String, artist: String, videoAvailable: Boolean?, dismiss: () -> Unit, apply: (PlayerTheme) -> Unit) {
    val choices = PlayerTheme.entries
    val pager = rememberPagerState(initialPage = applied.ordinal) { choices.size }
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedEffects.current
    val deckBackdrop = rememberLayerBackdrop()
    fun select(index: Int) {
        scope.launch { if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
    }
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().layerBackdrop(deckBackdrop), contentAlignment = Alignment.Center) {
        val sheetShape = RoundedCornerShape(26.dp)
        Column(Modifier.widthIn(max = 420.dp).fillMaxWidth(.94f).fillMaxHeight(.92f).wrapContentHeight()
            .dockGlass(sheetShape, deckBackdrop, allowRefraction = false).clip(sheetShape)
            .background(Color.White.copy(alpha=.12f),sheetShape)
            .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(.32f),Color.White.copy(.08f))), sheetShape).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Now Playing layout", style = MaterialTheme.typography.titleMedium, color = Color.White)
            BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                val height = minOf(maxHeight, maxWidth * 1.21f)
                val width = height * .51f
                HorizontalPager(pager, Modifier.height(height), pageSize = PageSize.Fixed(width), pageSpacing = 8.dp,
                    contentPadding = PaddingValues(horizontal = (maxWidth - width) / 2)) { index ->
                    val theme = choices[index]
                    val videoDisabled = theme == PlayerTheme.Video && videoAvailable != true
                    val shape = RoundedCornerShape(18.dp)
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val distance = abs(pager.currentPage - index + pager.currentPageOffsetFraction).coerceAtMost(1f)
                        scaleX = if (reduced) 1f else 1f - distance * .05f
                        scaleY = scaleX
                        alpha = (1f - distance * .25f) * if (videoDisabled) .58f else 1f
                    }.clip(shape).dockGlass(shape, deckBackdrop).clickable(enabled = !videoDisabled) { select(index) }
                        .border(2.dp, if (index == pager.currentPage) Color.White else Color.Transparent, shape)) {
                        CoverBitmap(cover, Modifier.fillMaxWidth().fillMaxHeight(if (theme == PlayerTheme.Default) .65f else 1f), 0.dp)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                            Color.Black.copy(if (theme == PlayerTheme.Vinyl) .32f else .04f),
                            Color.Transparent, Color.Black.copy(.62f),
                        ))))
                        if (theme == PlayerTheme.Vinyl) VinylDeck(cover, true, Modifier.fillMaxWidth().height(height * .58f), suspended = true)
                        if (theme == PlayerTheme.Video) Column(Modifier.align(Alignment.Center), horizontalAlignment=Alignment.CenterHorizontally) {
                            Text("VIDEO", color=Color.White, style=MaterialTheme.typography.titleLarge)
                            Text(if (videoAvailable == false) "No music video available" else "Music video", color=Color.White.copy(.72f), style=MaterialTheme.typography.labelSmall)
                        }
                        if (height >= 200.dp) Column(Modifier.align(Alignment.BottomStart).padding(horizontal = width * .09f).padding(bottom = height * .23f)) {
                            Column(Modifier.liquidGlass(RoundedCornerShape(12.dp), Color(0xB818181C))
                                .padding(horizontal = 10.dp, vertical = 7.dp)) {
                                Text(title, maxLines = 1, style = MaterialTheme.typography.labelMedium, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(artist, maxLines = 1, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(.72f), overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            }
                        }
                        if (theme != PlayerTheme.Default && theme != PlayerTheme.Video) Column(Modifier.align(Alignment.CenterEnd)
                            .dockGlass(RoundedCornerShape(999.dp),deckBackdrop,allowRefraction=false).clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(.12f),RoundedCornerShape(999.dp)).padding(vertical=width*.025f),
                            verticalArrangement=Arrangement.spacedBy(width*.025f)) {
                            for (icon in listOf(Symbol.More, Symbol.Star, Symbol.Previous, Symbol.Play, Symbol.Next)) {
                                Box(Modifier.size(width*.115f).liquidGlass(RoundedCornerShape(width*.06f), Color.White.copy(alpha=.10f)), contentAlignment=Alignment.Center) {
                                    Glyph(icon, Modifier.size(width*.072f))
                                }
                            }
                        } else Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = height * .1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                            for (icon in listOf(Symbol.Previous, Symbol.Play, Symbol.Next)) Glyph(icon, Modifier.size(width * .14f))
                        }
                    }
                }
            }
            Box(Modifier.padding(horizontal = 16.dp).background(Color.White.copy(.12f), CircleShape)
                .border(.75.dp, Color.White.copy(.18f), CircleShape).padding(3.dp)) {
                Box(Modifier.fillMaxWidth(1f / choices.size).height(40.dp).graphicsLayer {
                    translationX = size.width * (pager.currentPage + pager.currentPageOffsetFraction)
                }.background(Color(0xFFE3C57E).copy(alpha=.20f), CircleShape))
                Row {
                    choices.forEachIndexed { index, theme ->
                        Box(Modifier.weight(1f).height(40.dp).clip(CircleShape)
                            .selectable(index == pager.currentPage, role = Role.RadioButton) { select(index) }, contentAlignment = Alignment.Center) {
                            Text(theme.name, color = if (index == pager.currentPage) Color(0xFFE3C57E) else Color.White, style = MaterialTheme.typography.labelMedium, maxLines=1)
                        }
                    }
                }
            }
            if (videoAvailable == false) Text("No music video available for this track.", Modifier.padding(horizontal=16.dp), color=Color.White.copy(.72f), style=MaterialTheme.typography.bodySmall)
            Row(Modifier.align(Alignment.End).padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(dismiss) { Text("Cancel", color = Color.White) }
                Button({ apply(choices[pager.currentPage]) }, enabled = !pager.isScrollInProgress && (choices[pager.currentPage] != PlayerTheme.Video || videoAvailable == true),
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("Apply") }
            }
        }
        }
        }
    }
}
