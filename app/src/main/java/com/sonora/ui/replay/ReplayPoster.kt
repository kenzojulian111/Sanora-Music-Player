package com.sonora.ui.replay

import android.content.Context
import android.graphics.*
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import com.sonora.R
import com.sonora.data.Track
import com.sonora.data.history.*
import java.util.Locale
import kotlin.math.sin

internal enum class Poster(val title: String) {
    Board("The Leaderboard"), Collage("The Collage"), Vibe("The Vibe Profile"), Artist("Top Artist"), Number("Listening Profile")
}
internal fun Long.minutes() = "%,d".format(Locale.US, this / 60000)
internal fun ReplaySummary.covers(): List<ReplayRank> {
    val featured = listOfNotNull(artists.firstOrNull(), songs.firstOrNull(), albums.firstOrNull(), songs.getOrNull(1))
    val ranked = (featured + songs + albums + artists).distinctBy { it.track?.id }
    return (ranked.distinctBy { it.track?.artworkUri ?: it.track?.id } + ranked)
        .distinctBy { it.track?.id }.take(4)
}
// A song, album and artist can share a representative track but have different covers.
internal typealias Covers = Map<List<Track>, Bitmap?>
internal suspend fun ReplaySummary.loadArt(context: Context, highlights: List<ReplayRank> = emptyList()): Covers {
    val large = (covers() + listOfNotNull(songs.firstOrNull(), artists.firstOrNull())).map { it.artworkCandidates }.toSet()
    val ranks = (covers() + artists + songs + genres.take(1) + albums.take(1) + highlights)
        .filter { it.artworkCandidates.isNotEmpty() }.distinctBy { it.artworkCandidates }
    return ranks.associate { rank ->
        val image = rank.loadCover(context, if (rank.artworkCandidates in large) 720 else if (rank in highlights) 420 else 144)
        rank.artworkCandidates to if (image?.config == Bitmap.Config.HARDWARE) image.copy(Bitmap.Config.ARGB_8888, false) else image
    }
}

internal const val INK = 0xff0d0d12.toInt()

/** The real app icon (AndroidManifest `android:icon`), never a drawn placeholder. */
internal val REPLAY_LOGO_RES = R.drawable.sonora_mark

/** Render the adaptive app icon to a rounded bitmap for canvas/PNG export. */
internal fun appLogoBitmap(context: Context, sizePx: Int): Bitmap? = try {
    val drawable = ContextCompat.getDrawable(context, REPLAY_LOGO_RES) ?: return null
    val bitmap = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val path = Path().apply {
        addRoundRect(RectF(0f, 0f, sizePx.toFloat(), sizePx.toFloat()), sizePx * .24f, sizePx * .24f, Path.Direction.CW)
    }
    canvas.clipPath(path)
    drawable.setBounds(0, 0, sizePx, sizePx)
    drawable.draw(canvas)
    bitmap
} catch (_: Exception) {
    null
}

/** Word-wrap into at most 2 lines using a caller-supplied measure predicate (unit-testable). */
internal fun wrapTwoLines(text: String, fits: (String) -> Boolean): List<String> {
    if (fits(text)) return listOf(text)
    val words = text.split(" ").filter { it.isNotEmpty() }
    if (words.size < 2) return listOf(text)
    var first = words[0]
    var index = 1
    while (index < words.size) {
        val candidate = "$first ${words[index]}"
        if (fits(candidate)) { first = candidate; index++ } else break
    }
    if (index >= words.size) return listOf(first)
    return listOf(first, words.drop(index).joinToString(" "))
}
internal fun Canvas.aura(theme: ReplayThemeSpec) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    val colors = theme.palette
    p.shader = RadialGradient(490f, 465f, 770f, colors[0], INK, Shader.TileMode.CLAMP)
    drawRect(0f, 0f, 1080f, 1360f, p)
    val wave = Path()
    val phase = theme.waveSeed.mod(628) / 100f
    for (i in 0..5) {
        val y = 160f + i * 120f
        val bend = 480f * sin(phase + i * .62f) * theme.waveDirection
        wave.reset()
        wave.moveTo(-120f, y)
        wave.cubicTo(360f, y + bend, 680f, y - bend, 1200f, y - 90)
        wave.lineTo(1200f, y + 180)
        wave.cubicTo(660f, y - bend + 330, 390f, y + bend + 60, -120f, y + 220)
        wave.close()
        p.shader = LinearGradient(0f, y - 120, 210f, y + 200, intArrayOf(INK, colors[i%4], Color.WHITE,
            colors[(i+1)%4], INK), floatArrayOf(0f,.39f,.44f,.53f,1f), Shader.TileMode.MIRROR)
        drawPath(wave, p)
    }
    p.shader = LinearGradient(0f, 520f, 0f, 1040f, Color.TRANSPARENT, INK, Shader.TileMode.CLAMP)
    drawRect(0f, 520f, 1080f, 1400f, p)
}

/** Fixed design coordinates keep preview, file and collector slide aligned. */
internal data class RankLine(val name: String, val baseline: Int) {
    val size = 40
    val width = 384
}
internal fun rankLine(index: Int, name: String) = RankLine(name, 1090 + index * 78)

internal class ReplayPoster(val s: ReplaySummary, val theme: ReplayThemeSpec, val spot: Spotlight, val art: Covers, appContext: Context,
                            identity: ReplayIdentity? = null, showName: Boolean = true, private val avatar: Bitmap? = null) {
    private val logo: Bitmap? by lazy { appLogoBitmap(appContext, 112) }
    private val colors = theme.palette
    private val artist = s.artists.firstOrNull()
    private val footer = replayFooter(ReplayYear(theme.year).signature, identity, showName)
    fun drawFooter(canvas: Canvas, y: Float) = canvas.drawReplayFooter(footer, logo, avatar, y, accent = colors[2])
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private fun Canvas.line(value: String?, x: Int, y: Int, size: Int, width: Int, tint: Int = Color.WHITE, center: Boolean = false, shrink: Boolean = true) {
        paint.shader = null
        paint.color = tint
        paint.textAlign = if (center) Paint.Align.CENTER else Paint.Align.LEFT
        paint.textSize = size.toFloat()
        val raw = (value ?: "—").take(256).replace('\n',' ').replace('\r',' ')
        val length = paint.measureText(raw)
        if (shrink && length > width) paint.textSize *= (width / length).coerceAtLeast(.69f)
        drawText(TextUtils.ellipsize(raw,paint,width.toFloat(),TextUtils.TruncateAt.END).toString(), x.toFloat(), y.toFloat(), paint)
    }
    private fun Canvas.cover(rank: ReplayRank?, x: Float, y: Float, edge: Float, round: Boolean = false) = withSave {
        val rect = RectF(x,y,x+edge,y+edge)
        val r = if (round) edge/2 else 32f
        paint.shader = null
        paint.color = Color.WHITE
        drawRoundRect(RectF(rect).apply { inset(-5f,-5f) },r+5,r+5,paint)
        clipPath(Path().apply { addRoundRect(rect,r,r,Path.Direction.CW) })
        val image = art[rank?.artworkCandidates]
        if (image == null) {
            drawColor(INK)
            for (i in 1..12) {
                paint.color = colors[i%4]
                drawCircle(rect.centerX(),rect.centerY(),edge*(.49f-i*.035f),paint)
                paint.color = INK
                drawCircle(rect.centerX(),rect.centerY(),edge*(.48f-i*.035f),paint)
            }
        } else {
            val d = minOf(image.width,image.height)/2
            val cx = image.width/2
            val cy = image.height/2
            drawBitmap(image,Rect(cx-d,cy-d,cx+d,cy+d),rect,paint)
        }
    }
    @Synchronized fun collector() = createBitmap(840,1160).also { bitmap -> with(Canvas(bitmap)) {
        val a = 124f + theme.cardAccentStyle * 30f
        val shape = Path().apply { addRoundRect(RectF(0f,0f,840f,1160f),floatArrayOf(a,a,36f,36f,a/2,a/2,36f,36f),Path.Direction.CW) }
        clipPath(shape)
        paint.shader = LinearGradient(0f,0f,653f,1090f,(colors + Color.WHITE + colors.reversed()).toIntArray(),null,Shader.TileMode.CLAMP)
        drawPaint(paint)
        paint.shader = SweepGradient(354f,378f,(colors + colors.first()).toIntArray(),null)
        drawCircle(354f,378f,336f,paint)
        cover(artist,60f,84f,588f,true)
        // Soft gradient scrim panel (not a solid black block) so the
        // holographic card gradient keeps flowing to the bottom edge.
        paint.shader = LinearGradient(0f,740f,0f,1138f,
            intArrayOf(Color.TRANSPARENT, Color.argb(140,13,13,18), Color.argb(235,13,13,18)), null, Shader.TileMode.CLAMP)
        drawRoundRect(22f,740f,688f,1138f,44f,44f,paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.color = Color.argb(31,255,255,255)
        paint.strokeWidth = 2f
        drawRoundRect(23f,741f,687f,1137f,44f,44f,paint)
        paint.style = Paint.Style.FILL
        // Artist name: shrink first, then wrap to 2 lines instead of truncating.
        val artistName = artist?.name ?: "Artist untagged"
        var nameSize = 94f
        paint.textSize = nameSize
        while (paint.measureText(artistName) > 610f && nameSize > 56f) { nameSize -= 6f; paint.textSize = nameSize }
        val nameLines = wrapTwoLines(artistName) { paint.measureText(it) <= 610f }
        if (nameLines.size > 1) {
            line(nameLines[0],355,856,nameSize.toInt(),610,center=true)
            line(nameLines[1],355,856+(nameSize*1.08f).toInt(),nameSize.toInt(),610,center=true)
        } else line(artistName,355,888,nameSize.toInt(),610,center=true)
        paint.setFontFeatureSettings("tnum")
        val values = listOf(artist?.listenedMs?.minutes(), artist?.plays?.toString(), artist?.let { "%.1f%%".format(Locale.US,100.0*it.listenedMs/s.listenedMs) })
        listOf("MINUTES","PLAYS","SHARE").forEachIndexed { i, label ->
            line(label,133+i*222,992,28,200,colors[2],true)
            line(values[i],133+i*222,1072,58,200,center=true)
        }
        paint.setFontFeatureSettings("")
        withSave {
            paint.color = colors[3]
            val radius = if (theme.badgeShape == 0) 48f else 10f
            drawRoundRect(714f,50f,818f,1110f,radius,radius,paint)
            translate(768f,580f)
            rotate(90f*theme.waveDirection)
            line("SONORA   /   ${theme.displayWordmark}   /   1ST TOP ARTIST   /   ${artist?.plays ?: "—"} PLAYS",0,12,36,1012,INK,true)
        }
    } }
    @Synchronized fun render(template: Poster, width: Int): Bitmap {
        val image = createBitmap(width,width*16/9)
        with(Canvas(image)) {
            scale(width/1080f,width/1080f)
            drawColor(INK)
            aura(theme)
            fun field(label: String, value: String?, x: Int, y: Int, w: Int = 450) {
                line(label.uppercase(),x,y,32,w,colors[2])
                line(value,x,y+90,72,w)
            }
            when (template) {
                Poster.Board -> {
                    cover(artist,260f,206f,560f)
                    listOf(s.artists,s.songs).forEachIndexed { col, ranks ->
                        val x = 68+col*484
                        line(if (col==0) "Top Artists" else "Top Songs",x,989,60,448)
                        if (ranks.isEmpty()) line("No tags",x,1090,40,440)
                        ranks.take(5).forEachIndexed { i, rank ->
                            val row = rankLine(i, rank.name)
                            line("0${i+1}",x,row.baseline,32,56,colors[1])
                            line(row.name,x+66,row.baseline,row.size,row.width,shrink=false)
                        }
                    }
                    field("Minutes Listened",s.listenedMs.minutes(),68,1540)
                    field("Top Genre",s.genres.firstOrNull()?.name ?: "Untagged",552,1540)
                }
                Poster.Collage -> {
                    val stack = s.covers()
                    if (stack.size <= 1) cover(stack.firstOrNull(),210f,166f,660f)
                    else stack.forEachIndexed { i, rank -> withSave {
                        val x = if (stack.size == 3 && i == 2) 330f else listOf(122f,523f,135f,503f)[i]
                        val y = if (stack.size == 2) 210f + i*135 else listOf(99f,147f,477f,532f)[i]
                        rotate(listOf(-7f,6f,-3f,5f)[i],x+210,y+210)
                        cover(rank,x,y,420f)
                    } }
                    listOf("Top Artist","Top Song","Top Album").forEachIndexed { i, label ->
                        val rank = listOf(artist,s.songs.firstOrNull(),s.albums.firstOrNull())[i]
                        val x = 68 + i%2*484
                        val y = 1130 + i/2*310
                        field(label,rank?.name,x,y)
                        rank?.let { line("${it.plays} plays · ${it.listenedMs.minutes()} min",x,y+159,36,434) }
                    }
                    field("Peak Hour",s.peakHour?.let { "%02d:00".format(Locale.US,it) },552,1440)
                    line(s.peakHour?.let { s.hourlyListeningMs[it].minutes()+" min" },552,1599,36,434)
                }
                Poster.Vibe -> {
                    cover(s.songs.firstOrNull(),185f,174f,710f,true)
                    field(spot.label,spot.number?.toString(),68,1140)
                    field("Sound Status",s.profile.sound.label,552,1140)
                    line(spot.detail,68,1305,33,445)
                    line(spot.comparison(),68,1358,33,445,colors[3])
                    field("Listening Ritual",listOfNotNull(s.peakHour?.let { "%02d:00".format(Locale.US,it) },s.profile.format).joinToString(" · ").ifEmpty { "—" },68,1490,940)
                }
                Poster.Artist -> drawBitmap(collector(),120f,340f,null)
                Poster.Number -> {
                    line(spot.label,540,1020,70,930,center=true)
                    line(spot.number?.toString(),540,1440,460,962,center=true)
                    line(spot.detail,540,1550,48,940,colors[2],true)
                    spot.delta?.let { line(spot.comparison(),540,1630,42,940,center=true) }
                }
            }
            paint.shader = null
            paint.color = 0xFFE3C57E.toInt()
            drawRect(68f,1730f,1012f,1733f,paint)
            drawFooter(this, 1816f)
        }
        return image
    }
}
internal fun Spotlight.comparison() = delta?.let {
    val unit = if (label == "Listening Age") "yr" else "h"
    if (it == 0) "Same as last year" else "%+d %s vs last year".format(Locale.US,it,unit)
}.orEmpty()
