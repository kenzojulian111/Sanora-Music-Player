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
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import com.sonora.data.history.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.*

// Unit step response, mass 1, damping ratio .72, stiffness 280.
private fun springAt(t: Float): Float {
    if (t<=0) return 0f
    if (t>=.8f) return 1f
    return 1f-exp(-12.05f*t)*(cos(11.61f*t)+1.038f*sin(11.61f*t))
}

@Composable internal fun Story(page: Int, s: ReplaySummary, poster: ReplayPoster, clock: FloatState, motion: Boolean, pager: PagerState) {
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
            if (motion) translationX=-pager.getOffsetDistanceInPages(page)*pager.layoutInfo.pageSize*.15f
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal=22.dp),contentAlignment=Alignment.Center) {
        val unit=minOf(maxWidth.value/338f,maxHeight.value/590f).coerceAtMost(1.4f)
        @Composable fun title(text: String, size: Int, mod: Modifier=Modifier, tint: Color=Color.White, lines: Int=2) {
            Text(text,mod,color=tint,fontWeight=if(size>=30) FontWeight.Black else FontWeight.Bold,
                fontSize=(size*unit).sp,lineHeight=(size*unit*1.06f).sp,textAlign=TextAlign.Center,
                letterSpacing=(-size*unit*.035f).sp,maxLines=lines,overflow=TextOverflow.Ellipsis)
        }
        @Composable fun cover(rank: ReplayRank, mod: Modifier) {
            Box(mod.background(Color(INK)),contentAlignment=Alignment.Center) {
                val bitmap=poster.art[rank.track?.id]
                if (bitmap!=null) Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Crop)
                else title(rank.name.take(1),26,tint=accent)
            }
        }
        @Composable fun number(target: Long?) {
            val count by remember(target,motion,clock) { derivedStateOf {
                val t=time().coerceIn(0f,1f)
                target?.let { if (t>=1f) it else (it*(1f-2f.pow(-10*t))).toLong() }
            } }
            val digits=count?.let { "%,d".format(java.util.Locale.US,it) } ?: "—"
            Box(Modifier.size((320*unit).dp,(235*unit).dp).graphicsLayer {
                val t=time()
                val pop=if (t>1f) 1.04f-.04f*springAt(t-1f) else .96f+.08f*springAt(t-.86f)
                scaleX=pop; scaleY=pop
            }.drawWithCache {
                val bloom=Brush.radialGradient(listOf(accent.copy(.47f),Color.Transparent),radius=size.width*.5f)
                onDrawBehind { drawRect(bloom,alpha=.55f+.4f*cos((time()-1)*4)) }
            },contentAlignment=Alignment.Center) {
                title(digits,minOf(194,490/digits.length),lines=1)
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),horizontalAlignment=Alignment.CenterHorizontally,
            verticalArrangement=Arrangement.spacedBy((16*unit).dp,Alignment.CenterVertically)) {
            val heading=when(page) {
                0 -> "S O N O R A    /    ${theme.year}"
                1 -> "Minutes Listened"
                2 -> "My Top Genre"
                3 -> "My Top Artist"
                4 -> "My Top 5 Artists"
                5 -> "My Top 5 Songs"
                6 -> "My Sound Status"
                else -> "My ${spot.label}"
            }
            title(heading,if(page==0) 18 else 29,Modifier.enter())
            when(page) {
                0 -> {
                    title("REPLAY",80,Modifier.enter(.09f,true).graphicsLayer { rotationZ=-4f })
                    title("'${ReplayYear(theme.year).short}",174,Modifier.enter(.18f,true),accent)
                    title("${s.plays} plays   /   ${s.distinctSongs} tagged songs",17,Modifier.enter(.32f))
                }
                1 -> {
                    number(s.listenedMs/60000)
                    val max=s.hourlyListeningMs.maxOrNull()?.coerceAtLeast(1L) ?: 1L
                    Row(Modifier.fillMaxWidth().height((94*unit).dp),horizontalArrangement=Arrangement.spacedBy(3.dp),verticalAlignment=Alignment.Bottom) {
                        s.hourlyListeningMs.forEachIndexed { i, ms ->
                            Box(Modifier.weight(1f).fillMaxHeight((ms.toFloat()/max).coerceAtLeast(.035f)).enter(.1f+i*.025f)
                                .clip(CircleShape).background(if(i==s.peakHour) accent else Color.White.copy(.62f)))
                        }
                    }
                    title("00             06             12             18          23",14)
                    s.peakHour?.let { title("Peak hour   /   %02d:00".format(it),20,Modifier.enter(.5f),accent) }
                }
                2 -> {
                    title(s.genres.firstOrNull()?.name ?: "Untagged",66,Modifier.enter(.09f,true))
                    if (s.genres.isEmpty()) title("No genre tags for these plays",18)
                    s.genres.forEachIndexed { i,r ->
                        title("${r.name}   ·   ${r.plays} plays",20,Modifier.enter(.18f+i*.045f)
                            .clip(CircleShape).background(Color(INK).copy(.8f)).padding(20.dp,9.dp),accent,1)
                    }
                }
                3 -> if (s.artists.isEmpty()) title("No artist tags this year",26) else {
                    val card by produceState<ImageBitmap?>(null,poster) { value=withContext(Dispatchers.Default) { poster.collector().asImageBitmap() } }
                    var x by remember { mutableFloatStateOf(0f) }
                    var y by remember { mutableFloatStateOf(0f) }
                    val cardShape = RoundedCornerShape(18,4,8,4)
                    Box(Modifier.width((290*unit).dp).aspectRatio(840f/1160).enter(.09f,true).graphicsLayer {
                        rotationZ=-4f
                        rotationY=if(motion) x*10f-48f*(1f-springAt(time()-.09f)) else 0f
                        rotationX=if(motion) -y*9f else 0f
                        cameraDistance=16f*density
                        shadowElevation=20.dp.toPx(); this.shape=cardShape; clip=true
                    }.pointerInput(motion) {
                        if(motion) awaitPointerEventScope { while(true) {
                            val p=awaitPointerEvent(PointerEventPass.Initial).changes.first()
                            x=if(p.pressed) (2*p.position.x/size.width-1).coerceIn(-1f,1f) else 0f
                            y=if(p.pressed) (2*p.position.y/size.height-1).coerceIn(-1f,1f) else 0f
                        } }
                    }) {
                        card?.let { Image(it,s.artists.first().name,Modifier.fillMaxSize()) }
                        Box(Modifier.fillMaxHeight().fillMaxWidth(.32f).graphicsLayer {
                            translationX=size.width*(1.1f+2.1f*sin(time()*1.55f)+x)
                            rotationZ=23f
                        }.background(Brush.horizontalGradient(listOf(Color.Transparent,accent.copy(.2f),Color.White.copy(.43f),Color.Transparent))))
                    }
                }
                4,5 -> {
                    if(page==5) {
                        Box(Modifier.fillMaxWidth().height((160*unit).dp),contentAlignment=Alignment.Center) {
                            s.covers().forEachIndexed { i,r ->
                                cover(r,Modifier.size((125*unit).dp).graphicsLayer {
                                    val f=springAt(time()-.09f-i*.07f)
                                    translationX=(i-1.5f)*size.width*.52f*f
                                    translationY=(i%2-.5f)*size.height*.17f*f
                                    rotationZ=when(i){0->-4f;1->3f;2->-2f;else->4f}*f
                                    alpha=f.coerceIn(0f,1f)
                                }.clip(RoundedCornerShape(12.dp)).border(1.dp,Color.White,RoundedCornerShape(12.dp)))
                            }
                        }
                    }
                    val rows=if(page==4) s.artists else s.songs
                    if(rows.isEmpty()) title("No matching tags",20)
                    rows.forEachIndexed { i,r ->
                        val share = r.plays.toFloat()/rows.first().plays
                        Row(Modifier.fillMaxWidth().enter(.18f+i*.045f).clip(RoundedCornerShape(14.dp))
                            .background(Color(INK).copy(.72f)).drawWithCache {
                                val bar = Brush.horizontalGradient(listOf(accent.copy(.36f),accent.copy(.09f)))
                                onDrawBehind {
                                    if (page==5) drawRect(bar,size=size.copy(width=size.width*share*springAt(time()-.24f-i*.045f)))
                                }
                            }.padding((10*unit).dp),verticalAlignment=Alignment.CenterVertically,
                            horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                            title("0${i+1}",19,tint=accent)
                            if(page==4) cover(r,Modifier.size((52*unit).dp).clip(CircleShape))
                            Text(r.name,Modifier.weight(1f),color=Color.White,fontWeight=FontWeight.Bold,fontSize=(20*unit).sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                            title(if(page==4) durationLabel(r.listenedMs) else "${r.plays}×",15)
                        }
                    }
                    if(page==5) s.albums.firstOrNull()?.let { title("Top Album   /   ${it.name}",19,Modifier.enter(.5f),accent) }
                }
                6 -> {
                    title(s.profile.sound.label,48,Modifier.enter(.04f))
                    Emblem(theme,s.profile.sound,if(motion) clock else remember { mutableFloatStateOf(0f) },Modifier.size((260*unit).dp).enter(.09f,true))
                    title(s.profile.caption,21,Modifier.enter(.24f),lines=4)
                }
                7 -> {
                    number(spot.number?.toLong())
                    title(spot.detail,23,Modifier.enter(.16f))
                    if (spot.delta!=null) title(spot.comparison(),21,Modifier.enter(.24f),accent)
                }
            }
        }
    }
}
