package com.sonora.ui.nowplaying

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import com.sonora.data.LyricLine

@Composable
internal fun SyncedLine(
    line: LyricLine, next: Long?, reading: String?, synced: Boolean, active: Boolean,
    browsing: Boolean, blur: List<RenderEffect?>, position: () -> Long, lag: () -> Float, seek: () -> Unit,
) {
    val focus by animateFloatAsState(if (!synced || active) 1f else 0f, tween(220), label="line focus")
    val softness by animateFloatAsState(if (blur.size > 1 && synced && !active && !browsing) 1f else 0f, tween(240), label="lyric blur")
    // Keep one bold layout for both states. Only the layer scales, so the words never rewrap.
    Column(Modifier.fillMaxWidth().clickable(enabled=synced, onClick=seek).wrapContentWidth(androidx.compose.ui.Alignment.Start).graphicsLayer {
        translationY = lag()
        transformOrigin = TransformOrigin(0f, .5f)
        scaleX = .925f + .075f * focus
        scaleY = scaleX
        alpha = .82f + .18f * focus - .4f * softness
        renderEffect = blur[(softness * blur.lastIndex + .5f).toInt()]
    }.padding(vertical=6.dp)) {
        if (line.text.isNotBlank()) {
            val style = MaterialTheme.typography.headlineMedium
            val glow = if (active && blur.size > 1) Shadow(Color.White.copy(alpha=.42f), blurRadius=14f) else null
            var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
            val sweep = if (active && line.marks.isNotEmpty()) {
                val target = line.sungOffset(position())
                val shown by animateFloatAsState(target, tween(95), label="sung text")
                Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
                    drawContent()
                    val result = layout ?: return@drawWithContent
                    val offset = shown.coerceIn(0f, line.text.length.toFloat())
                    if (offset >= line.text.length) return@drawWithContent
                    val index = offset.toInt()
                    val row = result.getLineForOffset(index)
                    val box = result.getBoundingBox(index)
                    val rtl = result.getBidiRunDirection(index) == ResolvedTextDirection.Rtl
                    val advance = (offset - index) * box.width
                    val edge = if (rtl) box.right - advance else box.left + advance
                    val top = result.getLineTop(row)
                    val bottom = result.getLineBottom(row)
                    val dim = Color.Black.copy(alpha=.57f)
                    drawRect(dim, Offset(if (rtl) 0f else edge, top), Size(if (rtl) edge else size.width-edge, bottom-top), blendMode=BlendMode.DstOut)
                    drawRect(dim, Offset(0f, bottom), Size(size.width, (size.height-bottom).coerceAtLeast(0f)), blendMode=BlendMode.DstOut)
                }
            } else Modifier
            Text(line.text, sweep, style=style.copy(shadow=glow), color=Color.White, onTextLayout={ layout = it })
            Crossfade(reading, animationSpec = tween(160), label = "reading mode") { text ->
                if (text != null) Text(text, style=MaterialTheme.typography.titleMedium, color=Color.White.copy(alpha=.76f))
            }
        }
        if (active && next != null) {
            val end = line.marks.lastOrNull()?.takeIf { it.offset == line.text.length }?.timeMs
                ?: if (line.text.isBlank()) line.timeMs else line.timeMs + 6000L
            if (next > end && next-end >= 4000L && position() >= end) {
                Interlude(((position()-end).toFloat()/(next-end)).coerceIn(0f,1f), Color.White)
            }
        }
    }
}
