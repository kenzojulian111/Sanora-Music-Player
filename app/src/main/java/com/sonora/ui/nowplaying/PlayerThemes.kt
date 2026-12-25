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
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.sonora.player.PlayerTheme
import com.sonora.ui.CoverBitmap
import com.sonora.ui.components.liquidGlass
import com.sonora.ui.components.dockGlass
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import com.sonora.ui.theme.LocalReducedEffects
import com.sonora.ui.theme.MotionTokens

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
internal fun VinylDeck(cover: Bitmap?, playing: Boolean, modifier: Modifier, trackId: String? = null, suspended: Boolean = false, wide: Boolean = false, tint: Color = Color.Transparent, progress: () -> Float = { 0f }, onPlayPause: (() -> Unit)? = null) {
    val visible = rememberPlaybackVisible() && !suspended
    val reduced = LocalReducedEffects.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    var longPressed by remember { mutableStateOf(false) }
    LaunchedEffect(pressed) { if (!pressed) longPressed = false }
    var impulsePrevId by remember { mutableStateOf(trackId) }
    val brake by animateFloatAsState(
        targetValue = if (longPressed && !reduced) 0f else 1f,
        animationSpec = if (reduced || !visible) tween(0) else tween(180),
        label = "vinyl brake",
    )
    val impulse = remember { Animatable(1f) }
    val vinylScale by animateFloatAsState(
        targetValue = if (pressed && !reduced) 0.975f else 1f,
        animationSpec = if (!visible) tween(0) else spring(dampingRatio = 0.55f, stiffness = 500f),
        label = "vinyl tap dip",
    )
    val angleState = rememberSaveable { mutableFloatStateOf(0f) }
    // Platter spin is the Vinyl layout's core motion: it follows playback
    // state only, not the reduced-effects gate. A visual brake/impulse layer
    // sits on top for touch interaction — it never touches :core-audio.
    val speed = animateFloatAsState(
        if (playing && visible) 1f else 0f,
        when {
            !visible || reduced -> tween(0)
            playing -> MotionTokens.PlatterStart
            // Non-oscillating: no reverse rotation or second spin after braking.
            else -> tween(460, easing = LinearOutSlowInEasing)
        }, label = "platter speed",
    )
    val cue = animateFloatAsState(
        if (playing) 1f else 0f,
        if (reduced || !visible) tween(0) else tween(if (playing) 480 else 390), label = "tonearm cue",
    )
    val spinning by remember { derivedStateOf(structuralEqualityPolicy()) { speed.value > 0f && brake > 0f } }
    LaunchedEffect(visible, spinning) {
        if (spinning && visible) {
            var previous = withFrameNanos { it }
            while (true) withFrameNanos { now ->
                angleState.floatValue = platterAngle(angleState.floatValue, now - previous, speed.value * brake * impulse.value)
                previous = now
            }
        }
    }
    LaunchedEffect(trackId, playing, visible, reduced) {
        val changed = impulsePrevId != trackId
        impulsePrevId = trackId
        impulse.snapTo(1f)
        if (changed && playing && visible && !reduced) {
            impulse.animateTo(1.28f, tween(90, easing = FastOutLinearInEasing))
            delay(420)
            impulse.animateTo(1f, MotionTokens.PlatterImpulse)
        }
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        if (maxWidth <= 0.dp || maxHeight <= 0.dp) return@BoxWithConstraints
        val deck = remember(maxWidth, maxHeight, wide) { TonearmGeometry(maxWidth.value, maxHeight.value, wide) }
        val diameter = (deck.radius * 2).dp
        val touch = if (onPlayPause == null) Modifier else Modifier.combinedClickable(
            interactionSource = interactionSource, indication = null,
            onLongClick = { longPressed = true }, onClick = onPlayPause,
        )
        Box(Modifier.align(Alignment.Center).absoluteOffset(x = deck.discX.dp - maxWidth / 2)
            .requiredSize(diameter).testTag("vinyl-disc")
            .graphicsLayer { shadowElevation = 8.dp.toPx(); shape = CircleShape; scaleX = vinylScale; scaleY = vinylScale }
            .then(touch),
            contentAlignment = Alignment.Center) {
            val density = LocalDensity.current
            val texture = remember(diameter, density.density) {
                DiscTexture(with(density) { diameter.roundToPx().coerceIn(1, 1024) }, density.density)
            }
            val disc by produceState<ImageBitmap?>(null, texture) {
                value = withContext(Dispatchers.Default) { texture.render() }
            }
            PlayerCover(cover, Modifier.fillMaxSize().graphicsLayer {
                rotationZ = angleState.floatValue
                shape = CircleShape
                clip = true
            })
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
        val origin = TransformOrigin(deck.pivotX / deck.width, deck.pivotY / deck.height)
        val arm = remember(deck) { Modifier.tonearmDrawing(deck, origin) }
        Spacer(Modifier.fillMaxSize().graphicsLayer {
            transformOrigin = origin
            val contact = cue.value
            rotationZ = deck.angle(contact, if (contact > 0f) progress() else 0f)
        }.then(arm))
    }
}

@Composable
internal fun PlayerThemeSheet(applied: PlayerTheme, cover: Bitmap?, title: String, artist: String, videoNotice: String?, dismiss: () -> Unit, apply: (PlayerTheme) -> Unit) {
    val choices = PlayerTheme.entries
    val pager = rememberPagerState(initialPage = applied.ordinal) { choices.size }
    val scope = rememberCoroutineScope()
    val reduced = LocalReducedEffects.current
    fun select(index: Int) {
        scope.launch { if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
    }
    Dialog(dismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
        val deckBackdrop = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // Recording the glass itself here would create a cycle in Android's RenderNode tree.
        Box(Modifier.matchParentSize().layerBackdrop(deckBackdrop).background(
            Brush.verticalGradient(listOf(Color(0x22282830), Color(0x66141418)))
        ))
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
