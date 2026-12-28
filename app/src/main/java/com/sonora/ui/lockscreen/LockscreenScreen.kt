package com.sonora.ui.lockscreen

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.sonora.R
import android.graphics.Bitmap
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.graphics.scale
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.sonora.playback.PlaybackState
import com.sonora.playback.PlaybackRuntime
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.ui.CoverBitmap
import com.sonora.ui.Glyph
import com.sonora.ui.SkipButton
import com.sonora.ui.Symbol
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import com.sonora.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.sonora.ui.components.glassIsActive
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.glass.LocalSonoraBackdropLayer
import com.sonora.ui.glass.SonoraLiquidGlassSurface
import com.sonora.ui.nowplaying.PlayerArtwork
import com.sonora.ui.nowplaying.PlayerBackdrop
import com.sonora.ui.theme.LocalReducedEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sonora.ui.time
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * The lockscreen overlay: a clock, the playing artwork and transport, drawn
 * over the system keyguard. Every colour follows the artwork (see
 * [LockscreenPalette]); swiping up unlocks the device.
 */
@Composable
internal fun LockscreenScreen(
    playback: PlaybackState,
    cover: Bitmap?,
    theme: LockscreenTheme,
    onTheme: (LockscreenTheme) -> Unit,
    positionMs: () -> Long,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onRepeat: () -> Unit,
    onShuffle: () -> Unit,
    onUnlock: () -> Unit,
    lyrics: String? = null,
    archiveName: String = "SONORA",
    onFavorite: () -> Unit = {},
    liked: Boolean = false,
) {
    val palette = if (theme == LockscreenTheme.DISC) LockscreenPalette.Neutral else remember(cover) { cover?.let(LockscreenPalette::from) ?: LockscreenPalette.Neutral }
    val hasTrack = playback.currentId != null
    var picker by remember { mutableStateOf(false) }
    val threshold = with(LocalDensity.current) { 96.dp.toPx() }
    var dragging by remember { mutableStateOf(false) }
    var dragY by remember { mutableFloatStateOf(0f) }
    val offsetY by animateFloatAsState(
        targetValue = if (dragging) dragY else 0f,
        animationSpec = tween(if (dragging) 0 else 260),
        label = "lockscreen unlock drag",
    )
    Box(
        Modifier.fillMaxSize()
            .pointerInput(threshold) {
                detectVerticalDragGestures(
                    onVerticalDrag = { change, amount ->
                        change.consume()
                        dragging = true
                        dragY = (dragY + amount).coerceAtMost(0f)
                    },
                    onDragEnd = {
                        dragging = false
                        if (dragY < -threshold) onUnlock()
                        dragY = 0f
                    },
                    onDragCancel = { dragging = false; dragY = 0f },
                )
            },
    ) {
        val capture = if (android.os.Build.VERSION.SDK_INT >= 31 && !LocalReducedEffects.current && glassIsActive())
            rememberLayerBackdrop() else null
        Box(Modifier.matchParentSize().then(if (capture != null) Modifier.layerBackdrop(capture) else Modifier)) {
            if (theme == LockscreenTheme.DISC) {
                val artwork by produceState(PlayerArtwork(), cover) {
                    value = withContext(Dispatchers.Default) { cover?.let(PlayerArtwork::from) ?: PlayerArtwork() }
                }
                PlayerBackdrop(artwork, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(
                    Color.Black.copy(alpha = .38f), Color.Black.copy(alpha = .25f), Color.Black.copy(alpha = .38f),
                ))))
            } else Crossfade(palette to cover, animationSpec = tween(if (LocalReducedEffects.current) 0 else 620), label = "lockscreen artwork") { (tint, artwork) ->
                LockscreenBackdrop(tint, artwork, poster = theme == LockscreenTheme.POSTER)
            }
        }
        CompositionLocalProvider(LocalSonoraBackdropLayer provides capture) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .offset { IntOffset(0, offsetY.roundToInt()) }
                .graphicsLayer { alpha = (1f - (-offsetY) / (size.height * .55f)).coerceIn(.2f, 1f) },
        ) {
        if (theme == LockscreenTheme.DISC) {
            DiscLockscreen(
                playback = playback,
                cover = cover,
                palette = palette,
                lyrics = lyrics,
                archiveName = archiveName,
                progress = {
                    val duration = playback.durationMs
                    if (duration > 0) positionMs().toFloat() / duration else 0f
                },
                onToggle = onToggle,
                onNext = onNext,
                onPrevious = onPrevious,
                onRepeat = onRepeat,
                liked = liked,
                onFavorite = onFavorite,
                onSeek = onSeek,
            )
        } else {
        val landscape = maxWidth > maxHeight
        val bars = WindowInsets.systemBars
        if (landscape) {
            Row(
                Modifier.fillMaxSize().windowInsetsPadding(bars).padding(horizontal = 32.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(30.dp),
            ) {
                Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth()) {
                        LockClock(palette, Alignment.CenterHorizontally, compact = true)
                        LockThemeButton(palette, { picker = true }, Modifier.align(Alignment.TopEnd))
                    }
                    if (theme == LockscreenTheme.POSTER) Spacer(Modifier.weight(1f).fillMaxWidth())
                    else Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        BoxWithConstraints { LockArtwork(cover, palette, minOf(maxWidth, maxHeight)) }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Spacer(Modifier.weight(1f))
                    LockTrackInfo(playback, palette, hasTrack)
                    Spacer(Modifier.height(10.dp))
                    if (hasTrack) {
                        LockSeek(playback, positionMs, palette, onSeek)
                        Spacer(Modifier.height(6.dp))
                        LockTransport(playback, palette, onToggle, onNext, onPrevious, onRepeat, onShuffle)
                    }
                    Spacer(Modifier.weight(1f))
                    LockUnlockHint(palette, onUnlock)
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().windowInsetsPadding(bars).padding(horizontal = 26.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.fillMaxWidth()) {
                    LockClock(palette, Alignment.CenterHorizontally, compact = true, modifier = Modifier.align(Alignment.Center))
                    LockThemeButton(palette, { picker = true }, Modifier.align(Alignment.TopEnd))
                }
                if (theme == LockscreenTheme.POSTER) Spacer(Modifier.fillMaxWidth().weight(1f))
                else Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    BoxWithConstraints { LockArtwork(cover, palette, minOf(maxWidth, maxHeight)) }
                }
                Spacer(Modifier.height(20.dp))
                LockTrackInfo(playback, palette, hasTrack, centered = true)
                Spacer(Modifier.height(6.dp))
                if (hasTrack) {
                    LockSeek(playback, positionMs, palette, onSeek)
                    Spacer(Modifier.height(4.dp))
                    LockTransport(playback, palette, onToggle, onNext, onPrevious, onRepeat, onShuffle)
                }
                Spacer(Modifier.height(10.dp))
                LockUnlockHint(palette, onUnlock)
            }
        }
        if (picker) LockscreenThemePicker(theme, palette, { onTheme(it); picker = false }, { picker = false })
        }
        }
        }
    }
}

@Composable
private fun LockscreenBackdrop(palette: LockscreenPalette, cover: Bitmap?, poster: Boolean = false) {
    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(palette.top, palette.middle, palette.bottom)),
        ),
    ) {
        if (poster && cover != null) {
            Image(cover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else Box(Modifier.fillMaxSize().drawWithCache {
            val glow = Brush.radialGradient(
                listOf(palette.accent.copy(alpha = if (palette.light) .26f else .36f), Color.Transparent),
                center = Offset(size.width * .5f, size.height * .52f),
                radius = size.maxDimension * .78f,
            )
            onDrawBehind { drawCircle(glow) }
        })
        if (cover != null && !poster && !LocalReducedEffects.current) {
            val wash = remember(cover) { cover.scale(5, 5) }
            Image(
                wash.asImageBitmap(), null,
                Modifier.fillMaxSize().graphicsLayer { alpha = if (palette.light) .18f else .28f },
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                if (poster) Brush.verticalGradient(
                    0f to palette.top.copy(alpha = .55f),
                    .34f to palette.middle.copy(alpha = .30f),
                    .68f to palette.middle.copy(alpha = .68f),
                    1f to palette.bottom.copy(alpha = .94f),
                ) else Brush.verticalGradient(
                    0f to Color.Transparent,
                    .5f to palette.middle.copy(alpha = .22f),
                    1f to palette.bottom.copy(alpha = .82f),
                ),
            ),
        )
    }
}

@Composable
private fun LockClock(
    palette: LockscreenPalette,
    horizontal: Alignment.Horizontal,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        // Stop the clock (and its once-a-second recomposition) as soon as the
        // screen goes off; showWhenLocked activities still compose while stopped.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = LocalDateTime.now()
                delay(1000L - System.currentTimeMillis() % 1000L)
            }
        }
    }
    val is24 = remember(context) { android.text.format.DateFormat.is24HourFormat(context) }
    val locale = LocalResources.current.configuration.locales[0]
    val timeFormat = remember(is24, locale) { DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm", locale) }
    val dateFormat = remember(locale) { DateTimeFormatter.ofPattern("EEEE, d MMMM", locale) }
    Column(modifier, horizontalAlignment = horizontal) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                now.format(timeFormat),
                fontSize = if (compact) 46.sp else 62.sp,
                lineHeight = if (compact) 48.sp else 64.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = (-2).sp,
                color = palette.text,
            )
            if (!is24) Text(
                if (now.hour < 12) "AM" else "PM",
                Modifier.padding(start = 5.dp, bottom = if (compact) 6.dp else 10.dp),
                fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, color = palette.secondary,
            )
        }
        Text(
            now.format(dateFormat).uppercase(locale),
            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp,
            color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LockArtwork(cover: Bitmap?, palette: LockscreenPalette, side: androidx.compose.ui.unit.Dp) {
    val shape = RoundedCornerShape(26.dp)
    Box(
        Modifier.size(side)
            .graphicsLayer { shadowElevation = 30.dp.toPx(); this.shape = shape },
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(
            targetState = cover,
            animationSpec = tween(if (LocalReducedEffects.current) 0 else 320),
            label = "lockscreen artwork",
        ) {
            Box(Modifier.fillMaxSize().clip(shape).border(0.75.dp, palette.border, shape)) {
                CoverBitmap(it, Modifier.fillMaxSize(), 0.dp)
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(Color.White.copy(alpha = .12f), Color.Transparent, Color.Black.copy(alpha = .18f)),
                        ),
                    ),
                )
            }
        }
    }
}

@Composable
private fun LockTrackInfo(playback: PlaybackState, palette: LockscreenPalette, hasTrack: Boolean, centered: Boolean = false) {
    val horizontal = if (centered) Alignment.CenterHorizontally else Alignment.Start
    Column(Modifier.fillMaxWidth(), horizontalAlignment = horizontal) {
        Text(
            if (hasTrack) playback.title else stringResource(R.string.idle),
            fontSize = 22.sp, lineHeight = 27.sp, fontWeight = FontWeight.Bold,
            color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else androidx.compose.ui.text.style.TextAlign.Start,
        )
        Text(
            if (hasTrack) listOf(playback.artist, playback.album).filter { it.isNotBlank() }.joinToString(" · ") else stringResource(R.string.play_something),
            fontSize = 13.sp, fontWeight = FontWeight.Medium,
            color = palette.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (hasTrack && playback.queueIndex >= 0 && playback.queue.isNotEmpty()) Text(
            "${playback.queueIndex + 1} / ${playback.queue.size}",
            fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.sp, color = palette.secondary,
        )
    }
}

@Composable
private fun LockSeek(playback: PlaybackState, positionMs: () -> Long, palette: LockscreenPalette, onSeek: (Long) -> Unit) {
    val duration = playback.durationMs
    var dragValue by remember { mutableStateOf<Float?>(null) }
    val live = positionMs().coerceIn(0L, duration.coerceAtLeast(0L))
    val shown = dragValue?.toLong() ?: live
    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = if (duration > 0) (dragValue ?: live.toFloat()) / duration else 0f,
            onValueChange = { dragValue = it * duration },
            onValueChangeFinished = {
                dragValue?.let { onSeek(it.toLong()) }
                dragValue = null
            },
            enabled = duration > 0,
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                inactiveTrackColor = palette.text.copy(alpha = .18f),
                disabledThumbColor = palette.secondary,
                disabledActiveTrackColor = palette.accent.copy(alpha = .4f),
                disabledInactiveTrackColor = palette.text.copy(alpha = .12f),
            ),
            modifier = Modifier.fillMaxWidth().height(30.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(time(shown), fontSize = 11.sp, color = palette.secondary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(time(duration), fontSize = 11.sp, color = palette.secondary, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun LockTransport(
    playback: PlaybackState,
    palette: LockscreenPalette,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onRepeat: () -> Unit,
    onShuffle: () -> Unit,
) {
    val session = PlaybackRuntime.session.collectAsStateWithLifecycle().value
    val shuffled = session?.shuffleEnabled?.collectAsStateWithLifecycle()?.value ?: playback.shuffle
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        IconButton(
            onShuffle,
            colors = IconButtonDefaults.iconButtonColors(contentColor = if (shuffled) palette.accent else palette.secondary),
            modifier = Modifier.semantics { contentDescription = if (shuffled) "Turn shuffle off" else "Turn shuffle on" },
        ) { Glyph(Symbol.Shuffle, Modifier.size(20.dp)) }
        SkipButton(Symbol.Previous, onPrevious, 28.dp, colors = IconButtonDefaults.iconButtonColors(contentColor = palette.text))
        Box(
            Modifier.size(70.dp).clip(CircleShape).background(palette.accent)
                .clickable(onClickLabel = if (playback.playing) "Pause" else "Play", onClick = onToggle)
                .semantics { contentDescription = if (playback.playing) "Pause" else "Play" },
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides palette.onAccent) {
                Glyph(if (playback.playing) Symbol.Pause else Symbol.Play, Modifier.size(30.dp))
            }
        }
        SkipButton(Symbol.Next, onNext, 28.dp, colors = IconButtonDefaults.iconButtonColors(contentColor = palette.text))
        Box(contentAlignment = Alignment.Center) {
            IconButton(
                onRepeat,
                colors = IconButtonDefaults.iconButtonColors(contentColor = if (playback.repeatMode != 0) palette.accent else palette.secondary),
                modifier = Modifier.semantics {
                    contentDescription = when (playback.repeatMode) {
                        1 -> "Repeat queue on"
                        2 -> "Repeat one track on"
                        else -> "Repeat off"
                    }
                },
            ) { Glyph(Symbol.Repeat, Modifier.size(20.dp)) }
            if (playback.repeatMode == 2) Text(
                "1", Modifier.align(Alignment.BottomEnd).padding(end = 9.dp, bottom = 7.dp),
                fontSize = 9.sp, fontWeight = FontWeight.ExtraBold, color = palette.accent,
            )
        }
    }
}

@Composable
private fun LockThemeButton(palette: LockscreenPalette, onClick: () -> Unit, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalContentColor provides palette.text) {
        SonoraLiquidGlassSurface(modifier.size(44.dp), tier = LiquidGlassTier.LENS) {
            IconButton(onClick, Modifier.align(Alignment.Center).semantics { contentDescription = "Choose lockscreen theme" }) {
                Glyph(Symbol.Palette, Modifier.size(19.dp))
            }
        }
    }
}

@Composable
private fun LockscreenThemePicker(
    theme: LockscreenTheme,
    palette: LockscreenPalette,
    onPick: (LockscreenTheme) -> Unit,
    dismiss: () -> Unit,
) {
    Dialog(dismiss) {
        // A dialog has its own window, so it cannot sample the lockscreen layer.
        SonoraLiquidGlassSurface(Modifier.widthIn(max = 380.dp).fillMaxWidth(.92f),
            shape = RoundedCornerShape(26.dp), tier = LiquidGlassTier.SURFACE, backdrop = null) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "Lockscreen layout",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
            )
            LockscreenTheme.entries.forEach { option ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(if (option == theme) Color.White.copy(alpha = .10f) else Color.Transparent)
                        .clickable { onPick(option) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    LockThemePreview(option, palette)
                    Column(Modifier.weight(1f)) {
                        Text(option.label, color = Color.White, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        Text(
                            option.hint, color = Color.White.copy(alpha = .58f),
                            style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (option == theme) Box(Modifier.size(8.dp).clip(CircleShape).background(palette.accent))
                }
            }
        }
        }
    }
}

@Composable
private fun LockThemePreview(theme: LockscreenTheme, palette: LockscreenPalette) {
    Box(
        Modifier.size(46.dp, 30.dp).clip(RoundedCornerShape(9.dp))
            .background(Brush.horizontalGradient(listOf(palette.top, palette.middle, palette.bottom))),
        contentAlignment = Alignment.Center,
    ) {
        when (theme) {
            LockscreenTheme.DISC -> {
                Box(
                    Modifier.align(Alignment.CenterEnd).offset(x = 9.dp).size(28.dp)
                        .clip(CircleShape).background(palette.accent),
                )
                Box(
                    Modifier.align(Alignment.CenterStart).padding(start = 6.dp).size(6.dp, 20.dp)
                        .clip(RoundedCornerShape(3.dp)).background(palette.text.copy(alpha = .4f)),
                )
            }
            LockscreenTheme.COVER -> Box(
                Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)).background(palette.accent),
            )
            LockscreenTheme.POSTER -> {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(listOf(Color.Transparent, palette.bottom.copy(alpha = .85f))),
                    ),
                )
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(Modifier.size(20.dp, 2.dp).background(palette.text.copy(alpha = .85f), CircleShape))
                    Box(Modifier.size(13.dp, 2.dp).background(palette.text.copy(alpha = .5f), CircleShape))
                }
            }
        }
    }
}

@Composable
private fun LockUnlockHint(palette: LockscreenPalette, onUnlock: () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides palette.secondary) {
        Column(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Unlock", onClick = onUnlock).padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Glyph(
                Symbol.Chevron,
                Modifier.size(18.dp).graphicsLayer { rotationZ = -90f },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Glyph(Symbol.Lock, Modifier.size(12.dp))
                Text(stringResource(R.string.swipe_unlock), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .4.sp)
            }
        }
    }
}

