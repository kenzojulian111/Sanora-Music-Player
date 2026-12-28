package com.sonora.ui.nowplaying

import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.R
import com.sonora.data.LyricLine
import com.sonora.data.Track
import com.sonora.ui.Glyph
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import com.sonora.ui.components.backdrop.backdrops.layerBackdrop
import com.sonora.ui.glass.*
import com.sonora.ui.replay.ReplayIdentity
import com.sonora.ui.replay.rememberReplaySavePicker
import com.sonora.ui.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun LyricCardPreview(
    selection: LyricSelectionState, lines: List<LyricLine>, track: Track?,
    thumbnail: Bitmap?, title: String, artist: String, identity: ReplayIdentity?,
) {
    val reduced = rememberReduceMotionEnabled()
    AnimatedVisibility(
        visible = selection.preview,
        enter = if (reduced) EnterTransition.None else fadeIn(tween(220, easing = SonoraMotion.FluidDecelerate)) +
            scaleIn(SonoraMotion.GlassGlide, initialScale = .96f),
        exit = if (reduced) ExitTransition.None else fadeOut(tween(150, easing = SonoraMotion.QuickExit)),
    ) {
        val quote = selection.selectedText(lines)
        val profile = remember(identity) { lyricCardIdentity(identity, show = true) }
        CardPreviewContent(track, thumbnail, title, artist, quote, profile) { selection.preview = false }
    }
}

private enum class ExportAction { Save, Share }

@Composable
private fun CardPreviewContent(
    track: Track?, thumbnail: Bitmap?, title: String, artist: String, quote: List<String>,
    profile: ReplayIdentity?, onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showUsername by rememberSaveable { mutableStateOf(true) }
    val visibleProfile = profile.takeIf { showUsername }
    var action by remember { mutableStateOf<ExportAction?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var background by remember { mutableStateOf<Bitmap?>(null) }
    // Replace the entire state so opting out immediately invalidates the previous export.
    var image by remember(track, thumbnail, title, artist, quote, visibleProfile, retry) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(track, thumbnail, title, artist, quote, visibleProfile, retry) { mutableStateOf(false) }
    LaunchedEffect(track, thumbnail, title, artist, quote, visibleProfile, retry) {
        try {
            image = renderLyricCard(context, track, thumbnail, title, artist, quote, visibleProfile) { background = it }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    fun result(message: Int) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        action = null
    }
    val pickFile = rememberReplaySavePicker(
        onSaved = { result(R.string.lyric_file_saved) },
        onFailure = { result(R.string.lyric_export_failed) },
        onCancelled = { action = null },
    )
    fun export(request: ExportAction) {
        val bitmap = image ?: return
        if (action != null) return
        action = request
        scope.launch {
            val name = lyricCardFilename(title)
            try {
                if (request == ExportAction.Share) {
                    shareLyricCard(context, bitmap, name, context.getString(R.string.lyric_share))
                    action = null
                } else if (Build.VERSION.SDK_INT >= 29) {
                    saveLyricCard(context, bitmap, name)
                    result(R.string.lyric_saved)
                } else pickFile(name, bitmap)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { result(R.string.lyric_export_failed) }
        }
    }
    val heading = stringResource(R.string.lyric_preview)
    val capture = rememberGlassCapture()
    Box(Modifier.fillMaxSize().background(Color.Black).semantics { paneTitle = heading; isTraversalGroup = true }
        .pointerInput(Unit) { detectTapGestures { } }) {
        Box(Modifier.matchParentSize().then(if (capture != null) Modifier.layerBackdrop(capture) else Modifier)) {
            background?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            Spacer(Modifier.matchParentSize().background(Color.Black.copy(.46f)))
        }
        CompositionLocalProvider(LocalSonoraBackdropLayer provides capture, LocalContentColor provides Color.White) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.widthIn(max = 540.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
                        SymbolButton(Symbol.Back, stringResource(R.string.lyric_back), onBack)
                    }
                    Text(heading, Modifier.weight(1f).padding(horizontal = 12.dp), style = MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val poster = image
                    when {
                        poster != null -> Image(poster.asImageBitmap(), quote.joinToString("\n"),
                            Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(stringResource(R.string.lyric_failed))
                            TextButton({ retry++ }) { Text(stringResource(R.string.lyric_retry)) }
                        }
                        else -> CircularProgressIndicator(Modifier.size(28.dp), color = SonoraTokens.Accent)
                    }
                }
                if (profile != null) SonoraLiquidGlassSurface(tier = LiquidGlassTier.LENS) {
                    Row(Modifier.toggleable(showUsername, enabled = action == null, role = Role.Switch) { showUsername = it }
                        .padding(horizontal = 16.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.lyric_show_username), style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.width(12.dp))
                        Switch(showUsername, onCheckedChange = null, enabled = action == null)
                    }
                }
                Row(Modifier.widthIn(max = 540.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (item in ExportAction.entries) {
                        val save = item == ExportAction.Save
                        val presses = remember { MutableInteractionSource() }
                        val enabled = image != null && action == null
                        SonoraLiquidGlassSurface(Modifier.weight(1f).height(52.dp).sonoraPressScale(presses)) {
                            Row(Modifier.fillMaxSize().clickable(presses, ripple(), enabled = enabled, role = Role.Button) { export(item) },
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                CompositionLocalProvider(LocalContentColor provides if (enabled || action == item) SonoraTokens.Accent else Color.White.copy(.48f)) {
                                    if (action == item) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                    else Glyph(if (save) Symbol.Download else Symbol.Share, Modifier.size(19.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(if (save) R.string.lyric_download else R.string.lyric_share),
                                        style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
