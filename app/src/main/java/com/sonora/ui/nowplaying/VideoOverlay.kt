package com.sonora.ui.nowplaying

import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ytm.videoQualityLabel
import kotlinx.coroutines.delay

@Composable
internal fun VideoFullscreenEffect(fullscreen: Boolean, exit: () -> Unit) {
    val host = LocalActivity.current
    BackHandler(enabled = fullscreen, onBack = exit)
    if (!fullscreen || host == null) return
    DisposableEffect(host) {
        val view = host.window.decorView
        val bars = WindowCompat.getInsetsController(host.window, view)
        val previousBehavior = bars.systemBarsBehavior
        val previousOrientation = host.requestedOrientation
        val insets = ViewCompat.getRootWindowInsets(view)
        val status = WindowInsetsCompat.Type.statusBars()
        val navigation = WindowInsetsCompat.Type.navigationBars()
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        val rotate = !host.isInMultiWindowMode
        if (rotate) host.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            bars.systemBarsBehavior = previousBehavior
            if (insets?.isVisible(status) != false) bars.show(status)
            if (insets?.isVisible(navigation) != false) bars.show(navigation)
            if (rotate && !host.isFinishing) host.requestedOrientation = previousOrientation
        }
    }
}

@Composable
internal fun BoxScope.VideoOverlay(
    title: String,
    playing: Boolean,
    fullscreen: Boolean,
    onFullscreen: (Boolean) -> Unit,
    height: Int?,
    available: List<Int>,
    selected: Int?,
    onQuality: (Int?) -> Unit,
    onToggle: () -> Unit,
    seekbar: @Composable () -> Unit,
) {
    var visible by remember(title, fullscreen, playing) { mutableStateOf(true) }
    var menu by remember(title, fullscreen) { mutableStateOf(false) }
    var touching by remember { mutableStateOf(false) }
    val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        3_000L, containsIcons = true, containsText = true, containsControls = true,
    ) ?: 3_000L
    LaunchedEffect(title, fullscreen, visible, playing, menu, touching, timeout) {
        if (visible && playing && !menu && !touching) {
            delay(timeout)
            visible = false
        }
    }

    Box(Modifier.matchParentSize().pointerInput(Unit) {
        // Observe before the seekbar consumes movement; never intercept the scrub itself.
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            touching = true
            try {
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                } while (event.changes.any { it.pressed })
            } finally {
                touching = false
            }
        }
    }) {
        Box(Modifier.matchParentSize().clickable(
            interactionSource = null, indication = null,
            onClickLabel = if (visible) "Hide video controls" else "Show video controls",
        ) { visible = !visible })
        AnimatedVisibility(visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(180))) {
            val scrim = remember(fullscreen) {
                Brush.verticalGradient(
                    0f to Color.Black.copy(.55f), .32f to Color.Transparent,
                    .62f to Color.Transparent, 1f to if (fullscreen) Color.Black.copy(.74f) else Color.Transparent,
                )
            }
            Box(Modifier.fillMaxSize().background(scrim)
                .then(if (fullscreen) Modifier.displayCutoutPadding().padding(14.dp) else Modifier.padding(6.dp))) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (fullscreen) Text(
                        title, Modifier.weight(1f).padding(horizontal = 10.dp),
                        style = MaterialTheme.typography.titleMedium, color = Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    ) else Spacer(Modifier.weight(1f))
                    QualityPicker(height, available, selected, menu, { menu = it }, onQuality)
                    IconButton(
                        onClick = { onFullscreen(!fullscreen) },
                        modifier = Modifier.semantics {
                            contentDescription = if (fullscreen) "Exit fullscreen" else "Enter fullscreen"
                        },
                    ) {
                        Canvas(Modifier.size(34.dp).background(Color.Black.copy(.55f), CircleShape)) {
                            val inset = size.width * if (fullscreen) .39f else .25f
                            val arm = size.width * if (fullscreen) -.15f else .15f
                            repeat(4) { i ->
                                val left = i % 2 == 0
                                val top = i < 2
                                val corner = Offset(if (left) inset else size.width - inset, if (top) inset else size.height - inset)
                                drawLine(Color.White, corner, corner + Offset(if (left) arm else -arm, 0f), 2.dp.toPx(), StrokeCap.Round)
                                drawLine(Color.White, corner, corner + Offset(0f, if (top) arm else -arm), 2.dp.toPx(), StrokeCap.Round)
                            }
                        }
                    }
                }
                if (fullscreen) {
                    IconButton(onToggle, Modifier.align(Alignment.Center).size(62.dp)
                        .background(Color.Black.copy(.52f), CircleShape)
                        .semantics { contentDescription = if (playing) "Pause playback" else "Start playback" }) {
                        CompositionLocalProvider(LocalContentColor provides Color.White) {
                            Glyph(if (playing) Symbol.Pause else Symbol.Play, Modifier.size(34.dp))
                        }
                    }
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 14.dp)) { seekbar() }
                }
            }
        }
    }
}

@Composable
private fun QualityPicker(
    height: Int?, available: List<Int>, selected: Int?, expanded: Boolean,
    show: (Boolean) -> Unit, onQuality: (Int?) -> Unit,
) {
    val options = remember(available) { available.filter { it > 0 }.distinct().sortedDescending() }
    Box {
        Box(Modifier.height(48.dp).clip(CircleShape).clickable(role = Role.Button) { show(true) }
            .semantics {
                contentDescription = "Video quality"
                stateDescription = height?.takeIf { it > 0 }?.let { "${it}p" } ?: "Auto"
            }, contentAlignment = Alignment.Center) {
            Text(videoQualityLabel(height), Modifier.background(Color.Black.copy(.62f), CircleShape)
                .padding(horizontal = 13.dp, vertical = 7.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
        }
        DropdownMenu(
            expanded = expanded, onDismissRequest = { show(false) },
            shape = RoundedCornerShape(18.dp), containerColor = Color(0xF518181D),
        ) {
            (listOf<Int?>(null) + options).forEach { option ->
                val chosen = option == selected?.takeIf { it in options }
                DropdownMenuItem(
                    text = { Text(if (option == null) "Auto" else "${option}p  ·  ${videoQualityLabel(option)}", color = Color.White) },
                    trailingIcon = { if (chosen) Text("✓", color = Color.White) },
                    onClick = {
                        show(false)
                        if (!chosen) onQuality(option)
                    },
                )
            }
        }
    }
}
