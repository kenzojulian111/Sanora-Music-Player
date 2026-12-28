package com.sonora.ui.nowplaying

import android.content.Context
import android.graphics.*
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import com.sonora.data.Track
import com.sonora.ui.ArtworkLoader
import com.sonora.ui.coverKey
import com.sonora.ui.nowplaying.LyricCardLayout as Grid
import com.sonora.ui.replay.ReplayIdentity
import com.sonora.ui.replay.appLogoBitmap
import com.sonora.ui.replay.loadAvatar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private const val RADIUS = 84f
private const val SAMPLE_W = 144
private const val SAMPLE_H = 256
private const val INK = 0xFF100E17.toInt()
private const val GOLD = 0xFFF5CFA0.toInt()
private const val WHITE_86 = 0xDBFFFFFF.toInt()
private const val HAIRLINE = 0x29FFFFFF
private const val BRAND = "SONORA"
private val clamp = Shader.TileMode.CLAMP

/** Preview and both exports use this exact software bitmap, independent of screen size or display density. */
internal suspend fun renderLyricCard(
    context: Context, track: Track?, thumbnail: Bitmap?, title: String, artist: String,
    lines: List<String>, identity: ReplayIdentity?, onBackdrop: (Bitmap) -> Unit = {},
): Bitmap = withContext(Dispatchers.Default) {
    require(lines.size in 1..MAX_LYRIC_SELECTION && lines.none(String::isBlank))
    val app = context.applicationContext
    val user = lyricCardIdentity(identity, show = true)
    val avatar = async { user?.loadAvatar(app) }
    val cover = loadLyricCover(app, track, thumbnail)
    val text = lines.joinToString("\n")
    fun measure(size: Int) = paragraph(text, label(size, bold = true).apply {
        letterSpacing = -.022f
        setShadowLayer(5f, 0f, 2f, 0x24000000)
    }, Grid.CONTENT_WIDTH, spacing = 1.12f)
    val size = Grid.textSize(lines.size) { measure(it).height }
    val verse = measure(size)
    check(verse.height <= Grid.TEXT_HEIGHT)
    val top = (Grid.HEIGHT - Grid.panelHeight(verse.height)) / 2f
    val panel = RectF(Grid.LEFT.toFloat(), top, Grid.RIGHT.toFloat(), Grid.HEIGHT - top)
    val background = cardBackdrop(cover, panel.top)
    withContext(Dispatchers.Main.immediate) { onBackdrop(background.base) }
    val photo = avatar.await()
    currentCoroutineContext().ensureActive()
    val output = createBitmap(Grid.WIDTH, Grid.HEIGHT, Bitmap.Config.ARGB_8888)
    with(Canvas(output)) {
        glass(background, panel)
        header(cover, title, artist, panel.top + Grid.INSET)
        val rule = panel.bottom - Grid.INSET - Grid.LOGO - Grid.RULE_TO_FOOTER
        val verseTop = panel.top + Grid.INSET + Grid.COVER + Grid.HEADER_TO_TEXT
        withSave {
            translate(Grid.CONTENT_LEFT.toFloat(), verseTop + (rule - Grid.TEXT_TO_RULE - verseTop - verse.height) / 2f)
            verse.draw(this)
        }
        footer(appLogoBitmap(app, 128), user, photo, rule)
    }
    output
}

private suspend fun loadLyricCover(context: Context, track: Track?, thumbnail: Bitmap?): Bitmap? {
    return try {
        val image = thumbnail?.takeUnless { it.isRecycled } ?: track?.let { song ->
            withContext(Dispatchers.IO) {
                val key = song.coverKey()
                ArtworkLoader.cached(key, 256) ?: withTimeoutOrNull(3500) {
                    ArtworkLoader.load(context.contentResolver, context, song, key, 512)
                } ?: ArtworkLoader.cached(key, 128)
            }
        } ?: return null
        when {
            image.isRecycled -> null
            image.config == Bitmap.Config.HARDWARE -> image.copy(Bitmap.Config.ARGB_8888, false)
            else -> image
        }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }
    catch (_: OutOfMemoryError) { null }
}

private fun brush(color: Int = Color.WHITE) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
    this.color = color
}

private fun label(size: Int, bold: Boolean, color: Int = Color.WHITE) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
    textSize = size.toFloat()
    this.color = color
    typeface = Typeface.create(if (bold) "sans-serif" else "sans-serif-medium", if (bold) Typeface.BOLD else Typeface.NORMAL)
}

private fun paragraph(value: String, paint: TextPaint, width: Int, lines: Int? = null, spacing: Float = 1f): StaticLayout =
    StaticLayout.Builder.obtain(value, 0, value.length, paint, width).apply {
        setAlignment(Layout.Alignment.ALIGN_NORMAL)
        setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
        setLineSpacing(0f, spacing)
        if (Build.VERSION.SDK_INT >= 28) setUseLineSpacingFromFallbacks(true)
        if (lines != null) setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END)
    }.build()

private fun Bitmap.crop(rect: RectF, zoom: Float = 1f): BitmapShader {
    val factor = maxOf(rect.width() / width, rect.height() / height) * zoom
    val transform = Matrix().apply {
        setScale(factor, factor)
        postTranslate(rect.centerX() - width * factor / 2f, rect.centerY() - height * factor / 2f)
    }
    return BitmapShader(this, clamp, clamp).apply { setLocalMatrix(transform) }
}

private class Background(val base: Bitmap, val lens: Bitmap, val light: LyricCardLight)

private fun cardBackdrop(cover: Bitmap?, panelTop: Float): Background {
    val base = createBitmap(SAMPLE_W, SAMPLE_H)
    val bounds = RectF(0f, 0f, SAMPLE_W.toFloat(), SAMPLE_H.toFloat())
    val canvas = Canvas(base)
    canvas.drawColor(INK)
    val paint = brush()
    if (cover != null) {
        paint.shader = cover.crop(bounds, zoom = 1.3f)
        val matrix = ColorMatrix().apply {
            setSaturation(1.25f)
            for (i in 0..2) array[i * 5 + 4] = 12f
        }
        paint.colorFilter = ColorMatrixColorFilter(matrix)
    } else {
        paint.shader = RadialGradient(10f, 22f, 232f,
            intArrayOf(0xFFBD936B.toInt(), 0xFF61434B.toInt(), INK), null, clamp)
    }
    canvas.drawRect(bounds, paint)
    val pixels = IntArray(SAMPLE_W * SAMPLE_H)
    base.getPixels(pixels, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H)
    repeat(3) { boxBlur(pixels, SAMPLE_W, SAMPLE_H, 6) }
    base.setPixels(pixels, 0, SAMPLE_W, 0, 0, SAMPLE_W, SAMPLE_H)
    // Extra diffusion for the glass uses the very same scene coordinates as the outer wash.
    repeat(2) { boxBlur(pixels, SAMPLE_W, SAMPLE_H, 9) }
    for (index in pixels.indices) {
        val c = pixels[index]
        val r = (Color.red(c) + 9).coerceAtMost(255)
        val g = (Color.green(c) + 9).coerceAtMost(255)
        val b = (Color.blue(c) + 9).coerceAtMost(255)
        pixels[index] = Color.rgb(r, g, b)
    }
    val lens = Bitmap.createBitmap(pixels, SAMPLE_W, SAMPLE_H, Bitmap.Config.ARGB_8888)
    val light = LyricCardLight.fromPanel(pixels, SAMPLE_W, SAMPLE_H, panelTop)
    val scrim = Color.argb((light.scrim * 255).roundToInt(), 0, 0, 0)
    canvas.drawColor(scrim)
    return Background(base, lens, light)
}

private fun Canvas.glass(background: Background, panel: RectF) {
    val full = Rect(0, 0, width, height)
    val paint = brush()
    drawBitmap(background.base, null, full, paint)
    val light = background.light
    drawRoundRect(panel, RADIUS, RADIUS, brush(INK).apply { setShadowLayer(64f, 0f, 28f, 0x54000000) })
    withSave {
        clipPath(Path().apply { addRoundRect(panel, RADIUS, RADIUS, Path.Direction.CW) })
        drawBitmap(background.lens, null, full, paint)
        drawColor(Color.argb((light.scrim * 255).roundToInt(), 0, 0, 0))
        fun tint(alpha: Float) = Color.argb((255 * alpha).roundToInt(), 16, 14, 23)
        paint.shader = LinearGradient(0f, panel.top, 0f, panel.bottom, tint(light.topTint), tint(light.bottomTint), clamp)
        drawRect(panel, paint)
        paint.shader = LinearGradient(panel.left, panel.top, panel.right, panel.centerY(),
            Color.argb((255 * light.sheen).roundToInt(), 255, 255, 255), Color.TRANSPARENT, clamp)
        drawRect(panel, paint)
    }
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 2f
    paint.shader = LinearGradient(panel.left, panel.top, panel.right, panel.bottom,
        intArrayOf(0xBCFFFFFF.toInt(), 0x859CD8FF.toInt(), Color.TRANSPARENT, 0x78F5CFA0, 0x9CE8B4EC.toInt(), 0xAAFFFFFF.toInt()),
        floatArrayOf(0f, .19f, .43f, .68f, .86f, 1f), clamp)
    drawRoundRect(panel, RADIUS, RADIUS, paint)
    paint.shader = null
    paint.color = HAIRLINE
    paint.strokeWidth = 1f
    drawRoundRect(RectF(panel).apply { inset(4f, 4f) }, RADIUS - 4, RADIUS - 4, paint)
}

private fun Canvas.header(cover: Bitmap?, title: String, artist: String, top: Float) {
    val x = Grid.CONTENT_LEFT.toFloat()
    val rect = RectF(x, top, x + Grid.COVER, top + Grid.COVER)
    val paint = brush().apply {
        shader = cover?.crop(rect) ?: LinearGradient(x, top, rect.right, rect.bottom, GOLD, INK, clamp)
    }
    drawRoundRect(rect, 36f, 36f, paint)
    paint.shader = null
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 2f
    paint.color = 0x50FFFFFF
    drawRoundRect(rect, 36f, 36f, paint)
    if (cover == null) {
        for (r in 1..4) drawCircle(rect.centerX(), rect.centerY(), r * 14f, paint)
    }
    val width = Grid.CONTENT_WIDTH - Grid.COVER - 36
    val heading = paragraph(title.replace('\n', ' '), label(44, bold = true), width, lines = 2)
    val byline = artist.takeIf(String::isNotBlank)?.let {
        paragraph(it.replace('\n', ' '), label(34, bold = false, color = WHITE_86), width, lines = 1)
    }
    withSave {
        val height = heading.height + if (byline != null) byline.height + 4 else 0
        translate(rect.right + 36f, rect.centerY() - height / 2f)
        heading.draw(this)
        if (byline != null) {
            translate(0f, heading.height + 4f)
            byline.draw(this)
        }
    }
}

private fun Canvas.footer(logo: Bitmap?, user: ReplayIdentity?, avatar: Bitmap?, rule: Float) {
    val x = Grid.CONTENT_LEFT.toFloat()
    val right = Grid.CONTENT_RIGHT.toFloat()
    val y = rule + Grid.RULE_TO_FOOTER + Grid.LOGO / 2f
    drawRect(x, rule, right, rule + 1.5f, brush(0x1AFFFFFF))
    val brand = label(38, bold = true).apply { letterSpacing = .085f }
    var brandX = x
    if (logo != null) {
        val top = y - Grid.LOGO / 2f
        drawBitmap(logo, null, RectF(x, top, x + Grid.LOGO, top + Grid.LOGO), brush())
        brandX += Grid.LOGO + 16f
    }
    drawText(BRAND, brandX, y - (brand.ascent() + brand.descent()) / 2, brand)
    if (user == null) return
    val width = Grid.nameWidth(brandX + brand.measureText(BRAND))
    if (width <= 0f) return
    val text = label(35, bold = false, color = WHITE_86).apply { textAlign = Paint.Align.RIGHT }
    val name = TextUtils.ellipsize(user.name, text, width, TextUtils.TruncateAt.END).toString()
    drawText(name, right, y - (text.ascent() + text.descent()) / 2, text)
    val radius = Grid.AVATAR / 2f
    val cx = right - text.measureText(name) - Grid.LABEL_GAP - radius
    val image = avatar?.takeUnless { it.isRecycled || it.config == Bitmap.Config.HARDWARE }
    val paint = brush(INK)
    if (image != null) paint.shader = image.crop(RectF(cx - radius, y - radius, cx + radius, y + radius))
    drawCircle(cx, y, radius, paint)
    if (image == null) {
        val initial = label(31, bold = true, color = GOLD).apply { textAlign = Paint.Align.CENTER }
        drawText(user.initial, cx, y - (initial.ascent() + initial.descent()) / 2, initial)
    }
    paint.shader = null
    paint.color = HAIRLINE
    paint.style = Paint.Style.STROKE
    paint.strokeWidth = 2f
    drawCircle(cx, y, radius, paint)
}
