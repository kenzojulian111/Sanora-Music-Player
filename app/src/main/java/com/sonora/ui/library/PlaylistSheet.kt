package com.sonora.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import com.sonora.ui.glass.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ui.theme.rememberReduceMotionEnabled

internal class PlaylistSheetState {
    var afterClose by mutableStateOf<(() -> Unit)?>(null)
        private set
    val closing get() = afterClose != null

    fun close(then: () -> Unit = {}) {
        if (!closing) afterClose = then
    }
}

internal fun shouldDismissPlaylistSheet(visible: Float, velocityDp: Float): Boolean = when {
    velocityDp >= 800f -> true
    velocityDp <= -800f -> false
    else -> visible < .65f
}

@Composable
internal fun PlaylistOptions(title: String, dismiss: () -> Unit, actions: @Composable PlaylistSheetState.() -> Unit) {
    val sheet = remember { PlaylistSheetState() }
    PlaylistSheet(title, sheet, dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) { sheet.actions() }
    }
}

@Composable
internal fun PlaylistSheetState.Option(
    label: String, icon: Symbol? = null, enabled: Boolean = true, destructive: Boolean = false, action: () -> Unit,
) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    TextButton(
        onClick = { close(action) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        enabled = enabled && !closing, colors = ButtonDefaults.textButtonColors(contentColor = color),
    ) {
        if (icon != null) {
            Glyph(icon, Modifier.size(20.dp))
            Spacer(Modifier.width(14.dp))
        }
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}

/** A single fraction drives the scrim and panel, including during a drag or interrupted entrance. */
@Composable
internal fun PlaylistSheet(
    title: String,
    state: PlaylistSheetState,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val reduced = rememberReduceMotionEnabled()
    val progress = remember { Animatable(if (reduced) 1f else 0f) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var height by remember { mutableIntStateOf(1) }
    val canDismiss = !state.closing && !busy
    val density = LocalDensity.current.density
    val dismiss by rememberUpdatedState(onDismiss)
    val afterClose = state.afterClose
    LaunchedEffect(afterClose, reduced) {
        val target = if (afterClose == null) 1f else 0f
        drag?.let { progress.snapTo(it); drag = null }
        if (reduced) progress.snapTo(target) else progress.animateTo(target, SonoraMotion.SheetSettle)
        if (afterClose != null) {
            dismiss()
            afterClose()
        }
    }
    val requestClose = { if (canDismiss) state.close() }
    Dialog(requestClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        LaunchedEffect(window) {
            window?.setDimAmount(0f)
            window?.setWindowAnimations(0)
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = .46f * (drag ?: progress.value).coerceIn(0f, 1f) }
                .background(Color.Black).clickable(remember { MutableInteractionSource() }, null,
                    enabled = canDismiss, onClick = requestClose))
            SonoraLiquidGlassSurface(
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .widthIn(max = 640.dp).fillMaxWidth()
                    .onSizeChanged { height = it.height.coerceAtLeast(1) }
                    .graphicsLayer { translationY = (1f - (drag ?: progress.value).coerceIn(0f, 1f)) * size.height }
                    .semantics { paneTitle = title }
                    .draggable(
                        state = rememberDraggableState { delta ->
                            drag = ((drag ?: progress.value) - delta / height).coerceIn(0f, 1f)
                        },
                        orientation = Orientation.Vertical,
                        enabled = canDismiss,
                        onDragStarted = {
                            progress.stop()
                            drag = progress.value
                        },
                        onDragStopped = { velocity ->
                            val fraction = drag ?: return@draggable
                            progress.snapTo(fraction)
                            drag = null
                            if (shouldDismissPlaylistSheet(fraction, velocity / density)) state.close()
                            else if (reduced) progress.snapTo(1f)
                            else progress.animateTo(1f, SonoraMotion.SheetSettle)
                        },
                    ),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                tier = LiquidGlassTier.SURFACE, backdrop = null,
            ) {
                Column(Modifier.navigationBarsPadding().imePadding().padding(horizontal = 24.dp).padding(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Spacer(Modifier.align(Alignment.CenterHorizontally).padding(vertical = 14.dp)
                        .size(36.dp, 4.dp).background(Color.White.copy(.32f), CircleShape))
                    Text(title, style = MaterialTheme.typography.titleLarge, color = SonoraTokens.Accent,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    content()
                }
            }
        }
    }
}
