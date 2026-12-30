package com.sonora.ui.nowplaying

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.sonora.R
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.glass.LiquidGlassTier
import com.sonora.ui.glass.SonoraLiquidGlassSurface
import com.sonora.ui.components.FloatingMenuState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-screen Landscape Transparent Retro Cassette Deck (inside unified Cassette mode).
 * Shares area-preserving tape transfer math (supplyTapeRadius / takeupTapeRadius) with
 * Portrait ReelDeck, uses zero live full-screen Modifier.blur, and properly unregisters
 * clock/battery BroadcastReceivers on dispose.
 */
@Composable
internal fun CassetteLandscapeDeck(
    title: String,
    artist: String,
    specLine: String,
    cover: Bitmap?,
    wash: Bitmap?,
    accent: Color,
    playing: Boolean,
    liked: Boolean,
    positionMsProvider: () -> Long,
    durationMs: Long,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onFavorite: () -> Unit,
    onExit: () -> Unit,
    onLayoutSwitch: () -> Unit,
    menu: FloatingMenuState,
    onOpenLyrics: () -> Unit,
    onOpenOutput: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val visible = rememberPlaybackVisible() && com.sonora.ui.theme.LocalMotionActive.current
    val running = com.sonora.ui.theme.rememberLoopEnabled(playing) && visible
    val currentPos = rememberUpdatedState(positionMsProvider)
    val currentOnSeek = rememberUpdatedState(onSeek)
    val scrub = remember(title, durationMs) { mutableFloatStateOf(-1f) }
    val progress = remember(scrub, durationMs) {
        { if (scrub.floatValue >= 0f) scrub.floatValue else tapeProgress(currentPos.value(), durationMs) }
    }
    val leftAngle = remember { mutableFloatStateOf(0f) }
    val rightAngle = remember { mutableFloatStateOf(0f) }
    val phase = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running, progress) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, .05f)
            last = now
            // Both spools transport the same linear length of tape per second.
            val p = progress()
            leftAngle.floatValue = (leftAngle.floatValue - 25f * dt / cassettePack(p, true)) % 360f
            rightAngle.floatValue = (rightAngle.floatValue - 25f * dt / cassettePack(p, false)) % 360f
            phase.floatValue = (phase.floatValue + dt * 5.2f) % (2f * PI.toFloat())
        }
    }

    // Auto-hiding floating Liquid Glass micro-toolbar (~3s idle).
    var toolbarVisible by remember { mutableStateOf(false) }
    LaunchedEffect(toolbarVisible) {
        if (toolbarVisible) {
            delay(3200L)
            toolbarVisible = false
        }
    }

    val density = LocalDensity.current
    val safe = WindowInsets.safeDrawing
    // Let the chassis and backdrop run under a side cutout. Protect the label on both sides.
    val inset = with(density) { maxOf(safe.getLeft(this, LayoutDirection.Ltr),
        safe.getRight(this, LayoutDirection.Ltr)).toDp() }
    val margin = maxOf(10.dp, inset - 26.dp)
    val acrylicTint = remember(accent) { lerp(Color(0xFF4B4E73), accent, .25f) }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        detectTapGestures { toolbarVisible = !toolbarVisible }
    }) {
        if (wash != null) Image(remember(wash) { wash.asImageBitmap() }, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Spacer(Modifier.matchParentSize().drawWithCache {
            val washTint = Brush.verticalGradient(listOf(acrylicTint.copy(.62f), acrylicTint.copy(.48f), acrylicTint.copy(.68f)))
            onDrawBehind { drawRect(washTint) }
        })
        BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(safe.only(WindowInsetsSides.Vertical))
                .padding(horizontal = margin, vertical = 8.dp)
        ) {
            val w = maxWidth
            val h = maxHeight
            val radius = minOf(h * .139f, w * .079f, 76.dp)
            val pillHeight = h * .30f
            val titleScale = (h / 285.dp).coerceIn(.70f, 1f)
            val shellShape = RoundedCornerShape(22.dp)
            Spacer(Modifier.matchParentSize().background(Color.White.copy(.12f), shellShape).drawWithCache {
                val highlight = Brush.linearGradient(listOf(Color.White.copy(.68f), Color.White.copy(.18f)))
                val stroke = Stroke(2.dp.toPx())
                val corner = CornerRadius(22.dp.toPx())
                onDrawBehind { drawRoundRect(highlight, cornerRadius = corner, style = stroke) }
            })
            CassetteStatus(visible, Modifier.fillMaxWidth().height(h * .11f).padding(horizontal = 38.dp))
            CassetteArt(cover, Modifier.align(Alignment.TopCenter).offset(y = h * .11f).fillMaxWidth(.89f).height(h * .60f))
            val window = Modifier.align(Alignment.TopCenter).offset(y = h * SPOOL_Y - pillHeight / 2)
                .fillMaxWidth(.82f).height(pillHeight)
            Spacer(window.background(Color(0xD0141620), CircleShape).border(1.dp, Color.White.copy(.48f), CircleShape))
            Spacer(Modifier.matchParentSize().graphicsLayer().cassetteTape(with(density) { radius.toPx() }, progress))
            Spacer(Modifier.matchParentSize().cassetteShell())
            Text(title, Modifier.align(Alignment.TopCenter).offset(y = h * .17f - (12.dp * titleScale)).fillMaxWidth(.8f),
                textAlign = TextAlign.Center, color = Color.White, fontSize = 17.sp * titleScale,
                lineHeight = 23.sp * titleScale, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            CassetteSpoolHub(leftAngle, true, progress, Modifier.absoluteOffset(w * SPOOL_X - radius, h * SPOOL_Y - radius).size(radius * 2))
            CassetteSpoolHub(rightAngle, false, progress, Modifier.absoluteOffset(w * (1f - SPOOL_X) - radius, h * SPOOL_Y - radius).size(radius * 2))
            Box(window.pointerInput(durationMs, scrub) {
                if (durationMs > 0L) detectHorizontalDragGestures(
                    onDragStart = { scrub.floatValue = tapeProgress(currentPos.value(), durationMs) },
                    onHorizontalDrag = { _, amount ->
                        scrub.floatValue = (scrub.floatValue + amount / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragCancel = { scrub.floatValue = -1f },
                    onDragEnd = {
                        currentOnSeek.value((scrub.floatValue * durationMs).toLong().coerceIn(0L, durationMs))
                        scrub.floatValue = -1f
                    },
                )
            }) {
                CassetteTime(currentPos, durationMs, scrub, false, Modifier.align(Alignment.CenterStart).width(w * .113f))
                CassetteTime(currentPos, durationMs, scrub, true, Modifier.align(Alignment.CenterEnd).width(w * .113f))
                CassetteMeter(phase, playing, onToggle, Modifier.align(Alignment.Center).fillMaxHeight().width(w * .24f))
            }
            Column(Modifier.align(Alignment.TopCenter).offset(y = h * .535f).height(h * .172f).fillMaxWidth(.56f),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Text(artist, color = Color.White, fontSize = 14.sp * titleScale, lineHeight = 18.sp * titleScale,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ColorStrip(false)
                    Text(specLine, Modifier.weight(1f, fill = false).background(Color.Black.copy(.5f), RoundedCornerShape(3.dp))
                        .border(1.dp, Color.White.copy(.32f), RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
                        color = Color(0xFFFFECD6), fontSize = 11.sp * titleScale, lineHeight = 14.sp * titleScale,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    ColorStrip(true)
                }
            }
        }

        // Auto-hiding floating Liquid Glass micro-toolbar (~3s idle).
        AnimatedVisibility(
            visible = toolbarVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 12.dp)
        ) {
            SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onExit, Modifier.size(38.dp)) { Glyph(Symbol.Down, Modifier.size(18.dp)) }
                    IconButton(onLayoutSwitch, Modifier.size(38.dp)) { Glyph(Symbol.Album, Modifier.size(18.dp)) }
                    PlayerMenuAnchor(menu) { show ->
                        val label = stringResource(R.string.menu_track_options)
                        IconButton(show, Modifier.size(38.dp).semantics { contentDescription = label }) {
                            Glyph(Symbol.More, Modifier.size(18.dp))
                        }
                    }
                    com.sonora.ui.SkipButton(Symbol.Previous, onPrevious, 18.dp, Modifier.size(38.dp))
                    com.sonora.ui.PlayPauseButton(playing, onToggle, Modifier.size(38.dp), 18.dp)
                    com.sonora.ui.SkipButton(Symbol.Next, onNext, 18.dp, Modifier.size(38.dp))
                    IconButton(onFavorite, Modifier.size(38.dp)) {
                        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides if (liked) Color(0xFFE3C57E) else Color.White) {
                            Glyph(Symbol.Star, Modifier.size(18.dp))
                        }
                    }
                    IconButton(onOpenLyrics, Modifier.size(38.dp)) { Glyph(Symbol.Lyrics, Modifier.size(18.dp)) }
                    IconButton(onOpenOutput, Modifier.size(38.dp)) { Glyph(Symbol.Route, Modifier.size(18.dp)) }
                    IconButton(onOpenQueue, Modifier.size(38.dp)) { Glyph(Symbol.Queue, Modifier.size(18.dp)) }
                }
            }
        }
    }
}

@Composable
private fun CassetteStatus(visible: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    var clock by remember { mutableStateOf(formatClockNow()) }
    var battery by remember { mutableIntStateOf(-1) }
    var charging by remember { mutableStateOf(false) }
    val directUsb by com.sonora.core.audio.usb.UsbAudioRuntime.directActive.collectAsState()
    val dacVolume by com.sonora.core.audio.usb.UsbAudioRuntime.hardwareVolumePercent.collectAsState()
    var volume by remember { mutableIntStateOf(-1) }
    DisposableEffect(context, visible) {
        if (!visible) return@DisposableEffect onDispose { }
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        fun updateVolume() {
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            volume = if (max > 0) audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max else -1
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = updateVolume()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_BATTERY_CHANGED) {
                    clock = formatClockNow()
                    return
                }
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                battery = if (level >= 0 && scale > 0) level * 100 / scale else -1
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        updateVolume()
        clock = formatClockNow()
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
        onDispose {
            context.unregisterReceiver(receiver)
            context.contentResolver.unregisterContentObserver(observer)
        }
    }
    Box(modifier) {
        Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Glyph(Symbol.SpeakerHigh, Modifier.size(13.dp))
            Text(if (directUsb) dacVolume?.toInt()?.toString() ?: "Fixed" else if (volume >= 0) volume.toString() else "—", color = Color.White, fontSize = 11.sp)
        }
        Text(clock, Modifier.align(Alignment.Center), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Text(if (battery >= 0) "$battery%${if (charging) " ⚡" else ""}" else "—", Modifier.align(Alignment.CenterEnd),
            color = Color.White, fontSize = 11.sp)
    }
}

@Composable
private fun CassetteArt(cover: Bitmap?, modifier: Modifier) {
    val art by produceState<ImageBitmap?>(null, cover) {
        value = null
        if (cover != null) value = withContext(Dispatchers.Default) {
            val scale = 512f / maxOf(cover.width, cover.height)
            if (scale >= 1f) cover.asImageBitmap() else Bitmap.createScaledBitmap(
                cover, (cover.width * scale).roundToInt().coerceAtLeast(1), (cover.height * scale).roundToInt().coerceAtLeast(1), true,
            ).asImageBitmap()
        }
    }
    val shape = RoundedCornerShape(16.dp)
    Box(modifier.clip(shape).border(1.dp, Color.White.copy(.45f), shape)) {
        art?.let { Image(it, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop) }
        Spacer(Modifier.matchParentSize().drawWithCache {
            val shadow = Brush.horizontalGradient(0f to Color.Black.copy(.15f), .28f to Color.Black.copy(.63f),
                .72f to Color.Black.copy(.63f), 1f to Color.Black.copy(.15f))
            onDrawBehind { drawRect(shadow) }
        })
    }
}

@Composable
private fun ColorStrip(reverse: Boolean) {
    Spacer(Modifier.size(38.dp, 6.dp).drawWithCache {
        val warm = Brush.horizontalGradient(0f to Color(0xFFFFD56B), .33f to Color(0xFFFFD56B),
            .33f to Color(0xFFF48C37), .67f to Color(0xFFF48C37), .67f to Color(0xFFDB4836), 1f to Color(0xFFDB4836))
        onDrawBehind { rotate(if (reverse) 180f else 0f) { drawRect(warm) } }
    })
}

@Composable
private fun CassetteTime(currentPos: State<() -> Long>, duration: Long, scrub: FloatState, right: Boolean, modifier: Modifier) {
    var total by remember { mutableStateOf(false) }
    val seconds by remember(duration, scrub) {
        derivedStateOf {
            val ms = if (scrub.floatValue >= 0f) (duration * scrub.floatValue).toLong() else currentPos.value()
            (when {
                !right -> ms
                total -> duration
                else -> duration - ms
            }).coerceAtLeast(0L) / 1000L
        }
    }
    Text((if (right && !total) "-" else "") + formatMmSs(seconds * 1000L),
        modifier.then(if (right) Modifier.clickable { total = !total } else Modifier).padding(vertical = 8.dp),
        textAlign = TextAlign.Center,
        color = Color.White, fontSize = 11.sp, maxLines = 1, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"))
}

@Composable
private fun CassetteMeter(phase: FloatState, playing: Boolean, onToggle: () -> Unit, modifier: Modifier) {
    val haptic = LocalHapticFeedback.current
    Box(modifier.clickable(onClickLabel = if (playing) "Pause" else "Play") {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onToggle()
    }) {
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween) {
            for (label in listOf("100", "50", "0")) Text(label, fontSize = 9.sp, lineHeight = 11.sp,
                color = Color.White.copy(.78f), fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.matchParentSize().padding(top = 15.dp, bottom = 6.dp).drawWithCache {
            val ruler = Path().apply {
                for (i in 0..40) {
                    val x = size.width * i / 40f
                    moveTo(x, 0f)
                    lineTo(x, if (i % 10 == 0) 7.dp.toPx() else if (i % 5 == 0) 5.dp.toPx() else 3.dp.toPx())
                }
            }
            val ticks = Stroke(.75.dp.toPx())
            onDrawBehind { drawPath(ruler, Color.White.copy(.46f), style = ticks) }
        })
        Spacer(Modifier.align(Alignment.Center).fillMaxWidth(.8f).fillMaxHeight().padding(top = 22.dp, bottom = 6.dp)
            .graphicsLayer().drawWithCache {
                val stroke = Stroke(1.2.dp.toPx())
                val maxH = size.height * .92f
                val minH = minOf(14.dp.toPx(), maxH * .52f)
                val barW = minOf(7.dp.toPx(), size.width / 10f, minH * .52f)
                val step = (size.width - barW) / 4f
                val corner = CornerRadius(barW / 2f)
                val fill = Color.White.copy(if (playing) .16f else .08f)
                val line = Color.White.copy(if (playing) .88f else .50f)
                onDrawBehind {
                    for (i in 0..4) {
                        val wave = if (playing) .2f + .8f * abs(sin(phase.floatValue + i * .85f)) else .08f
                        val height = minH + (maxH - minH) * wave
                        val pos = Offset(i * step, (size.height - height) * .5f)
                        val bar = Size(barW, height)
                        drawRoundRect(fill, pos, bar, corner)
                        drawRoundRect(line, pos, bar, corner, style = stroke)
                    }
                }
            })
    }
}

@Composable
private fun CassetteSpoolHub(angle: FloatState, supply: Boolean, progress: () -> Float, modifier: Modifier) {
    Box(modifier) {
        // Pack radius and hub rotation are separate GPU transforms. Neither rebuilds the teeth.
        Spacer(Modifier.matchParentSize().graphicsLayer {
            val radius = cassettePack(progress(), supply)
            scaleX = radius
            scaleY = radius
        }.drawWithCache {
            val radius = size.minDimension / 2f
            val oxide = Brush.radialGradient(listOf(Color(0xFF21140D), Color(0xFF603B20), Color(0xFF291910)),
                radius = radius.coerceAtLeast(1f))
            val winding = Stroke(.65.dp.toPx())
            val edge = Stroke(1.1.dp.toPx())
            onDrawBehind {
                drawCircle(oxide, radius)
                for (i in 1..12) drawCircle(Color(0x55B67D4C), radius * (1f - .05f * i), style = winding)
                drawCircle(Color(0xFFC28A55), radius, style = edge)
            }
        })
        Spacer(Modifier.matchParentSize().graphicsLayer { rotationZ = angle.floatValue }.drawWithCache {
            val c = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension * .5f * HUB_FRACTION
            val ring = Stroke(1.dp.toPx())
            val tooth = Path().apply {
                moveTo(c.x - r * .10f, c.y - r * .74f)
                lineTo(c.x + r * .10f, c.y - r * .74f)
                lineTo(c.x + r * .07f, c.y - r * .44f)
                lineTo(c.x - r * .07f, c.y - r * .44f)
                close()
            }
            val tab = Offset(c.x - r * .26f, c.y - r)
            val tabSize = Size(r * .52f, r * .26f)
            val corner = CornerRadius(r * .065f)
            onDrawBehind {
                drawCircle(Color(0xFFF3F4F8), r)
                drawCircle(Color(0xFFBFC4CF), r, style = ring)
                drawCircle(Color(0xFF181A22), r * .71f)
                drawCircle(Color(0xFF676972), r * .71f, style = ring)
                for (i in 0..5) rotate(i * 60f) { drawPath(tooth, Color(0xFFF3F4F8)) }
                drawCircle(Color(0xFF101218), r * .35f)
                drawRoundRect(Color(0xFFF87723), tab, tabSize, corner)
                drawRoundRect(Color(0xFFC25716), tab, tabSize, corner, style = ring)
                drawLine(Color(0xFFFFDC96), c - Offset(.18f, .92f) * r, c - Offset(-.18f, .92f) * r, r * .06f)
            }
        })
    }
}

private fun formatClockNow(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun formatMmSs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
}
