package com.sonora.ui.replay

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.sonora.data.history.ReplaySummary
import com.sonora.data.history.Sound
import com.sonora.ui.nowplaying.PlayerArtwork
import com.sonora.ui.theme.ArtworkPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.sonora.ui.components.backdrop.RuntimeShaderCacheImpl
import com.sonora.ui.components.backdrop.asComposeShader
import kotlin.math.cos
import kotlin.math.sin

private const val LIQUID = """
uniform float2 res;
uniform float t;
uniform float seed;
uniform float3 a;
uniform float3 b;
uniform float3 c;
uniform float3 d;
half4 main(float2 xy) {
    float2 p = (xy - res * float2(.5,.36)) / res.x;
    float r = length(p);
    float u = p.x + .24*sin(5.*p.y+t+seed) + .08*cos(9.*p.x-2.*t);
    float v = p.y + .23*sin(4.*u-t) + .09*sin(8.*p.y+u+t);
    float z = sin(8.*v + seed + 2.*cos(5.*u+t))*.5+.5;
    float f = abs(z-.48);
    float3 foil = mix(mix(a,b,z),mix(c,d,z),.5+.5*sin(6.*u+v+t));
    foil = foil*(.15+.85*z) + .74*exp(-58.*f) + .28*exp(-15.*abs(z-.72));
    float mask = (1.-smoothstep(.31,.79,r))*(.32+.68*smoothstep(.04,.4,z));
    float grain = fract(52.982*fract(dot(xy,float2(.06711,.00583))))-.5;
    return half4(mix(float3(.051,.051,.071),foil,mask)+grain*.019,1.);
}
"""

internal fun meshAccent(theme: ReplayThemeSpec, artwork: ArtworkPalette?, genre: String? = null): Color {
    val seed = Color(theme.palette[(genre?.hashCode() ?: 0).mod(theme.palette.size)])
    return if (artwork == null || artwork == ArtworkPalette.Neutral) seed else lerp(seed, artwork.accent, .78f)
}

@Composable
internal fun RecapMeshBackdrop(
    theme: ReplayThemeSpec, summary: ReplaySummary, art: Covers, page: Int,
    timeline: ReplayTimeline, drift: FloatState, reduceMotion: Boolean,
) {
    val lead = when (page) {
        0 -> null // The opening colours belong to the year.
        2 -> summary.genres.firstOrNull()
        3, 4 -> summary.artists.firstOrNull()
        6 -> summary.albums.firstOrNull()
        else -> summary.songs.firstOrNull()
    }
    val cover = art[lead?.artworkCandidates]
    val genre = if (page == 2) lead?.name else null
    val swatches = remember(art) { mutableMapOf<Int, ArtworkPalette>() }
    var current by remember(theme) { mutableStateOf(meshAccent(theme, null)) }
    var previous by remember(theme) { mutableStateOf(current) }
    val mix = remember { Animatable(1f) }
    LaunchedEffect(cover, genre, timeline, reduceMotion) {
        val palette = cover?.let { bitmap ->
            swatches.getOrPut(bitmap.generationId) {
                withContext(Dispatchers.Default) { PlayerArtwork.paletteFor(bitmap) }
            }
        }
        val target = meshAccent(theme, palette, genre)
        if (reduceMotion || !timeline.reveal) {
            previous = target
            current = target
            mix.snapTo(1f)
        } else if (target != current || mix.value < 1f) {
            previous = lerp(previous, current, mix.value)
            current = target
            mix.snapTo(0f)
            withContext(timeline.frames) { mix.animateTo(1f, tween(450)) }
            previous = target
        }
    }
    Box(Modifier.fillMaxSize().background(Color(INK))) {
        ReplayAuraBackground(theme, drift, Modifier.fillMaxSize())
        // Radials are built only when the pigment or dimensions change. Two
        // cached layers coexist only during the colour hand-off.
        Box(Modifier.fillMaxSize().graphicsLayer {
            val seconds = if (reduceMotion) 0f else drift.floatValue
            val phase = 1f - kotlin.math.abs(1f - seconds % 5f / 2.5f)
            val pulse = .9f + .35f * FastOutSlowInEasing.transform(phase)
            val open = if (page == 0 && timeline.reveal && !reduceMotion)
                FastOutSlowInEasing.transform(timeline.seconds.floatValue.coerceIn(0f, 1f)) else 1f
            scaleX = pulse * (.38f + .62f * open)
            scaleY = scaleX
            rotationZ = seconds % 18f * 20f * theme.waveDirection
        }) {
            if (previous != current) MeshGlow(previous, Color(theme.palette[1])) { 1f - mix.value }
            MeshGlow(current, Color(theme.palette[1])) { mix.value }
        }
        Box(Modifier.fillMaxSize().drawWithCache {
            val scrim = Brush.verticalGradient(listOf(Color.Black.copy(.64f), Color(INK).copy(.28f), Color(INK).copy(.92f)))
            onDrawBehind { drawRect(scrim) }
        })
    }
}

@Composable
private fun MeshGlow(accent: Color, secondary: Color, opacity: () -> Float) {
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = opacity()
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }.drawWithCache {
        val edge = size.minDimension
        val center = Offset(size.width / 2, size.height / 2)
        val near = Brush.radialGradient(listOf(accent.copy(.75f), accent.copy(0f)),
            center + Offset(-edge * .14f, -edge * .19f), edge * .36f)
        val far = Brush.radialGradient(listOf(lerp(secondary, accent, .38f).copy(.5f), secondary.copy(0f)),
            center + Offset(edge * .16f, edge * .15f), edge * .34f)
        onDrawBehind { drawRect(near); drawRect(far) }
    })
}

@Composable private fun ReplayAuraBackground(theme: ReplayThemeSpec, clock: FloatState, modifier: Modifier) {
    val palette = remember(theme) { theme.palette.map { Color(it) } }
    val shader = remember(theme, palette) {
        if (Build.VERSION.SDK_INT >= 33) runCatching {
            RuntimeShaderCacheImpl().obtainRuntimeShader("replay", LIQUID)?.apply {
                setFloatUniform("seed",theme.waveSeed.mod(628)/100f)
                palette.forEachIndexed { i, col -> setFloatUniform("abcd"[i].toString(),col.red,col.green,col.blue) }
            }
        }.getOrNull() else null
    }
    Box(modifier.graphicsLayer {
        if (shader == null) {
            val t = clock.floatValue * .2f
            scaleX = 1.4f + .07f*sin(t)
            scaleY = scaleX
            rotationZ = 11f*sin(t)*theme.waveDirection
            translationX = size.width*.06f*cos(t)
        }
    }.drawWithCache {
        val brush = if (Build.VERSION.SDK_INT >= 33 && shader != null) {
            shader.setFloatUniform("res",size.width,size.height)
            ShaderBrush(shader.asComposeShader())
        } else null
        val center = Offset(size.width*.5f,size.height*.34f)
        val sweep = Brush.sweepGradient(palette + palette.first(), center)
        val shade = Brush.radialGradient(listOf(Color.Transparent, Color(INK).copy(.55f), Color(INK)),center,size.width*.69f)
        val flare = Brush.radialGradient(listOf(palette[1],Color.Transparent),center+Offset(size.width*.24f,0f),size.width*.48f)
        onDrawBehind {
            if (brush != null && drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
                shader?.setFloatUniform("t",clock.floatValue*.2f*theme.waveDirection)
                drawRect(brush)
            } else {
                drawRect(sweep)
                drawRect(flare)
                drawRect(shade)
            }
        }
    })
}

@Composable internal fun Emblem(theme: ReplayThemeSpec, sound: Sound, clock: FloatState, modifier: Modifier) {
    Box(modifier.graphicsLayer { translationY = 6.dp.toPx()*sin(clock.floatValue*1.8f) }.drawWithCache {
        val k = size.minDimension/300f
        val path = Path().apply {
            when (sound) {
                Sound.Repeat -> {
                    moveTo(150f,150f)
                    cubicTo(-6f,-74f,-6f,374f,150f,150f)
                    cubicTo(306f,-74f,306f,374f,150f,150f)
                }
                Sound.Night -> {
                    moveTo(182f,40f)
                    cubicTo(114f,130f,180f,223f,258f,176f)
                    cubicTo(196f,354f,-63f,176f,102f,58f)
                    quadraticTo(140f,35f,182f,40f)
                }
                Sound.Open -> {
                    moveTo(99f,121f); lineTo(99f,90f); cubicTo(99f,10f,201f,10f,201f,80f)
                    moveTo(150f,256f); cubicTo(-50f,124f,94f,62f,150f,145f)
                    cubicTo(206f,62f,350f,124f,150f,256f)
                }
                Sound.Explore, Sound.Blend -> {
                    addOval(androidx.compose.ui.geometry.Rect(40f,40f,260f,260f))
                    if (sound == Sound.Blend) addOval(androidx.compose.ui.geometry.Rect(110f,110f,190f,190f))
                    else { moveTo(204f,96f); lineTo(174f,174f); lineTo(96f,204f); lineTo(126f,126f); close() }
                }
            }
        }
        val rim = Brush.sweepGradient(theme.palette.map { Color(it) },Offset(150f,150f))
        val metal = Brush.linearGradient(listOf(Color.White,Color.DarkGray,Color.White,Color(0xff35334c),Color.White),Offset(38f,42f),Offset(195f,246f))
        val glint = android.graphics.LinearGradient(0f,0f,92f,0f,intArrayOf(0,-1,0),null,android.graphics.Shader.TileMode.CLAMP)
        val shine = ShaderBrush(glint)
        val matrix = android.graphics.Matrix()
        val outer = Stroke(36f,cap=StrokeCap.Round,join=StrokeJoin.Round)
        val inner = Stroke(24f,cap=StrokeCap.Round,join=StrokeJoin.Round)
        onDrawBehind {
            matrix.reset()
            matrix.setTranslate(420f*((clock.floatValue/3.5f)%1f)-100f,0f)
            glint.setLocalMatrix(matrix)
            withTransform({ scale(k,k,Offset.Zero) }) {
                drawPath(path,rim,style=outer)
                drawPath(path,metal,style=inner)
                drawPath(path,shine,style=inner)
            }
        }
    })
}
