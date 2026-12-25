package com.sonora.ui.nowplaying

import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.core.audio.Equalizer
import com.sonora.core.audio.Filter
import com.sonora.core.audio.Measurement
import com.sonora.core.audio.frequencies
import com.sonora.core.audio.mean
import java.util.Locale
import kotlin.math.*

private val bandColors = listOf(
    Color(0xFF79D9FF), Color(0xFFBAA0FF), Color(0xFFFF9CC1), Color(0xFFFFAA77), Color(0xFFF2D879),
    Color(0xFF7BEBC2), Color(0xFF78ABFF), Color(0xFFE99BFF), Color(0xFFFF8286), Color(0xFFC5E779),
    Color(0xFF6EE5DD), Color(0xFF9B99FF), Color(0xFFFFAFEC), Color(0xFFFFC78B), Color(0xFF97DF85),
)
private val axisHz = intArrayOf(20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000, 20_000)
private val leftColor = Color(0xFF6DBCFF)
private val rightColor = Color(0xFFBAA6FF)
private val targetColor = Color(0xFFFFCB87)
private val predictionColor = Color(0xFF7CE7B8)
private val captionColor = Color(0xFFB8BBC5)
private val logRange = ln(1000.0)

internal fun eqGraphNumber(value: Double, decimals: Int = 2): String {
    val text = String.format(Locale.ROOT, "%." + decimals + "f", value)
    return if (text.startsWith('-') && text.toDoubleOrNull() == 0.0) text.drop(1) else text
}

/** Domain is always 20 Hz–20 kHz, even for a stream with lower Nyquist frequency. */
internal class EqPlot(
    val left: Float, val top: Float, val width: Float, val height: Float, val limit: Double,
) {
    val right = left + width
    val bottom = top + height
    fun x(hz: Double): Float = left + width * (ln(hz.coerceIn(20.0, 20_000.0) / 20.0) / logRange).toFloat()
    fun y(db: Double): Float = top + height * ((limit - db) / (2 * limit)).toFloat()
    fun hz(x: Float): Double = (20 * exp(logRange * (x - left) / width)).coerceIn(20.0, 20_000.0)
    fun db(y: Float): Double = limit * (1 - 2.0 * (y - top) / height)
    fun contains(p: Offset) = p.x in left..right && p.y in top..bottom
    fun nearest(eq: Equalizer, p: Offset, radius: Float, selected: Int): Int {
        var nearest = -1
        var distance = radius * radius
        eq.filters.forEachIndexed { index, f ->
            val d = (p - Offset(x(f.hz), y(f.db))).getDistanceSquared()
            if (d < distance || (d == distance && index == selected)) {
                nearest = index
                distance = d
            }
        }
        return nearest
    }

    fun filterAt(x: Float, y: Float, base: Filter = Filter()): Filter = base.copy(
        hz = hz(x).roundToInt().toDouble(), db = (db(y).coerceIn(-15.0, 15.0) * 10).roundToInt() / 10.0,
    )

    fun add(eq: Equalizer, p: Offset): Equalizer {
        if (eq.filters.size >= 15 || !contains(p)) return eq
        return eq.copy(filters = eq.filters + filterAt(p.x, p.y))
    }
}

/** Sample the graph only. The engine computes the preamp safety trim separately on save. */
internal class EqSpectrum(private val rate: Int) {
    private val cosines = DoubleArray(frequencies.size) { cos(2 * PI * frequencies[it] / rate) }
    val count = frequencies.indexOfFirst { it * 2 >= rate }.let { if (it < 0) frequencies.size else it }

    fun curve(filter: Filter): DoubleArray? {
        if (!filter.enabled || filter.db == 0.0 || filter.hz * 2 >= rate) return null
        val stage = filter.coefficients(rate)
        return DoubleArray(count) { stage.response(cosines[it]) }
    }

    fun sum(curves: List<DoubleArray?>): DoubleArray {
        val result = DoubleArray(count)
        for (curve in curves) if (curve != null) for (i in result.indices) result[i] += curve[i]
        return result
    }
}

private fun zone(hz: Double) = when {
    hz < 60 -> "Sub bass"
    hz < 250 -> "Mid bass"
    hz < 500 -> "Lower mid"
    hz < 2_000 -> "Upper mid"
    hz < 6_000 -> "Presence"
    hz < 10_000 -> "Treble"
    else -> "Air"
}

private fun Filter.label(rate: Int) = when {
    !enabled -> "Off"
    hz * 2 >= rate -> "Above limit"
    else -> zone(hz)
}

private class Measured(input: Measurement?, target: Measurement?) {
    private val data = input?.grid()
    val left = data?.let { DoubleArray(it.size) { i -> it[i]?.left ?: Double.NaN } }
    val right = data?.takeIf { input?.points?.first()?.right != null }?.let {
        DoubleArray(it.size) { i -> it[i]?.right ?: Double.NaN }
    }
    val targetDb = target?.grid()?.let { DoubleArray(it.size) { i -> it[i]?.mean() ?: Double.NaN } }
    fun prediction(sum: DoubleArray) = data?.let { DoubleArray(sum.size) { i -> (it[i]?.mean() ?: Double.NaN) + sum[i] } }
}

private fun DoubleArray?.peak(): Double {
    var max = 0.0
    if (this != null) for (value in this) if (value.isFinite()) max = maxOf(max, abs(value))
    return max
}

internal fun axisLimit(peak: Double) = 6.0 * ceil((peak - 1e-6) / 6.0).coerceAtLeast(2.0)

private fun plot(width: Float, height: Float, density: Float, limit: Double) = EqPlot(
    35f * density, 12f * density,
    (width - 54f * density).coerceAtLeast(1f), (height - 40f * density).coerceAtLeast(1f), limit,
)

@Composable
internal fun EqGraph(
    input: Measurement?, target: Measurement?, eq: Equalizer, rate: Int, selected: Int,
    editable: Boolean, onSelect: (Int) -> Unit, onChange: (Equalizer, Int) -> Unit,
) {
    val measured = remember(input, target) { Measured(input, target) }
    val spectrum = remember(rate) { EqSpectrum(rate) }
    val curves = ArrayList<DoubleArray?>(eq.filters.size)
    // Keep unchanged biquads intact during a drag. Combining the samples is just additions.
    for (filter in eq.filters) curves.add(remember(spectrum, filter) { spectrum.curve(filter) })
    val sum = remember(spectrum, eq.filters) { spectrum.sum(curves) }
    val predicted = remember(sum, measured) { measured.prediction(sum) }
    val limit = remember(sum, measured) {
        var peak = maxOf(sum.peak(), predicted.peak(), measured.left.peak(), measured.right.peak(), measured.targetDb.peak())
        eq.filters.forEachIndexed { i, f -> peak = maxOf(peak, abs(f.db), curves[i].peak()) }
        axisLimit(peak)
    }
    val active = eq.filters.getOrNull(selected)
    val readout = remember(active) {
        if (active == null) "20 Hz – 20 kHz" else "${active.hz.roundToInt()} Hz · ${eqGraphNumber(active.db, 1)} dB · Q ${eqGraphNumber(active.q)}"
    }
    val cardShape = RoundedCornerShape(20.dp)
    val glass = remember { Brush.linearGradient(listOf(Color(0xFF20222C), Color(0xFF101117), Color(0xFF161721))) }
    Column(
        Modifier.fillMaxWidth().background(glass, cardShape).border(1.dp, Color.White.copy(.11f), cardShape)
            .padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(active?.label(rate) ?: "Response", Modifier.weight(1f),
                color = if (active == null) captionColor else bandColors[selected], fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Text(readout, Modifier.widthIn(max = 182.dp), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        val density = LocalDensity.current.density
        val pen = remember(density) { GraphPen(density) }
        val latest by rememberUpdatedState(eq)
        val currentLimit by rememberUpdatedState(limit)
        val currentSelection by rememberUpdatedState(selected)
        val select by rememberUpdatedState(onSelect)
        val change by rememberUpdatedState(onChange)
        Spacer(
            Modifier.fillMaxWidth().height(206.dp).testTag("eq-plot")
                .semantics { contentDescription = "Filter gain in dB, 20 Hz to 20 kHz. " + readout }
                .pointerInput(editable, rate, density) {
                    // Scope dragging to the original node. Empty chart space still scrolls the sheet.
                    awaitEachGesture {
                        val down = awaitFirstDown(pass = PointerEventPass.Initial)
                        val axes = plot(size.width.toFloat(), size.height.toFloat(), density, currentLimit)
                        val index = axes.nearest(latest, down.position, 18.dp.toPx(), currentSelection)
                        val base = latest.filters.getOrNull(index) ?: return@awaitEachGesture
                        down.consume()
                        select(index)
                        if (!editable) return@awaitEachGesture
                        var moving = false
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!pointer.pressed || pointer.isConsumed || event.changes.size != 1) break
                            val delta = pointer.position - down.position
                            pointer.consume()
                            if (!moving && delta.getDistance() < viewConfiguration.touchSlop) continue
                            moving = true
                            // Use the down-time scale; automatic range changes cannot feed back into dragging.
                            val next = axes.filterAt(axes.x(base.hz) + delta.x, axes.y(base.db) + delta.y, base)
                            val value = latest
                            if (index !in value.filters.indices) break
                            if (next == value.filters[index]) continue
                            val filters = value.filters.toMutableList().also { it[index] = next }
                            change(value.copy(filters = filters), index)
                        }
                    }
                }
                .pointerInput(editable, rate, density) {
                    if (editable) detectTapGestures(onDoubleTap = { position ->
                        val axes = plot(size.width.toFloat(), size.height.toFloat(), density, currentLimit)
                        val value = latest
                        if (axes.nearest(value, position, 18.dp.toPx(), currentSelection) < 0) {
                            val next = axes.add(value, position)
                            if (next !== value) change(next, next.filters.lastIndex)
                        }
                    })
                }
                .drawWithCache {
                    val axes = plot(size.width, size.height, density, limit)
                    pen.update(axes, curves, measured, predicted, sum)
                    val unavailable = if (rate < 40_000) axes.x(rate / 2.0) else axes.right
                    onDrawBehind {
                        for (i in pen.ticks.indices) {
                            val tick = pen.ticks[i]
                            drawLine(Color.White.copy(.075f), Offset(tick.x, axes.top), Offset(tick.x, axes.bottom), pen.thin)
                            if (tick.visible) drawContext.canvas.nativeCanvas.drawText(tick.text, tick.x, axes.bottom + pen.caption, pen.hzPaint)
                        }
                        for (i in pen.levels.indices) {
                            val y = axes.top + axes.height * i / 4f
                            val levelColor = if (i == 2) Color.White.copy(.3f) else Color.White.copy(.1f)
                            drawLine(levelColor, Offset(axes.left, y), Offset(axes.right, y), pen.thin)
                            drawContext.canvas.nativeCanvas.drawText(pen.levels[i], axes.left - pen.gap, y + pen.baseline, pen.dbPaint)
                        }
                        if (unavailable < axes.right) drawRect(Color.White.copy(.05f), Offset(unavailable, axes.top), Size(axes.right - unavailable, axes.height))
                        for (i in curves.indices) {
                            if (curves[i] == null) continue
                            drawPath(pen.shades[i], bandColors[i].copy(if (i == selected) .23f else .095f))
                        }
                        if (measured.left != null) drawPath(pen.left, leftColor, style = pen.overlay)
                        if (measured.right != null) drawPath(pen.right, rightColor, style = pen.overlay)
                        if (measured.targetDb != null) drawPath(pen.target, targetColor, style = pen.dashed)
                        if (predicted != null) drawPath(pen.prediction, predictionColor, style = pen.dashed)
                        drawPath(pen.response, Color.White, style = pen.combined)
                        // Draw the active node last, including when several filters share a center.
                        for (i in 0..eq.filters.size) {
                            val index = if (i == eq.filters.size) selected else i
                            if (i == selected || index !in eq.filters.indices) continue
                            val f = eq.filters[index]
                            val point = Offset(axes.x(f.hz), axes.y(f.db))
                            val color = bandColors[index]
                            val enabled = f.enabled && f.hz * 2 < rate
                            val r = if (index == selected) pen.activeRadius else pen.radius
                            if (index == selected) {
                                drawCircle(color.copy(.10f), r * 2.5f, point)
                                drawCircle(color.copy(.20f), r * 1.7f, point)
                            }
                            drawCircle(if (index == selected) Color.White else Color(0xFF15161E), r + pen.rim, point)
                            drawCircle(if (enabled) color else Color(0xFF676974), r, point)
                            drawCircle(Color(0xFF15161E), if (enabled) r * .34f else r * .70f, point)
                        }
                    }
                },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Key(Color.White, "EQ · dB")
            if (measured.left != null) Key(leftColor, if (measured.right == null) "Measured" else "Left")
            if (measured.right != null) Key(rightColor, "Right")
            if (measured.targetDb != null) Key(targetColor, "Target")
            if (predicted != null) Key(predictionColor, "After EQ")
        }
        if (editable) {
            val hint = when (eq.filters.size) {
                0 -> "Double-tap the graph to add a band"
                15 -> "Drag to tune · 15 bands max"
                else -> "Drag to tune · Double-tap an empty spot to add"
            }
            Text(hint, Modifier.padding(horizontal = 14.dp), color = captionColor, fontSize = 11.sp)
        }
    }
    if (eq.filters.isNotEmpty()) {
        val list = rememberLazyListState()
        LaunchedEffect(selected, eq.filters.size) {
            if (selected in eq.filters.indices && list.layoutInfo.visibleItemsInfo.none {
                it.index == selected && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset
            }) list.scrollToItem(selected)
        }
        LazyRow(Modifier.fillMaxWidth(), state = list, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(eq.filters.size) { i ->
                val f = eq.filters[i]
                val accent = bandColors[i]
                val chosen = i == selected
                val available = f.enabled && f.hz * 2 < rate
                Row(
                    Modifier.clip(CircleShape).background(accent.copy(if (chosen) .18f else .055f))
                        .border(1.dp, if (chosen) accent else Color.White.copy(.13f), CircleShape)
                        .selectable(chosen, role = Role.RadioButton, onClick = { onSelect(i) })
                        .semantics { contentDescription = "Band " + (i + 1) + ", " + f.label(rate) }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(8.dp).background(if (available) accent else Color.Gray, CircleShape))
                    Text(f.hz.roundToInt().toString() + " Hz", color = if (chosen) Color.White else captionColor, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun Key(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(9.dp, 3.dp).background(color, CircleShape))
        Text(label, color = captionColor, fontSize = 11.sp)
    }
}

/** A chart owns its pen until disposal. Rewind the existing paths instead of allocating on drag. */
private class GraphPen(density: Float) {
    val thin = density * .8f
    val rim = density * 1.5f
    val radius = density * 5.4f
    val activeRadius = density * 7f
    val caption = density * 17f
    val gap = density * 8f
    val baseline = density * 3.5f
    val hzPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFBABFCC.toInt()
        textSize = density * 10f
        textAlign = Paint.Align.CENTER
    }
    val dbPaint = Paint(hzPaint).apply { textAlign = Paint.Align.RIGHT }
    val combined = Stroke(density * 2.1f)
    val overlay = Stroke(density * 1.2f)
    val dashed = Stroke(density * 1.3f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(density * 4f, density * 3f)))
    val response = Path()
    val shades = Array(15) { Path() }
    val left = Path()
    val right = Path()
    val target = Path()
    val prediction = Path()
    class Tick(val hz: Int, val text: String, val half: Float, var x: Float = 0f, var visible: Boolean = true)
    val ticks = axisHz.map { hz ->
        val label = if (hz >= 1000) (hz / 1000).toString() + "k" else hz.toString()
        Tick(hz, label, hzPaint.measureText(label) * .5f)
    }
    val levels = Array(5) { "" }
    private var lastLimit = 0.0

    fun update(axes: EqPlot, curves: List<DoubleArray?>, data: Measured, after: DoubleArray?, sum: DoubleArray) {
        if (lastLimit != axes.limit) {
            lastLimit = axes.limit
            for (i in levels.indices) {
                val db = ((2 - i) * axes.limit / 2).roundToInt()
                levels[i] = if (db > 0) "+" + db else db.toString()
            }
        }
        val finalStart = axes.right - ticks.last().half
        var edge = Float.NEGATIVE_INFINITY
        for (tick in ticks) {
            tick.x = axes.x(tick.hz.toDouble())
            val room = tick.x - tick.half > edge + gap / 2
            tick.visible = room && (tick === ticks.last() || tick.x + tick.half < finalStart - gap / 2)
            if (tick.visible) edge = tick.x + tick.half
        }
        fun Path.trace(points: DoubleArray?, fill: Boolean = false) {
            rewind()
            if (points == null) return
            val center = axes.y(0.0)
            var open = false
            var last = axes.left
            for (i in points.indices) {
                val db = points[i]
                if (!db.isFinite()) {
                    if (open && fill) { lineTo(last, center); close() }
                    open = false
                    continue
                }
                val x = axes.left + axes.width * i / frequencies.lastIndex
                val y = axes.y(db)
                if (!open) {
                    moveTo(x, if (fill) center else y)
                    open = true
                }
                lineTo(x, y)
                last = x
            }
            if (open && fill) { lineTo(last, center); close() }
        }
        response.trace(sum)
        for (i in curves.indices) shades[i].trace(curves[i], fill = true)
        left.trace(data.left)
        right.trace(data.right)
        target.trace(data.targetDb)
        prediction.trace(after)
    }
}
