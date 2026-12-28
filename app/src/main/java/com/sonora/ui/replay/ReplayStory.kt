package com.sonora.ui.replay

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import com.sonora.R
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import androidx.core.graphics.withSave
import com.sonora.data.history.*
import kotlin.math.*

// Unit step response, mass 1, damping ratio .72, stiffness 280.
private fun springAt(t: Float): Float {
    if (t<=0) return 0f
    if (t>=.8f) return 1f
    return 1f-exp(-12.05f*t)*(cos(11.61f*t)+1.038f*sin(11.61f*t))
}

internal fun ReplaySummary.storyPoster(page: Int): Poster? = when (page) {
    3 -> Poster.Artist.takeIf { artists.isNotEmpty() }
    7 -> Poster.Number
    else -> null
}

@Composable internal fun Story(page: Int, s: ReplaySummary, poster: ReplayPoster, timeline: ReplayTimeline,
                              isActive: Boolean, reduceMotion: Boolean, pager: PagerState, index: Int = page) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f)) { StoryContent(page, s, poster, timeline, isActive, reduceMotion, pager, index) }
        if (s.storyPoster(page) != null) {
            Canvas(Modifier.widthIn(max = 480.dp).fillMaxWidth().aspectRatio(1080f / 144f)) {
                val factor = size.width / 1080f
                drawContext.canvas.nativeCanvas.withSave {
                    scale(factor, factor)
                    poster.drawFooter(this, 72f)
                }
            }
        }
    }
}

@Composable private fun StoryContent(page: Int, s: ReplaySummary, poster: ReplayPoster, timeline: ReplayTimeline,
                                     isActive: Boolean, reduceMotion: Boolean, pager: PagerState, index: Int) {
    val motion = shouldReveal(isActive, reduceMotion) && timeline.reveal
    val clock = timeline.seconds
    val theme=poster.theme
    val accent=Color(theme.palette[3])
    val spot=poster.spot
    fun time() = if (motion) clock.floatValue else 2f
    fun Modifier.enter(delay: Float = 0f, hero: Boolean = false) = graphicsLayer {
        val f=springAt(time()-delay)
        alpha=f.coerceIn(0f,1f)
        translationY=(1-f)*16.dp.toPx()
        if (hero) {
            scaleX=.72f+.28f*f
            scaleY=scaleX
        }
    }
    val collector = page == 3 && s.artists.isNotEmpty()
    val inset = if (collector) 0.dp else 22.dp
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = inset), contentAlignment = Alignment.Center) {
        val storyWidth = if (collector) (maxWidth - 44.dp).coerceAtLeast(0.dp) else maxWidth
        val unit = minOf(storyWidth.value / 338f, maxHeight.value / 590f, 1.4f).coerceAtLeast(.1f)
        @Composable fun title(text: String, size: Int, mod: Modifier=Modifier, tint: Color=Color.White, lines: Int=2) {
            Text(text,mod,color=tint,fontWeight=if(size>=30) FontWeight.Black else FontWeight.Bold,
                fontSize=(size*unit).sp,lineHeight=(size*unit*1.06f).sp,textAlign=TextAlign.Center,
                letterSpacing=(-size*unit*.035f).sp,maxLines=lines,overflow=TextOverflow.Ellipsis)
        }
        @Composable fun cover(rank: ReplayRank, mod: Modifier) {
            Box(mod.background(Color(INK)),contentAlignment=Alignment.Center) {
                val bitmap=poster.art[rank.artworkCandidates]
                if (bitmap!=null) Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                else title(rank.name.take(1),26,tint=accent)
            }
        }
        @Composable fun number(target: Long?) {
            AnimatedStatCounter(target, isActive, reduceMotion, timeline, accent,
                Modifier.size((320 * unit).dp, (235 * unit).dp))
        }
        @Composable fun kinetic(text: String, size: Int, delayMs: Long = 0, tint: Color = Color.White, tilt: Float = -6f) {
            KineticRevealText(listOf(text), page, isActive, baseDelayMs = delayMs,
                textStyle = TextStyle(color = tint, fontWeight = FontWeight.Black, fontSize = (size * unit).sp,
                    lineHeight = (size * unit * 1.1f).sp, letterSpacing = (-size * unit * .035f).sp),
                reduceMotion = reduceMotion, timeline = timeline, firstTilt = tilt,
                modifier = Modifier.padding(horizontal = if (collector) 22.dp else 6.dp))
        }
        // verticalScroll clips at the last child's untransformed bottom, even when nothing scrolls.
        Column(
            if (collector) Modifier.fillMaxSize() else Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (collector) Arrangement.Center else Arrangement.spacedBy((16 * unit).dp, Alignment.CenterVertically),
        ) {
            val heading=when(page) {
                0 -> "S O N O R A    /    ${theme.year}"
                1 -> stringResource(R.string.replay_minutes_listened)
                2 -> stringResource(R.string.replay_top_genre)
                3 -> stringResource(R.string.replay_top_artist)
                4 -> stringResource(R.string.replay_top_artists)
                5 -> stringResource(R.string.replay_top_songs)
                6 -> stringResource(R.string.replay_sound_status)
                else -> stringResource(if (s.profile.median != null) R.string.replay_listening_age else R.string.replay_listening_hour)
            }
            kinetic(heading, if (page == 0) 18 else 29)
            when(page) {
                0 -> {
                    kinetic("REPLAY", 80, 120, tilt = 6f)
                    kinetic("'${ReplayYear(theme.year).short}", 174, 240, accent)
                    title(stringResource(R.string.replay_intro_stats, s.plays, s.distinctSongs),17,Modifier.enter(.52f))
                }
                1 -> {
                    number(s.listenedMs/60000)
                    val max=s.hourlyListeningMs.maxOrNull()?.coerceAtLeast(1L) ?: 1L
                    Row(Modifier.fillMaxWidth().height((94*unit).dp),horizontalArrangement=Arrangement.spacedBy(3.dp),verticalAlignment=Alignment.Bottom) {
                        s.hourlyListeningMs.forEachIndexed { i, ms ->
                            Box(Modifier.weight(1f).fillMaxHeight((ms.toFloat()/max).coerceAtLeast(.035f))
                                .graphicsLayer {
                                    transformOrigin = TransformOrigin(.5f, 1f)
                                    scaleY = springAt(time() - .46f - i * .032f)
                                }
                                .clip(CircleShape).background(if(i==s.peakHour) accent else Color.White.copy(.62f)))
                        }
                    }
                    title("00             06             12             18          23",14)
                    s.peakHour?.let { hour ->
                        val context = androidx.compose.ui.platform.LocalContext.current
                        val label = hourLabel(hour, android.text.format.DateFormat.is24HourFormat(context),
                            androidx.compose.ui.platform.LocalConfiguration.current.locales[0])
                        title(stringResource(R.string.story_peak_label, label),20,Modifier.enter(1.1f),accent)
                    }
                }
                2 -> {
                    title(s.genres.firstOrNull()?.name ?: stringResource(R.string.replay_untagged),66,Modifier.enter(.2f,true))
                    if (s.genres.isEmpty()) title(stringResource(R.string.replay_missing_genre),18)
                    s.genres.forEachIndexed { i,r ->
                        title(stringResource(R.string.replay_genre_plays, r.name, r.plays),20,Modifier.enter(.36f+i*.1f,true)
                            .clip(CircleShape).background(Color(INK).copy(.8f)).padding(20.dp,9.dp),accent,1)
                    }
                }
                3 -> if (s.artists.isEmpty()) title(stringResource(R.string.replay_missing_artist),26) else {
                    CollectorCard(
                        poster, s.artists.first().name, (290 * unit).dp, motion,
                        time = ::time,
                        progress = { springAt(time() - .18f) },
                        parallax = { if (motion) -pager.getOffsetDistanceInPages(index) * pager.layoutInfo.pageSize * .15f else 0f },
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                4,5 -> {
                    if(page==5) {
                        Box(Modifier.fillMaxWidth().height((160*unit).dp),contentAlignment=Alignment.Center) {
                            val covers = remember(s) { s.covers() }
                            covers.forEachIndexed { i,r ->
                                cover(r,Modifier.size((125*unit).dp).graphicsLayer {
                                    val f=springAt(time()-.16f-i*.09f)
                                    scaleX = .62f + .38f * f
                                    scaleY = scaleX
                                    translationX=(i-(covers.size-1)*.5f)*size.width*.49f*f
                                    translationY=(i%2-.5f)*size.height*.17f*f
                                    rotationZ=when(i){0->-4f;1->3f;2->-2f;else->4f}*f
                                    alpha=f.coerceIn(0f,1f)
                                }.clip(RoundedCornerShape(12.dp)).border(1.dp,Color.White,RoundedCornerShape(12.dp)))
                            }
                        }
                    }
                    val rows=if(page==4) s.artists else s.songs
                    if(rows.isEmpty()) title(stringResource(R.string.replay_missing_tags),20)
                    rows.forEachIndexed { i,r ->
                        val share = r.plays.toFloat()/rows.first().plays
                        Row(Modifier.fillMaxWidth().enter((if (page == 5) .5f else .2f) + i * .1f).clip(RoundedCornerShape(14.dp))
                            .background(Color(INK).copy(.72f)).drawWithCache {
                                val bar = Brush.horizontalGradient(listOf(accent.copy(.36f),accent.copy(.09f)))
                                onDrawBehind {
                                    if (page==5) drawRect(bar,size=size.copy(width=size.width*share*springAt(time()-.6f-i*.1f)))
                                }
                            }.padding((10*unit).dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            title("0${i+1}",19,tint=accent)
                            if(page==4) cover(r,Modifier.size((52*unit).dp).clip(CircleShape))
                            Text(r.name,Modifier.weight(1f),color=Color.White,fontWeight=FontWeight.Bold,
                                fontSize=(20*unit).sp,lineHeight=(24*unit).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            title(if(page==4) durationLabel(r.listenedMs) else "${r.plays}×",15)
                        }
                    }
                    if(page==5) s.albums.firstOrNull()?.let { title(stringResource(R.string.replay_top_album, it.name),19,Modifier.enter(1f),accent) }
                }
                6 -> {
                    title(s.profile.sound.label,48,Modifier.enter(.18f))
                    Emblem(theme,s.profile.sound,if(motion) clock else remember { mutableFloatStateOf(0f) },Modifier.size((260*unit).dp).enter(.32f,true))
                    title(s.profile.caption,21,Modifier.enter(.62f),lines=4)
                }
                7 -> {
                    number(spot.number?.toLong())
                    title(spot.detail,23,Modifier.enter(.68f))
                    if (spot.delta!=null) title(spot.comparison(),21,Modifier.enter(1.12f),accent)
                }
            }
        }
    }
}
