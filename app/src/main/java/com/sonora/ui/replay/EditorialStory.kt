package com.sonora.ui.replay

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as PageCanvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withSave
import com.sonora.R
import com.sonora.data.history.*
import com.sonora.ui.theme.SonoraMotion
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as MonthStyle
import kotlin.math.*

internal enum class Chapter(val legacy: Int, val color: Int) {
    Intro(0, 0x374429), Minutes(1, 0x28223F), Biggest(9, 0x44215A), Peak(10, 0x104138),
    Genres(2, 0x372539), Artist(3, 0x28223F), Artists(4, 0x28223F), Songs(5, 0x28223F),
    Months(11, 0x364031), Explored(12, 0x362D29), Sound(6, 0x28223F), Age(7, 0x28223F), Hub(8, 0x121217);
    val editorial get() = when (this) {
        Intro, Biggest, Peak, Genres, Months, Explored -> true
        else -> false
    }
}

internal fun chapters(summary: ReplaySummary, stats: ReplayStoryStats?) = Chapter.entries.filter {
    when (it) {
        Chapter.Genres -> summary.genres.size >= 2
        Chapter.Biggest -> stats?.peakDate != null
        Chapter.Peak -> stats?.peakHour != null
        Chapter.Months -> !stats?.months.isNullOrEmpty()
        else -> true
    }
}

/** Same 1080 by 1500 artwork for the on-screen chart and the settled software export. */
internal class StoryDrawing(ctx: Context, val chapter: Chapter, val poster: ReplayPoster, private val stats: ReplayStoryStats?) {
    private val year = poster.theme.year
    private val locale = ctx.resources.configuration.locales[0]
    private val summary = poster.s
    private val gold = 0xFFFFDFAC.toInt()
    private val white = android.graphics.Color.WHITE
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        fontFeatureSettings = "tnum"
    }
    private val rect = RectF()
    private val destination = RectF()
    private val imageClip = android.graphics.Path()
    private val covers = (summary.songs + summary.albums + summary.artists + stats?.highlights.orEmpty())
        .mapNotNull { poster.art[it.artworkCandidates] }.distinctBy { it.generationId }
    private val monthNames = (1..12).map { Month.of(it).getDisplayName(MonthStyle.SHORT, locale).uppercase(locale) }
    private val firstLetters = (1..12).map { Month.of(it).getDisplayName(MonthStyle.NARROW, locale) }
    private val fullClock = android.text.format.DateFormat.is24HourFormat(ctx)
    private val day = stats?.peakDate?.format(DateTimeFormatter.ofPattern(
        android.text.format.DateFormat.getBestDateTimePattern(locale, "MMMMd"), locale)).orEmpty()
    private val hour = stats?.peakHour?.let { hourLabel(it, fullClock, locale) }.orEmpty()
    private val peak = persona(stats?.peakHour ?: 0).ordinal
    private val personaName = ctx.resources.getStringArray(R.array.story_personas)[peak]
    private val personaLine = ctx.resources.getStringArray(R.array.story_descriptions)[peak]
    private val intro = ctx.getString(R.string.story_intro, year.toString())
    private val lookBack = ctx.getString(R.string.story_back)
    private val minutes = ctx.getString(R.string.story_mins, stats?.peakMinutes ?: 0L)
    private val mostly = ctx.getString(R.string.story_mostly, stats?.mostly?.name.orEmpty())
    val counts = stats?.let { listOf(it.songs, it.artists, it.albums) }
        ?: listOf(summary.distinctSongs, summary.distinctArtists, summary.distinctAlbums)
    val units = ctx.resources.getStringArray(R.array.story_units)
    val heading = when (chapter) {
        Chapter.Intro -> intro
        Chapter.Biggest -> ctx.getString(R.string.story_day)
        Chapter.Peak -> ctx.getString(R.string.story_peak)
        Chapter.Genres -> ctx.getString(R.string.story_genres)
        Chapter.Months -> ctx.getString(R.string.story_months)
        Chapter.Explored -> ctx.getString(R.string.story_explored)
        Chapter.Minutes -> ctx.getString(R.string.replay_minutes_listened)
        Chapter.Artists -> ctx.getString(R.string.replay_top_artists)
        Chapter.Songs -> ctx.getString(R.string.replay_top_songs)
        Chapter.Artist -> ctx.getString(R.string.replay_top_artist)
        Chapter.Sound -> ctx.getString(R.string.replay_sound_status)
        Chapter.Age -> poster.spot.label
        Chapter.Hub -> "SONORA"
    }
    val hero = when (chapter) {
        Chapter.Intro -> year.toString()
        Chapter.Peak -> hour
        Chapter.Biggest -> day
        else -> ""
    }
    val heroY = when (chapter) { Chapter.Biggest -> .185f; else -> .50f }
    val font = when (chapter) { Chapter.Intro -> 330; Chapter.Peak -> 124; else -> 132 }
    val description = when (chapter) {
        Chapter.Biggest -> listOf(day, minutes, mostly.takeIf { stats?.mostly != null }).filterNotNull().joinToString(", ")
        Chapter.Peak -> listOf(hour, personaName, personaLine).joinToString(", ")
        Chapter.Months -> stats?.months.orEmpty().entries.joinToString { monthNames[it.key - 1] + " " + it.value.name }
        Chapter.Genres -> summary.genres.joinToString { it.name }
        Chapter.Intro -> lookBack
        else -> ""
    }
    private fun PageCanvas.label(text: String, y: Float, size: Float, x: Float = 540f, width: Float = 970f,
                                 color: Int = white, a: Float = 1f, left: Boolean = false) {
        paint.color = color
        paint.alpha = (255 * a.coerceIn(0f, 1f)).toInt()
        paint.style = Paint.Style.FILL
        paint.textSize = size
        paint.textAlign = if (left) Paint.Align.LEFT else Paint.Align.CENTER
        val raw = text.replace('\n', ' ')
        paint.textSize *= (width / paint.measureText(raw).coerceAtLeast(1f)).coerceIn(.68f, 1f)
        drawText(TextUtils.ellipsize(raw, paint, width, TextUtils.TruncateAt.END).toString(), x, y, paint)
    }
    private fun PageCanvas.image(bitmap: Bitmap?, x: Float, y: Float, side: Float, radius: Float = 40f) = withSave {
        rect.set(x, y, x + side, y + side)
        imageClip.rewind()
        imageClip.addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW)
        clipPath(imageClip)
        paint.color = 0x26FFFFFF
        paint.style = Paint.Style.FILL
        drawRect(rect, paint)
        if (bitmap != null) {
            val scale = side / min(bitmap.width, bitmap.height)
            val dx = (side - bitmap.width * scale) / 2
            val dy = (side - bitmap.height * scale) / 2
            paint.alpha = 255
            destination.set(x+dx, y+dy, x+side-dx, y+side-dy)
            drawBitmap(bitmap, null, destination, paint)
        } else for (i in -1..1) {
            val w = side * .048f
            val h = side * if (i == 0) .16f else .09f
            val l = x + side/2 + i*w*2 - w/2
            drawRoundRect(l, y+side/2-h, l+w, y+side/2+h, w, w, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.color = 0x55FFFFFF
        paint.strokeWidth = 4f
        drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }
    private val days = stats?.days?.entries?.toList().orEmpty()
    private val months = stats?.months?.entries?.toList().orEmpty()
    private val peakMs = stats?.days?.values?.maxOrNull()?.coerceAtLeast(1) ?: 1L
    private val hourly = stats?.hours.orEmpty()
    private val maximum = hourly.maxOrNull()?.coerceAtLeast(1) ?: 1L
    private val peakBucket = stats?.peakHour
    private val cosines = FloatArray(24) { cos((it - 6) * Math.PI / 12).toFloat() }
    private val sines = FloatArray(24) { sin((it - 6) * Math.PI / 12).toFloat() }
    private fun appear(t: Float) = SonoraMotion.FluidDecelerate.transform((t / .52f).coerceIn(0f,1f))

    fun draw(canvas: PageCanvas, time: Float, export: Boolean = false) = with(canvas) {
        if (export) label(heading, 100f, 74f)
        when (chapter) {
            Chapter.Intro -> {
                if (covers.isNotEmpty()) withSave {
                    clipRect(0f, 200f, 1080f, 1300f)
                    val zoom = 1f + .12f * (1f - appear(time * .55f))
                    scale(zoom, zoom, 540f, 750f)
                    rotate(-10f, 540f, 750f)
                    translate(if (export) 0f else 30f * sin(time * .52f), 0f)
                    for (i in 0..15) image(covers[i % covers.size], -195f + i%4*370, 17f + i/4*370, 350f, 46f)
                    drawColor(0x61000000)
                }
                label(lookBack, 1420f, 49f, a = appear(time - .65f))
            }
            Chapter.Biggest -> {
                for (i in 0..11) label(firstLetters[i], 487f + i*46, 29f, 66f, 46f, a = appear(time - i*.055f))
                for (index in days.indices) {
                    val (date, ms) = days[index]
                    val x = 107f + (date.dayOfMonth-1)*29.9f
                    val y = 477f + (date.monthValue-1)*46f
                    val a = appear(time - date.monthValue*.055f)
                    val peakDay = date == stats?.peakDate
                    if (peakDay) {
                        paint.color = gold
                        paint.alpha = (77*a).toInt()
                        drawCircle(x,y,22f,paint)
                    }
                    paint.color = if (peakDay) white else 0xFFE5C8FF.toInt()
                    val intensity = when { peakDay -> 255; ms == 0L -> 26; else -> 60 + ceil(ms*4.0/peakMs).toInt()*45 }
                    paint.alpha = (intensity*a).toInt()
                    drawCircle(x, y, if (peakDay) 12f else 9f, paint)
                }
                label(minutes, 1150f, 63f, color = gold, a = appear(time-.8f))
                stats?.mostly?.let {
                    image(poster.art[it.artworkCandidates], 94f, 1250f, 128f, 22f)
                    label(mostly, 1330f, 46f, 260f, 720f, left = true)
                }
            }
            Chapter.Peak -> {
                paint.strokeCap = Paint.Cap.ROUND
                for (i in hourly.indices) {
                    val ratio = hourly[i].toFloat()/maximum
                    val outer = 250f + appear(time - .03f*i)*(30f + 178f*ratio + if (i == peakBucket) 26f else 0f)
                    val x = cosines[i]; val y = sines[i]
                    paint.strokeWidth = if (i == peakBucket) 38f else 29f
                    paint.color = if (i == peakBucket) gold else 0xFF95F4DA.toInt()
                    paint.alpha = ((.19f + .81f*ratio)*255f*appear(time-.03f*i)).toInt().coerceIn(0,255)
                    drawLine(540f+x*250,750f+y*250,540f+x*outer,750f+y*outer,paint)
                }
                label(personaName, 1340f, 91f, color = gold)
                label(personaLine, 1437f, 44f)
            }
            Chapter.Genres, Chapter.Artists, Chapter.Songs -> {
                val rows = when (chapter) { Chapter.Artists -> summary.artists; Chapter.Songs -> summary.songs; else -> summary.genres }
                rows.forEachIndexed { i, row ->
                    val a = appear(time - i*.09f)
                    val y = 840f + (i - (rows.size-1)/2f)*218 + (1-a)*64
                    val tint = if (i == 0) gold else white
                    label((i+1).toString(),y,52f,84f,72f,tint,a)
                    if (chapter != Chapter.Genres) image(poster.art[row.artworkCandidates],138f,y-110f,142f,25f)
                    val left = if (chapter == Chapter.Genres) 148f else 310f
                    label(row.name,y,if (i == 0) 146f else 122f,left,1020f-left,tint,a,true)
                }
            }
            Chapter.Months -> {
                val cols = when { months.size <= 2 -> months.size; months.size <= 6 -> 2; else -> 3 }.coerceAtLeast(1)
                val rows = (months.size + cols - 1)/cols
                val edge = min(968f/cols - 26, 1240f/rows - 102).coerceAtMost(730f)
                val span = edge + 102f
                months.forEachIndexed { i, (month, song) ->
                    val count = min(cols, months.size - i/cols*cols)
                    val x = 540f + (i%cols-(count-1)/2f)*(edge+26)
                    val y = 800f - span*rows/2 + i/cols*span + 42f
                    label(monthNames[month-1], y-12, 36f, x, edge, gold)
                    image(poster.art[song.artworkCandidates],x-edge/2,y,edge,min(46f,edge*.1f))
                    label(song.name,y+edge+39f,36f,x,edge)
                }
            }
            Chapter.Explored -> if (export) counts.forEachIndexed { i,n -> label(n.toString()+"  "+units[i], 510f+i*336, 152f, color = if(i==0) gold else white) }
            Chapter.Minutes -> {
                label(summary.listenedMs.minutes(), 705f, 298f, color = gold)
                hourly.forEachIndexed { i, duration ->
                    paint.color = if (i == peakBucket) gold else 0xAAFFFFFF.toInt()
                    val x = 78f + 39f*i
                    drawRoundRect(x, 1170f - max(17f, duration.toFloat()/maximum*278f), x+26f, 1170f, 13f, 13f, paint)
                }
                if (hour.isNotEmpty()) label(hour, 1350f, 76f, color = gold)
            }
            Chapter.Sound -> {
                label(summary.profile.sound.label,680f,132f,color=gold)
                label(summary.profile.caption,900f,54f)
            }
            else -> Unit
        }
        if (export && hero.isNotBlank()) label(hero, 1500*heroY+font*.34f, font.toFloat(), width=if (chapter == Chapter.Peak) 438f else 1000f)
    }
    fun export(context: Context): Bitmap {
        if (chapter == Chapter.Artist || chapter == Chapter.Age) return poster.render(if (chapter == Chapter.Artist) Poster.Artist else Poster.Number,1080)
        return createBitmap(1080,1920).also { bitmap ->
            val canvas = PageCanvas(bitmap)
            canvas.drawColor(INK)
            canvas.aura(poster.theme)
            canvas.drawColor(0xAB000000.toInt() or chapter.color)
            canvas.label("Replay '" + ReplayYear(year).short,100f,45f,64f,400f,left=true)
            appLogoBitmap(context, 58)?.let { canvas.drawBitmap(it,714f,47f,null) }
            canvas.label("SONORA",95f,49f,892f,220f)
            canvas.withSave { translate(0f,176f); draw(this, 8f, true) }
            poster.drawFooter(canvas,1816f)
        }
    }
}

@Composable internal fun EditorialStory(drawing: StoryDrawing, active: Boolean, reduced: Boolean, timeline: ReplayTimeline) {
    val motion = shouldReveal(active, reduced) && timeline.reveal
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val unit = minOf(maxWidth.value/1080f, maxHeight.value/1500f)
        val width = (1080*unit).dp
        val height = (1500*unit).dp
        Box(Modifier.size(width,height)) {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = drawing.description }) {
                val k = size.width/1080f
                drawContext.canvas.nativeCanvas.withSave { scale(k,k); drawing.draw(this, if (motion) timeline.seconds.floatValue else 8f) }
            }
            @Composable fun kinetic(value: String, font: Int, delay: Long, mod: Modifier) {
                KineticRevealText(listOf(value), drawing.chapter, active, delay, textStyle = TextStyle(
                    color=Color.White, fontWeight=FontWeight.Black, fontSize=(font*unit).sp, lineHeight=(font*unit*1.08f).sp,
                    shadow=androidx.compose.ui.graphics.Shadow(Color.Black.copy(.65f), blurRadius=16f)),
                    reduceMotion=reduced, timeline=timeline, modifier=mod, firstTilt=-3f)
            }
            kinetic(drawing.heading,80,0,Modifier.align(Alignment.TopCenter).padding(horizontal=10.dp))
            if (drawing.hero.isNotBlank()) kinetic(drawing.hero,drawing.font,220,
                Modifier.align(Alignment.Center).offset(y=height*(drawing.heroY-.5f))
                    .padding(horizontal=width*if (drawing.chapter == Chapter.Peak) .30f else .035f))
            if (drawing.chapter == Chapter.Explored) Column(Modifier.fillMaxSize().padding(horizontal=16.dp, vertical=height*.12f)) {
                drawing.counts.forEachIndexed { i, value ->
                    val tint = if (i == 0) Color(0xFFFFDFAC) else Color.White
                    Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically) {
                        AnimatedStatCounter(value.toLong(), active, reduced, timeline,tint,Modifier.weight(1.3f).fillMaxHeight(.85f),120L*i, tint)
                        Text(drawing.units[i],Modifier.weight(1f),color=tint,fontWeight=FontWeight.Bold,fontSize=(72*unit).sp,maxLines=1)
                    }
                }
            }
        }
    }
}
