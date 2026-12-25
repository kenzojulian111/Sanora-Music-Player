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
import androidx.compose.ui.draw.drawWithCache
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
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.sonora.ui.theme.MotionTokens
import androidx.compose.ui.hapticfeedback.HapticFeedbackType

private data class DiscTexture(val edge: Int, val density: Float) {
    fun render(): ImageBitmap {
        val disc = ImageBitmap(edge, edge)
        val bounds = androidx.compose.ui.geometry.Size(edge.toFloat(), edge.toFloat())
        CanvasDrawScope().draw(Density(density), androidx.compose.ui.unit.LayoutDirection.Ltr, Canvas(disc), bounds) {
            // The artwork is the rotating disc face. Cache only the subtle,
            // stationary groove/specular overlay so it never masks the cover.
            drawGrooves()
            drawCircle(Color.Black.copy(alpha = .22f), style = androidx.compose.ui.graphics.drawscope.Stroke(edge * .009f))
            drawCircle(Color.White.copy(alpha = .20f), style = androidx.compose.ui.graphics.drawscope.Stroke(edge * .0025f))
        }
        disc.prepareToDraw()
        return disc
    }
}

@Composable
internal fun PlayerCover(cover: Bitmap?, modifier: Modifier, alignment: Alignment = Alignment.Center) {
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
        CoverBitmap(artwork, Modifier.fillMaxSize(), 0.dp, alignment)
    }
}

internal fun platterAngle(angle: Float, elapsedNs: Long, speed: Float): Float = 
    (angle + elapsedNs.coerceIn(0L, 50_000_000L) * 45f / 1_000_000_000f * speed) % 360f

@Composable
internal fun VinylDeck(cover: Bitmap?, playing: Boolean, modifier: Modifier, trackId: String? = null, suspended: Boolean = false, wide: Boolean = false, tint: Color = Color.Transparent, progress: () -> Float = { 0f }, onPlayPause: () -> Unit = {}, cassette: Boolean = false) {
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
    val angleState = rememberSaveable { mutableFloatStateOf(0f) }
    // Platter spin is the Vinyl layout's core motion: it follows playback
    // state only, not the reduced-effects gate. A visual brake/impulse layer
    // sits on top for touch interaction — it never touches :core-audio.
    val speed = animateFloatAsState(if (playing && !suspended) 1f else 0f,
        if (reduced) tween(0) else if (playing) MotionTokens.PlatterStart else MotionTokens.PlatterStop, label = "platter speed")
    val spinning by remember { derivedStateOf(structuralEqualityPolicy()) { speed.value > 0f && brake > 0f } }
    LaunchedEffect(lifecycle, spinning, suspended) {
        if (spinning && !suspended) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                angleState.floatValue = platterAngle(angleState.floatValue, now - previous, speed.value * brake * impulse.value)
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
                    impulse.animateTo(1f, MotionTokens.PlatterImpulse)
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
        // Cassette geometry (portrait only; wide keeps the single deck):
        // shell window with a large supply reel lower-left and a smaller
        // take-up reel upper-right carrying the artwork label. All pieces
        // share the one draw-phase rotation state above; tape-path radii
        // are derived from progress() in the draw phase, never composition.
        val diameter = if (cassette && !wide) minOf(maxHeight * .62f, maxWidth * 1.08f)
            else minOf(maxHeight * .997f, maxWidth * if (wide) 1.02f else 1.22f)
        val centerX = if (wide) maxWidth * .245f else if (cassette) maxWidth * .26f else maxWidth * .17f
        val centerY = if (cassette && !wide) maxHeight * .72f else maxHeight * .5f
        val pivotX = if (wide) .925f else .9f
        Box(Modifier.fillMaxSize()) {
            if (cassette && !wide) {
                val u = this@BoxWithConstraints.maxWidth * .55f
                // Fractions only here; resolved to pixels inside the Canvas
                // draw scope below (maxWidth/maxHeight are not in scope there).
                val supplyF = Offset(.26f, .72f)
                val takeupF = Offset(.88f, .20f)
                val guideF = Offset(.52f, .46f)
                // Shell + window + tape path: static, drawn once per layout.
                Canvas(Modifier.matchParentSize()) {
                    val shell = Path().apply {
                        moveTo(size.width * .02f, size.height * .34f)
                        lineTo(size.width * .98f, size.height * .02f)
                        lineTo(size.width * .98f, size.height * .66f)
                        lineTo(size.width * .02f, size.height * .98f)
                        close()
                    }
                    drawPath(shell, Color(0xFF15171D).copy(alpha = .92f))
                    drawPath(shell, Color.White.copy(alpha = .16f), style = Stroke(1.dp.toPx()))
                    val window = Path().apply {
                        moveTo(size.width * .10f, size.height * .30f)
                        lineTo(size.width * .90f, size.height * .06f)
                        lineTo(size.width * .90f, size.height * .58f)
                        lineTo(size.width * .10f, size.height * .82f)
                        close()
                    }
                    drawPath(window, Color.Black.copy(alpha = .38f))
                    drawPath(window, Color.White.copy(alpha = .10f), style = Stroke(1.dp.toPx()))
                    // Tape path (supply -> guide -> take-up); radii animate
                    // with progress in the draw phase via the reel layers.
                    fun at(f: Offset) = Offset(size.width * f.x, size.height * f.y)
                    val supply = at(supplyF); val guide = at(guideF); val takeup = at(takeupF)
                    val tape = Path().apply {
                        moveTo(supply.x + 14.dp.toPx(), supply.y - 6.dp.toPx())
                        lineTo(guide.x - 10.dp.toPx(), guide.y + 4.dp.toPx())
                        lineTo(takeup.x - 12.dp.toPx(), takeup.y + 18.dp.toPx())
                    }
                    drawPath(tape, Color(0xFF7A4A21), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    drawCircle(Color(0xFF2A2E36), 7.dp.toPx(), guide)
                    drawCircle(Color.White.copy(alpha = .35f), 2.dp.toPx(), guide + Offset(-2.dp.toPx(), -2.dp.toPx()))
                }
                // Take-up reel (upper right) + artwork label, rotating.
                Box(Modifier.align(Alignment.TopEnd).absoluteOffset(x = -this@BoxWithConstraints.maxWidth * .10f, y = this@BoxWithConstraints.maxHeight * .04f)
                    .requiredSize(u).testTag("cassette-takeup")
                    .graphicsLayer { shape = CircleShape; scaleX = vinylScale; scaleY = vinylScale },
                    contentAlignment = Alignment.Center) {
                    val density2 = LocalDensity.current
                    val texture2 = remember(u, density2.density) {
                        DiscTexture(with(density2) { u.roundToPx().coerceIn(1, 1024) }, density2.density)
                    }
                    val disc2 by produceState<ImageBitmap?>(null, texture2) {
                        value = withContext(Dispatchers.Default) { texture2.render() }
                    }
                    Canvas(Modifier.fillMaxSize()) {
                        // Thin brown tape pack ring around the hub; the hub
                        // and artwork label carry the visual weight (reference).
                        val p = if (reduced) .5f else progress().coerceIn(0f, 1f)
                        val packR = size.minDimension * (.34f + .10f * p)
                        for (k in 0..7) {
                            val r = packR - k * 1.6.dp.toPx()
                            drawCircle(Color(0xFF9A7448).copy(alpha = .85f - k * .07f), r, center, style = Stroke(1.dp.toPx()))
                        }
                    }
                    // Rotating take-up hub: brushed-metal reel with six
                    // spokes. The artwork label sits inside it (reference).
                    Canvas(Modifier.matchParentSize().graphicsLayer { rotationZ = angleState.floatValue }) {
                        val c = center
                        val r = size.minDimension * .36f
                        drawCircle(
                            Brush.sweepGradient(
                                listOf(Color(0xFFF4F7FA), Color(0xFF9AA2AE), Color(0xFFD6DCE5), Color(0xFF6E7682), Color(0xFFF4F7FA)),
                                center = c,
                            ), r, c)
                        drawCircle(Color(0xFF565E6A).copy(alpha = .55f), r * .86f, c, style = Stroke(1.dp.toPx()))
                        for (i in 0 until 6) {
                            val a = (i * 60f) * (Math.PI / 180f).toFloat()
                            val inner = c + Offset(kotlin.math.cos(a) * r * .30f, kotlin.math.sin(a) * r * .30f)
                            val outer = c + Offset(kotlin.math.cos(a) * r * .92f, kotlin.math.sin(a) * r * .92f)
                            drawLine(Color(0xFF2B3038), inner, outer, strokeWidth = r * .09f, cap = StrokeCap.Round)
                        }
                        drawCircle(Color(0xFFE8ECF3), r * .30f, c)
                        drawCircle(Color.Black, r * .12f, c)
                    }
                    PlayerCover(cover, Modifier.fillMaxSize(.52f).graphicsLayer {
                        rotationZ = angleState.floatValue
                        shape = CircleShape
                        clip = true
                    })
                    Spacer(Modifier.matchParentSize()
                        .graphicsLayer { alpha = 0.55f + 0.45f * brake }
                        .drawWithCache {
                            val bounds2 = IntSize(size.width.toInt(), size.height.toInt())
                            val sheen2 = Brush.sweepGradient(
                                listOf(Color.White.copy(alpha = .10f), Color.Transparent, Color.Black.copy(alpha = .16f), Color.Transparent),
                                center = Offset(size.width / 2f, size.height / 2f),
                            )
                            onDrawBehind {
                                disc2?.let { drawImage(it, dstSize = bounds2) }
                                drawCircle(sheen2)
                            }
                        })
                    Canvas(Modifier.size(14.dp)) {
                        drawCircle(Color(0xFFD9DEE7), size.minDimension * .5f)
                        drawCircle(Color.Black, size.minDimension * .22f)
                    }
                }
                // Supply reel (lower left, the main disc below): pack shrink
                // is drawn by the overlay spacer under the main disc.
            }
            Box(Modifier.align(Alignment.Center).absoluteOffset(x = centerX - this@BoxWithConstraints.maxWidth / 2, y = centerY - this@BoxWithConstraints.maxHeight / 2)
                .requiredSize(diameter).testTag("vinyl-disc")
                .graphicsLayer { shadowElevation = 8.dp.toPx(); shape = CircleShape; scaleX = vinylScale; scaleY = vinylScale }
                .clickable(interactionSource = interactionSource, indication = null, onClick = { }),
                contentAlignment = Alignment.Center) {
                val density = LocalDensity.current
                val texture = remember(diameter, density.density) {
                    DiscTexture(with(density) { diameter.roundToPx().coerceIn(1, 1024) }, density.density)
                }
                val disc by produceState<ImageBitmap?>(null, texture) {
                    value = withContext(Dispatchers.Default) { texture.render() }
                }
                if (!cassette) PlayerCover(cover, Modifier.fillMaxSize().graphicsLayer {
                    rotationZ = angleState.floatValue
                    shape = CircleShape
                    clip = true
                }) else Canvas(Modifier.fillMaxSize()) {
                    // Supply reel: brushed-metal hub with spokes; the brown
                    // tape pack is a thin ring that shrinks with progress
                    // (reference: big metal reel, tape only at the rim).
                    val p = if (reduced) .5f else progress().coerceIn(0f, 1f)
                    val r = size.minDimension * .48f
                    drawCircle(
                        Brush.sweepGradient(
                            listOf(Color(0xFFF4F7FA), Color(0xFF9AA2AE), Color(0xFFD6DCE5), Color(0xFF6E7682), Color(0xFFF4F7FA)),
                            center = center,
                        ), r, center)
                    for (i in 0 until 6) {
                        val a = (i * 60f) * (Math.PI / 180f).toFloat()
                        val inner = center + Offset(kotlin.math.cos(a) * r * .18f, kotlin.math.sin(a) * r * .18f)
                        val outer = center + Offset(kotlin.math.cos(a) * r * .92f, kotlin.math.sin(a) * r * .92f)
                        drawLine(Color(0xFF2B3038), inner, outer, strokeWidth = r * .07f, cap = StrokeCap.Round)
                    }
                    val packR = r * (.97f - .22f * p)
                    for (k in 0..9) {
                        val rr = packR - k * 1.8.dp.toPx()
                        if (rr > r * .55f) drawCircle(Color(0xFF9A7448).copy(alpha = .9f - k * .06f), rr, center, style = Stroke(1.dp.toPx()))
                    }
                    drawCircle(Color(0xFFE8ECF3), r * .16f, center)
                    drawCircle(Color.Black, r * .07f, center)
                }
                Spacer(Modifier.matchParentSize()
                    .graphicsLayer { alpha = 0.55f + 0.45f * brake }
                    .drawWithCache {
                        val bounds = IntSize(size.width.toInt(), size.height.toInt())
                        val sheen = Brush.linearGradient(
                            0f to Color(0xFF7CE6FF).copy(alpha = .055f),
                            .34f to Color.Transparent,
                            .68f to Color(0xFFE3C57E).copy(alpha = .045f),
                            1f to Color(0xFFB68BFF).copy(alpha = .055f),
                            start = Offset(size.width * .08f, size.height * .12f),
                            end = Offset(size.width * .92f, size.height * .88f),
                        )
                        onDrawBehind {
                            disc?.let { drawImage(it, dstSize = bounds) }
                            if (tint.alpha > 0f) drawCircle(tint.copy(alpha = tint.alpha * .12f))
                            drawCircle(sheen)
                        }
                    })
                Canvas(Modifier.size(4.dp).testTag("vinyl-spindle")) {
                    drawCircle(Color.LightGray, size.width * .5f)
                    drawCircle(Color.Black, size.width * .3f)
                }
            }
            if (!cassette) Canvas(Modifier.fillMaxSize().graphicsLayer {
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
internal fun PlayerThemeSheet(applied: PlayerTheme, cover: Bitmap?, title: String, artist: String, videoNotice: String?, dismiss: () -> Unit, apply: (PlayerTheme) -> Unit) {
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
                    val shape = RoundedCornerShape(18.dp)
                    Box(Modifier.fillMaxSize().graphicsLayer {
                        val distance = abs(pager.currentPage - index + pager.currentPageOffsetFraction).coerceAtMost(1f)
                        scaleX = if (reduced) 1f else 1f - distance * .05f
                        scaleY = scaleX
                        alpha = 1f - distance * .25f
                    }.clip(shape).dockGlass(shape, deckBackdrop).clickable { select(index) }
                        .border(2.dp, if (index == pager.currentPage) Color.White else Color.Transparent, shape)) {
                        CoverBitmap(cover, Modifier.fillMaxWidth().fillMaxHeight(if (theme == PlayerTheme.Default) .65f else 1f), 0.dp)
                        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(
                            Color.Black.copy(if (theme == PlayerTheme.Vinyl || theme == PlayerTheme.Cassette) .32f else .04f),
                            Color.Transparent, Color.Black.copy(.62f),
                        ))))
                        if (theme == PlayerTheme.Vinyl) VinylDeck(cover, true, Modifier.fillMaxWidth().height(height * .58f), suspended = true)
                        // Old VinylDeck cassette preview merged into unified Cassette reel preview below.
                        if (theme == PlayerTheme.Cassette) Column(Modifier.align(Alignment.Center), horizontalAlignment=Alignment.CenterHorizontally) {
                            Canvas(Modifier.size(width * 0.72f, height * 0.42f)) {
                                val c = Offset(size.width * 0.75f, size.height * 0.30f)
                                val s = Offset(size.width * 0.25f, size.height * 0.70f)
                                val r = size.minDimension * 0.14f
                                val tapePath = Path().apply {
                                    moveTo(c.x - r * 0.5f, c.y - r * 0.5f)
                                    cubicTo(size.width * 0.45f, size.height * 0.35f, size.width * 0.35f, size.height * 0.55f, s.x - r * 0.5f, s.y - r * 0.5f)
                                }
                                drawPath(tapePath, Color(0xFF8B6B4F), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                                drawCircle(Color(0xFFB9C2CC), r, s)
                                drawCircle(Color(0xFF4E3520), r * 0.55f, s)
                                drawCircle(Color.Black.copy(alpha = 0.30f), r * 0.12f, s)
                                drawCircle(Color(0xFFB9C2CC), r, c)
                                cover?.let { bm ->
                                    val coverSize = r * 1.1f
                                    drawImage(bm.asImageBitmap(), dstOffset = androidx.compose.ui.unit.IntOffset((c.x - coverSize / 2f).toInt(), (c.y - coverSize / 2f).toInt()), dstSize = androidx.compose.ui.unit.IntSize(coverSize.toInt().coerceAtLeast(1), coverSize.toInt().coerceAtLeast(1)), alpha = 0.9f)
                                }
                                drawCircle(Color(0xFF1A1A1E), r * 0.10f, c)
                            }
                            // Single unified Cassette mode label in bottom tab bar.
                        }
                        if (theme == PlayerTheme.Video) Column(Modifier.align(Alignment.Center), horizontalAlignment=Alignment.CenterHorizontally) {
                            Text("VIDEO", color=Color.White, style=MaterialTheme.typography.titleLarge)
                            Text(videoNotice ?: "Music video", color=Color.White.copy(.72f), style=MaterialTheme.typography.labelSmall)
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
            Row(Modifier.align(Alignment.End).padding(end = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(dismiss) { Text("Cancel", color = Color.White) }
                Button({ apply(choices[pager.currentPage]) }, enabled = !pager.isScrollInProgress,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) { Text("Apply") }
            }
        }
        }
        }
    }
}
