package com.sonora.ui.nowplaying

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.R
import com.sonora.data.DownloadStage
import com.sonora.data.DownloadTracker
import com.sonora.data.Track
import com.sonora.player.PlayerTheme
import com.sonora.ui.Glyph
import com.sonora.ui.components.FloatingMenuState
import com.sonora.ui.glass.*
import com.sonora.ui.components.backdrop.backdrops.LayerBackdrop
import com.sonora.ui.components.floatingMenuOrigin
import com.sonora.ui.components.playerMenuStyle
import com.sonora.ui.formatLabel
import com.sonora.ui.theme.SonoraMotion
import com.sonora.ui.theme.SonoraTokens
import com.sonora.ui.theme.sonoraPressScale
import com.sonora.ui.time
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun PlayerMenuAnchor(menu: FloatingMenuState, button: @Composable (() -> Unit) -> Unit) {
    var bounds by remember { mutableStateOf<Rect?>(null) }
    Box(Modifier.onGloballyPositioned { bounds = it.boundsInRoot() }) {
        button { menu.show(bounds) }
    }
}

@Composable
internal fun PlayerOverflowMenu(
    menu: FloatingMenuState,
    source: LayerBackdrop?,
    track: Track?,
    theme: PlayerTheme,
    synced: Boolean,
    liked: Boolean,
    autoPlay: Boolean,
    links: PlayerMenuLinks,
    onAction: (PlayerAction, DownloadStage?) -> Unit,
) {
    val phase = menu.phase
    val reduced = menu.reduced()
    val style = playerMenuStyle(Build.VERSION.SDK_INT, reduced || source == null)
    val opacity = remember(menu) { Animatable(0f) }
    val scale = remember(menu) { Animatable(.78f) }
    var panel by remember(menu) { mutableStateOf<Rect?>(null) }
    val focus = LocalFocusManager.current
    val panelFocus = remember { FocusRequester() }
    val title = stringResource(R.string.menu_track_options)
    BackHandler { menu.close() }
    LaunchedEffect(menu, phase, reduced) {
        val closing = phase is FloatingMenuState.Phase.Closing
        if (reduced) {
            opacity.snapTo(1f)
            scale.snapTo(1f)
            menu.blur.snapTo(0f)
        } else if (closing) {
            coroutineScope {
                val exit = tween<Float>(160, easing = SonoraMotion.QuickExit)
                launch { opacity.animateTo(0f, exit) }
                launch { menu.blur.animateTo(0f, exit) }
                launch { scale.animateTo(.82f, exit) }
            }
        } else {
            launch { opacity.animateTo(1f, tween(190, easing = SonoraMotion.FluidDecelerate)) }
            launch { menu.blur.animateTo(1f, tween(240)) }
            launch { scale.animateTo(1f, spring(.8f, Spring.StiffnessMediumLow)) }
        }
        if (closing) menu.finishClose(phase)
    }

    Box(Modifier.fillMaxSize().semantics {
        dialog()
        isTraversalGroup = true
        paneTitle = title
        dismiss { menu.close(); true }
    }) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = if (reduced) 1f else menu.blur.value }
            .background(Color.Black.copy(style.scrimAlpha))
            .pointerInput(menu) { detectTapGestures { menu.close() } })
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 14.dp, vertical = 16.dp),
            contentAlignment = Alignment.CenterEnd) {
            // The focus target only exists after BoxWithConstraints has composed its content.
            LaunchedEffect(menu, phase) {
                focus.clearFocus(force = true)
                if (!menu.closing) panelFocus.requestFocus()
            }
            val width = ((maxWidth + 28.dp) * .71f).coerceIn(256.dp, 316.dp).coerceAtMost(maxWidth)
            // Measure outside the animated layer so zoom never moves the pivot or the sampled crop.
            Box(Modifier.width(width).onGloballyPositioned { panel = it.boundsInRoot() }) {
                SonoraLiquidGlassSurface(
                    Modifier.fillMaxWidth().graphicsLayer {
                        transformOrigin = floatingMenuOrigin(menu.anchor, panel)
                        alpha = if (reduced) 1f else opacity.value
                        scaleX = if (reduced) 1f else scale.value
                        scaleY = scaleX
                    }.focusRequester(panelFocus).focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
                    shape = RoundedCornerShape(28.dp), tier = LiquidGlassTier.SURFACE, backdrop = source,
                    restingOrigin = panel?.takeIf { it.isFinite && !it.isEmpty }?.topLeft?.round(),
                    cropAlpha = if (reduced) null else menu.blur.asState(),
                ) {
                    // Intercept even the blank areas between actions inside the clipped panel.
                    Surface(color = Color.Transparent, contentColor = Color.White.copy(.92f)) {
                        val videoId = track?.streamVideoId
                        val stage = if (videoId != null && !links.downloaded && links.openDownloads != null) {
                            DownloadTracker.get(LocalContext.current).downloads.collectAsStateWithLifecycle(emptyMap()).value[videoId]?.stage
                        } else null
                        val groups = playerActionGroups(track, theme, synced, links, autoPlay)
                        MenuContent(track, liked, groups, stage, links.downloaded, reduced) { action ->
                            menu.close { onAction(action, stage) }
                        }
                    }
                }
            }
        }
        if (menu.closing) Box(Modifier.matchParentSize().pointerInput(menu) { detectTapGestures { } })
    }
}

@Composable
private fun MenuContent(
    track: Track?, liked: Boolean, groups: List<List<PlayerAction>>, stage: DownloadStage?,
    downloaded: Boolean, reduced: Boolean, choose: (PlayerAction) -> Unit,
) {
    val scroll = rememberScrollState()
    val edges = if (scroll.canScrollForward || scroll.canScrollBackward)
        Modifier.fadeEdges(scroll.canScrollBackward, scroll.canScrollForward) else Modifier
    Column(Modifier.fillMaxWidth().then(edges).verticalScroll(scroll).padding(vertical = 8.dp)) {
        if (track != null) Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            for (action in listOf(PlayerAction.Like, PlayerAction.Share)) {
                val active = action == PlayerAction.Like && liked
                CompositionLocalProvider(LocalContentColor provides if (active) SonoraTokens.Accent else Color.White.copy(.92f)) {
                    Column(Modifier.weight(1f).heightIn(min = 64.dp).semantics {
                        if (action == PlayerAction.Like) selected = liked
                    }.menuClick(reduced) { choose(action) }.padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically)) {
                        Glyph(action.symbol, Modifier.size(24.dp))
                        Text(stringResource(if (active) R.string.menu_liked else action.label),
                            fontSize = 12.sp, lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        groups.forEachIndexed { index, group ->
            if (track != null || index > 0) HorizontalDivider(Modifier.padding(horizontal = 16.dp), .8.dp, Color.White.copy(.12f))
            for (action in group) {
                val subtitle = when (action) {
                    PlayerAction.Album -> track?.album
                    PlayerAction.Artist -> track?.artist
                    else -> null
                }
                val label = if (action == PlayerAction.Download) downloadLabel(downloaded, stage) else stringResource(action.label)
                Row(Modifier.fillMaxWidth().heightIn(min = if (subtitle == null) 48.dp else 58.dp)
                    .menuClick(reduced) { choose(action) }.padding(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(action.symbol, Modifier.size(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label, fontSize = 15.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (subtitle != null) Text(subtitle, color = Color.White.copy(.65f), fontSize = 12.sp,
                            lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.menuClick(reduced: Boolean, onClick: () -> Unit): Modifier {
    val presses = remember { MutableInteractionSource() }
    val target = if (reduced) this else sonoraPressScale(presses, .97f)
    return target.clickable(presses, ripple(), role = Role.Button, onClick = onClick)
}

@Composable
private fun downloadLabel(downloaded: Boolean, stage: DownloadStage?): String = when {
    downloaded || stage == DownloadStage.Completed -> stringResource(R.string.menu_downloaded)
    stage is DownloadStage.Downloading -> stringResource(R.string.menu_downloading, stage.percent.coerceIn(0, 100))
    stage == DownloadStage.Queued -> stringResource(R.string.menu_queued)
    stage == DownloadStage.Remuxing -> stringResource(R.string.menu_preparing_download)
    else -> stringResource(R.string.menu_download)
}

internal fun sharePlayerTrack(context: Context, title: String, artist: String, track: Track?) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, trackShareText(title, artist, track))
    val chooser = Intent.createChooser(send, context.getString(R.string.menu_share))
    if (context !is Activity) chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(chooser)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.menu_share_unavailable, Toast.LENGTH_SHORT).show()
    }
}

@Composable
internal fun PlayerSongInfo(track: Track, onDismiss: () -> Unit) {
    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_song_info)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(track.title, style = MaterialTheme.typography.titleMedium)
                if (track.artist.isNotBlank()) Text(track.artist)
                if (track.album.isNotBlank()) Text(track.album)
                val details = listOfNotNull(track.year, track.genre).filter(String::isNotBlank)
                if (details.isNotEmpty()) Text(details.joinToString(" · "))
                val format = buildList {
                    if (track.durationMs > 0) add(time(track.durationMs))
                    if (track.mimeType != null || track.sampleRate > 0 || track.bitDepth != null) add(track.formatLabel())
                    track.bitrate?.takeIf { it > 0 }?.let { add("$it kbps") }
                }
                if (format.isNotEmpty()) Text(format.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.done)) } },
    )
}
