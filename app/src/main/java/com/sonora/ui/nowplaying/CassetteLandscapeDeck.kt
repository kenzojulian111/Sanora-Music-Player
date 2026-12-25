package com.sonora.ui.nowplaying

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioManager
import android.os.BatteryManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.components.liquidGlass
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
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
    onOpenLyrics: () -> Unit,
    onOpenOutput: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val currentPos = rememberUpdatedState(positionMsProvider)
    val currentOnSeek = rememberUpdatedState(onSeek)

    // Live DAP status strip state (volume 0-100, clock HH:mm, battery %).
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var volumePct by remember {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        mutableIntStateOf((cur * 100) / max)
    }
    var clockText by remember { mutableStateOf(formatClockNow()) }
    var batteryPct by remember { mutableIntStateOf(100) }
    var charging by remember { mutableStateOf(false) }

    DisposableEffect(context) {
        val timeReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                clockText = formatClockNow()
            }
        }
        val batteryReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                if (level >= 0) batteryPct = (level * 100) / scale
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            }
        }
        context.registerReceiver(timeReceiver, IntentFilter(Intent.ACTION_TIME_TICK))
        context.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        onDispose {
            runCatching { context.unregisterReceiver(timeReceiver) }
            runCatching { context.unregisterReceiver(batteryReceiver) }
        }
    }

    // Shared rotation loop with smooth coast-to-stop physics.
    var spoolAngle by remember { mutableFloatStateOf(0f) }
    var eqPhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        if (!playing) {
            var last = withFrameNanos { it }
            var v = 0.6f
            while (v > 0.005f) {
                withFrameNanos { now ->
                    val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    last = now
                    v *= (1f - dt * 4.5f).coerceAtLeast(0f)
                    spoolAngle = (spoolAngle + 34f * v * dt) % 360f
                }
            }
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                last = now
                spoolAngle = (spoolAngle + 34f * dt) % 360f
                eqPhase = (eqPhase + dt * 5.2f) % (2f * PI.toFloat())
            }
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

    var showTotal by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(-1f) }
    var scrubAtMs by remember { mutableLongStateOf(0L) }

    val acrylicTint = remember(accent) {
        androidx.compose.ui.graphics.lerp(Color(0xFF4B4E73), accent, 0.25f)
    }

    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        detectTapGestures { toolbarVisible = !toolbarVisible }
    }) {
        // Full-bleed pre-baked tinted backdrop (ZERO live Modifier.blur!).
        if (wash != null) {
            Image(
                wash.asImageBitmap(), null,
                Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(
                        acrylicTint.copy(alpha = 0.62f),
                        acrylicTint.copy(alpha = 0.48f),
                        acrylicTint.copy(alpha = 0.68f),
                    )
                )
            )
        )

        // Safe-area embossed retro cassette shell.
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            val shellW = maxWidth
            val shellH = maxHeight

            // Cached outer acrylic frame + 5 Phillips screws + bottom trapezoid head-bridge.
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val w = size.width
                    val h = size.height
                    val corner = 22.dp.toPx()
                    val strokeOuter = 2.dp.toPx()
                    val trapTopY = h * 0.74f
                    val trapTopInset = w * 0.16f
                    val trapBottomInset = w * 0.08f
                    val trapPath = Path().apply {
                        moveTo(trapBottomInset, h)
                        lineTo(trapTopInset, trapTopY)
                        lineTo(w - trapTopInset, trapTopY)
                        lineTo(w - trapBottomInset, h)
                        close()
                    }
                    fun androidx.compose.ui.graphics.drawscope.DrawScope.drawScrew(cx: Float, cy: Float, r: Float) {
                        drawCircle(Color.White.copy(alpha = 0.85f), r, Offset(cx, cy))
                        drawCircle(Color.Black.copy(alpha = 0.45f), r, Offset(cx, cy), style = Stroke(1.2.dp.toPx()))
                        val arm = r * 0.48f
                        drawLine(Color(0xFF1F222A), Offset(cx - arm, cy - arm), Offset(cx + arm, cy + arm), strokeWidth = 1.6.dp.toPx())
                        drawLine(Color(0xFF1F222A), Offset(cx + arm, cy - arm), Offset(cx - arm, cy + arm), strokeWidth = 1.6.dp.toPx())
                    }
                    val screwR = 7.dp.toPx()
                    val screwPad = 18.dp.toPx()
                    onDrawBehind {
                        // Outer shell fill & specular bevel.
                        drawRoundRect(
                            Color.White.copy(alpha = 0.12f),
                            cornerRadius = CornerRadius(corner, corner)
                        )
                        drawRoundRect(
                            Brush.linearGradient(listOf(Color.White.copy(alpha = 0.65f), Color.White.copy(alpha = 0.18f))),
                            cornerRadius = CornerRadius(corner, corner),
                            style = Stroke(strokeOuter)
                        )
                        // Subtle diagonal corner rib accents.
                        for (i in 0..3) {
                            val off = i * 6.dp.toPx()
                            drawLine(Color.White.copy(alpha = 0.14f), Offset(8.dp.toPx() + off, h - 8.dp.toPx()), Offset(28.dp.toPx() + off, h - 44.dp.toPx()), strokeWidth = 1.dp.toPx())
                            drawLine(Color.White.copy(alpha = 0.14f), Offset(w - 8.dp.toPx() - off, h - 8.dp.toPx()), Offset(w - 28.dp.toPx() - off, h - 44.dp.toPx()), strokeWidth = 1.dp.toPx())
                        }
                        // Bottom faint concentric guide circles.
                        for (cx in listOf(w * 0.10f, w * 0.90f)) {
                            val cy = h * 0.85f
                            drawCircle(Color.White.copy(alpha = 0.18f), 22.dp.toPx(), Offset(cx, cy), style = Stroke(1.dp.toPx()))
                            drawCircle(Color.White.copy(alpha = 0.24f), 14.dp.toPx(), Offset(cx, cy), style = Stroke(1.dp.toPx()))
                            drawCircle(Color.White.copy(alpha = 0.18f), 6.dp.toPx(), Offset(cx, cy))
                        }
                        // Physical magnetic tape ribbon running from left spool -> orange guide rollers -> behind trapezoid -> right spool.
                        val rollerL = Offset(w * 0.14f, h * 0.87f)
                        val rollerR = Offset(w * 0.86f, h * 0.87f)
                        val rollerRadius = 11.dp.toPx()
                        val tapeRibbon = Path().apply {
                            moveTo(w * 0.24f, h * 0.56f)
                            lineTo(rollerL.x, rollerL.y)
                            lineTo(rollerR.x, rollerR.y)
                            lineTo(w * 0.76f, h * 0.56f)
                        }
                        drawPath(tapeRibbon, Color(0xFF4A2E19).copy(alpha = 0.72f), style = Stroke(3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
                        // 2 orange flanged guide rollers (Sony HF 60 style) in bottom corners.
                        for (rc in listOf(rollerL, rollerR)) {
                            drawCircle(Color(0xFFE06D2B), rollerRadius, rc)
                            drawCircle(Color(0xFFF7A064), rollerRadius * 0.86f, rc, style = Stroke(1.2.dp.toPx()))
                            drawCircle(Color(0xFF1A1C24), rollerRadius * 0.34f, rc)
                            drawCircle(Color.White.copy(alpha = 0.5f), rollerRadius * 0.14f, rc)
                        }
                        // Trapezoid head-bridge + wireframe grid lines.
                        drawPath(trapPath, Color.White.copy(alpha = 0.24f))
                        drawPath(trapPath, Color.White.copy(alpha = 0.55f), style = Stroke(1.4.dp.toPx()))
                        drawLine(Color.White.copy(alpha = 0.26f), Offset(trapTopInset * 0.85f, h * 0.83f), Offset(w - trapTopInset * 0.85f, h * 0.83f), strokeWidth = 1.dp.toPx())
                        drawLine(Color.White.copy(alpha = 0.26f), Offset(trapBottomInset * 1.1f, h * 0.91f), Offset(w - trapBottomInset * 1.1f, h * 0.91f), strokeWidth = 1.dp.toPx())
                        // 2 dark circular guide pin holes + 2 dark rounded-square alignment holes.
                        for (fx in listOf(0.29f, 0.71f)) {
                            val holeC = Offset(w * fx, h * 0.89f)
                            drawCircle(Color(0xFF14161D), 8.dp.toPx(), holeC)
                            drawCircle(Color.White.copy(alpha = 0.65f), 8.dp.toPx(), holeC, style = Stroke(1.2.dp.toPx()))
                        }
                        for (fx in listOf(0.39f, 0.61f)) {
                            val sq = 15.dp.toPx()
                            drawRoundRect(
                                Color(0xFF14161D),
                                topLeft = Offset(w * fx - sq / 2f, h * 0.88f - sq / 2f),
                                size = Size(sq, sq),
                                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                            )
                            drawRoundRect(
                                Color.White.copy(alpha = 0.6f),
                                topLeft = Offset(w * fx - sq / 2f, h * 0.88f - sq / 2f),
                                size = Size(sq, sq),
                                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                                style = Stroke(1.2.dp.toPx())
                            )
                        }
                        // 4 corner Phillips screws + 1 center ridge screw.
                        drawScrew(screwPad, screwPad, screwR)
                        drawScrew(w - screwPad, screwPad, screwR)
                        drawScrew(screwPad, h - screwPad, screwR)
                        drawScrew(w - screwPad, h - screwPad, screwR)
                        drawScrew(w * 0.5f, trapTopY + 11.dp.toPx(), screwR * 0.95f)
                    }
                }
            ) {
                // Top DAP status strip (live volume, 24h clock, battery %).
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 42.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Glyph(Symbol.SpeakerHigh, Modifier.size(13.dp))
                        Text("$volumePct", color = Color.White.copy(alpha = 0.92f), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(clockText, color = Color.White.copy(alpha = 0.94f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${batteryPct}%${if (charging) " ⚡" else ""}",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                // Center rounded label window (top 14% -> bottom 68%).
                Box(
                    Modifier.align(Alignment.TopCenter)
                        .padding(top = shellH * 0.13f, start = 28.dp, end = 28.dp)
                        .fillMaxWidth()
                        .height(shellH * 0.56f)
                        .clip(RoundedCornerShape(16.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                ) {
                    if (cover != null) {
                        Image(cover.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.30f)))

                    Column(
                        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Single non-duplicated Title ABOVE the tape cutout.
                        Text(
                            title,
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        // Central pill tape cutout bridge (spools + timestamps + 5-bar visualizer).
                        Box(
                            Modifier.fillMaxWidth(0.76f)
                                .height(shellH * 0.30f)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFF141620).copy(alpha = 0.72f))
                                .border(1.2.dp, Color.White.copy(alpha = 0.52f), RoundedCornerShape(999.dp))
                                .pointerInput(durationMs) {
                                    detectDragGestures(
                                        onDragStart = {
                                            scrubFraction = tapeProgress(currentPos.value(), durationMs)
                                            scrubAtMs = System.currentTimeMillis()
                                        },
                                        onDrag = { _, dragAmount ->
                                            if (durationMs <= 0L) return@detectDragGestures
                                            val delta = dragAmount.x / size.width.coerceAtLeast(1) * 0.6f
                                            scrubFraction = (scrubFraction + delta).coerceIn(0f, 1f)
                                            scrubAtMs = System.currentTimeMillis()
                                            currentOnSeek.value((scrubFraction * durationMs).toLong())
                                        },
                                        onDragEnd = { scrubAtMs = System.currentTimeMillis() }
                                    )
                                }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                Modifier.fillMaxSize(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val elapsed by remember { derivedStateOf { formatMmSs(currentPos.value()) } }
                                val rightText by remember(durationMs, showTotal) {
                                    derivedStateOf {
                                        if (showTotal) formatMmSs(durationMs)
                                        else "-" + formatMmSs((durationMs - currentPos.value()).coerceAtLeast(0L))
                                    }
                                }
                                Text(elapsed, color = Color.White, fontSize = 11.sp, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"))

                                // Left white 6-tooth molded spool hub.
                                CassetteSpoolHub(spoolAngle, isSupply = true, progressProvider = { tapeProgress(currentPos.value(), durationMs) }, sizeDp = 76.dp)

                                // Center 5-bar outlined capsule equalizer (tap to toggle Play/Pause).
                                Box(
                                    Modifier.weight(1f).fillMaxHeight()
                                        .clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            onToggle()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Canvas(Modifier.fillMaxWidth(0.78f).height(44.dp)) {
                                        // Subtle cassette window scale ticks (100 · 50 · 0) behind bars.
                                        val midY = size.height * 0.5f
                                        for (t in 0..10) {
                                            val tx = size.width * (t / 10f)
                                            val th = if (t % 5 == 0) 6.dp.toPx() else 3.dp.toPx()
                                            drawLine(
                                                Color.White.copy(alpha = if (t % 5 == 0) 0.28f else 0.14f),
                                                Offset(tx, midY - th), Offset(tx, midY + th),
                                                strokeWidth = 0.8.dp.toPx()
                                            )
                                        }
                                        // 5 sleek slim vertical rounded-capsule equalizer bars (never hollow circles).
                                        val bars = 5
                                        val barW = 7.dp.toPx().coerceAtMost(size.width / 10f)
                                        val totalGap = (size.width - bars * barW).coerceAtLeast(0f)
                                        val stepX = barW + totalGap / (bars - 1).coerceAtLeast(1)
                                        val minH = 14.dp.toPx().coerceAtMost(size.height * 0.45f)
                                        val maxH = size.height * 0.92f
                                        for (i in 0 until bars) {
                                            val wave = if (playing) (0.2f + 0.8f * kotlin.math.abs(sin(eqPhase + i * 0.85f))) else 0.08f
                                            val bh = (minH + (maxH - minH) * wave).coerceIn(minH, maxH)
                                            val bx = i * stepX
                                            val by = (size.height - bh) * 0.5f
                                            drawRoundRect(
                                                Color.White.copy(alpha = if (playing) 0.16f else 0.08f),
                                                topLeft = Offset(bx, by),
                                                size = Size(barW, bh),
                                                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                                            )
                                            drawRoundRect(
                                                Color.White.copy(alpha = if (playing) 0.88f else 0.50f),
                                                topLeft = Offset(bx, by),
                                                size = Size(barW, bh),
                                                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                                                style = Stroke(1.2.dp.toPx())
                                            )
                                        }
                                    }
                                }

                                // Right white 6-tooth molded spool hub.
                                CassetteSpoolHub(spoolAngle, isSupply = false, progressProvider = { tapeProgress(currentPos.value(), durationMs) }, sizeDp = 76.dp)

                                Text(
                                    rightText,
                                    Modifier.clickable { showTotal = !showTotal },
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                                )
                            }
                        }

                        // Artist + ONE compact honest audio spec line BELOW the tape cutout.
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(artist, color = Color.White.copy(alpha = 0.90f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(specLine, color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }

                // Ephemeral scrub time pill.
                if (scrubFraction >= 0f && System.currentTimeMillis() - scrubAtMs < 1500L) {
                    val em = (scrubFraction * durationMs).toLong()
                    val rm = (durationMs - em).coerceAtLeast(0L)
                    Box(
                        Modifier.align(Alignment.TopCenter).padding(top = 34.dp)
                            .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp, vertical = 3.dp)
                    ) {
                        Text("${formatMmSs(em)} / -${formatMmSs(rm)}", color = Color.White, fontSize = 11.sp)
                    }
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
            Row(
                Modifier.liquidGlass(CircleShape, Color(0xCC181820))
                    .border(1.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onExit, Modifier.size(38.dp)) { Glyph(Symbol.Down, Modifier.size(18.dp)) }
                IconButton(onLayoutSwitch, Modifier.size(38.dp)) { Glyph(Symbol.Album, Modifier.size(18.dp)) }
                IconButton(onPrevious, Modifier.size(38.dp)) { Glyph(Symbol.Previous, Modifier.size(18.dp)) }
                IconButton(onToggle, Modifier.size(38.dp)) { Glyph(if (playing) Symbol.Pause else Symbol.Play, Modifier.size(18.dp)) }
                IconButton(onNext, Modifier.size(38.dp)) { Glyph(Symbol.Next, Modifier.size(18.dp)) }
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

@Composable
private fun CassetteSpoolHub(
    angleDeg: Float,
    isSupply: Boolean,
    progressProvider: () -> Float,
    sizeDp: androidx.compose.ui.unit.Dp,
) {
    Canvas(
        Modifier.size(sizeDp).graphicsLayer { rotationZ = angleDeg }
    ) {
        val r = size.minDimension * 0.5f
        val p = progressProvider()
        val tapeR = if (isSupply) supplyTapeRadius(p, r * 0.60f, r * 0.99f) else takeupTapeRadius(p, r * 0.60f, r * 0.99f)
        // Area-preserving dark brown oxide tape pack with subtle concentric striations.
        drawCircle(
            Brush.radialGradient(
                0.0f to Color(0xFF20140C),
                0.65f to Color(0xFF452C18),
                1.0f to Color(0xFF1D120B),
                center = center, radius = tapeR.coerceAtLeast(1f)
            ),
            tapeR, center
        )
        for (i in 1..6) {
            val rr = r * 0.60f + (tapeR - r * 0.60f) * (i / 6f)
            if (rr > r * 0.62f) {
                drawCircle(Color(0xFF6B482C).copy(alpha = 0.28f), rr, center, style = Stroke(0.6.dp.toPx()))
            }
        }
        // Molded white flanged cassette spool ring with inner collar bevel.
        val hubOuter = r * 0.62f
        drawCircle(Color(0xFFF3F4F8), hubOuter, center)
        drawCircle(Color(0xFFBFC4CF), hubOuter, center, style = Stroke(1.4.dp.toPx()))
        drawCircle(Color(0xFF181A22), r * 0.44f, center)
        drawCircle(Color(0xFF2B2E38), r * 0.44f, center, style = Stroke(1.dp.toPx()))
        // 6 inward-pointing trapezoidal drive teeth/splines.
        for (i in 0 until 6) {
            val a = i * 60f
            rotate(a, pivot = center) {
                val twTop = r * 0.11f
                val twBot = r * 0.07f
                val tooth = Path().apply {
                    moveTo(center.x - twTop * 0.5f, center.y - r * 0.44f)
                    lineTo(center.x + twTop * 0.5f, center.y - r * 0.44f)
                    lineTo(center.x + twBot * 0.5f, center.y - r * 0.26f)
                    lineTo(center.x - twBot * 0.5f, center.y - r * 0.26f)
                    close()
                }
                drawPath(tooth, Color(0xFFF3F4F8))
            }
        }
        // Dark center spindle hole.
        drawCircle(Color(0xFF101218), r * 0.23f, center)
    }
}

private fun formatClockNow(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

private fun formatMmSs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
}
