package com.sonora.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import com.sonora.ui.theme.GlassTokens
import com.sonora.ui.components.liquidGlass
import com.sonora.ui.components.liquidPress
import com.sonora.core.audio.*
import com.sonora.data.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable fun rememberCoverBitmap(track: Track?, size:Int=600): Bitmap? {
 if (track == null || (track.pictureOffset == null && track.artworkUri == null)) return null
 val context = LocalContext.current.applicationContext
 val id = remember(track) { "${track.uri}:${track.modified}:${track.pictureOffset}:${track.pictureLength}:${track.artworkUri}" }
 return key(id, size) {
  val hit = remember { ArtworkLoader.cached(id, size) }
  hit ?: produceState<Bitmap?>(null) {
   value = withContext(Dispatchers.IO) { ArtworkLoader.load(context.contentResolver, context, track, id, size) }
  }.value
 }
}
@Composable fun ProfileAvatar(uri: String?,modifier: Modifier=Modifier) {
 val context=LocalContext.current.applicationContext
 val resolver=context.contentResolver
 val bitmap by produceState<Bitmap?>(null,uri) {
  value=if(uri.isNullOrBlank()) null else withContext(Dispatchers.IO) {
   ArtworkLoader.load(resolver,context,Track("avatar",uri,"","","",0,null,uri),"avatar:$uri")
  }
 }
 Box(modifier.clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF49404A),Color(0xFF252329)))),contentAlignment=Alignment.Center) {
  if(bitmap!=null) Image(bitmap!!.asImageBitmap(),"Local profile avatar",Modifier.fillMaxSize(),contentScale=ContentScale.Crop) else Glyph(Symbol.Person,Modifier.size(22.dp))
 }
}
@Composable fun CoverArt(track: Track?,modifier: Modifier=Modifier,cornerRadius: Dp=14.dp, pixels:Int=600) {
 CoverBitmap(rememberCoverBitmap(track,pixels), modifier, cornerRadius)
}
@Composable internal fun CoverBitmap(bitmap: Bitmap?, modifier: Modifier, cornerRadius: Dp) {
 Box(modifier.clip(RoundedCornerShape(cornerRadius)).background(com.sonora.ui.theme.SonoraTokens.SurfaceFlat),contentAlignment=Alignment.Center) {
  bitmap?.let {Image(it.asImageBitmap(),"Album artwork",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)} ?: run {
   val color=MaterialTheme.colorScheme.primary
   Canvas(Modifier.fillMaxSize().padding(20.dp)) {
    val r=size.minDimension*.34f
    drawCircle(color.copy(alpha=.14f),r)
    drawCircle(color.copy(alpha=.7f),r,style=Stroke(1.5.dp.toPx()))
    drawCircle(color.copy(alpha=.45f),r*.63f,style=Stroke(1.dp.toPx()))
    drawCircle(color,r*.12f)
   }
  }
 }
}

internal fun isHiResFlac(mime: String?, depth: Int?, rate: Int): Boolean =
    rate >= 96_000 && (depth ?: 0) >= 24 && when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        "audio/flac", "audio/x-flac", "application/flac" -> true
        else -> false
    }

internal val Track.isHiRes get() = isHiResFlac(mimeType, bitDepth, sampleRate)

@Composable internal fun HiResMark(modifier: Modifier = Modifier, mixed: Boolean = false) {
    val gold = com.sonora.ui.theme.SonoraTokens.Accent
    Column(modifier.clip(RoundedCornerShape(4.dp)).background(gold).padding(1.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Hi-Res", Modifier.background(Color(0xFF201A10)).padding(horizontal = 3.dp, vertical = 1.dp),
            color = gold, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.ExtraBold))
        Text(if (mixed) "MIX" else "AUDIO", color = Color.Black, style = MaterialTheme.typography.labelSmall.copy(
            fontSize = 7.sp, lineHeight = 9.sp, letterSpacing = .7.sp, fontWeight = FontWeight.Bold))
    }
}

enum class Symbol { Edit,Download,Share,Home,Wave,Star,Pin,Album,Chevron,More,Queue,Lyrics,Globe,Route,Library,Search,History,Person,SpeakerLow,SpeakerHigh, Play,Pause,Previous,Next,Close,Plus,Down,Back,Refresh,Info,Shuffle,Repeat,Folder,Sun,Sort,Grid,Lock,Palette }
@Composable fun Glyph(symbol: Symbol,modifier: Modifier=Modifier) {
 val color=LocalContentColor.current
 val morph = if(symbol == Symbol.Play || symbol == Symbol.Pause)
  androidx.compose.animation.core.animateFloatAsState(if(symbol == Symbol.Pause) 1f else 0f,
   androidx.compose.animation.core.tween(if(com.sonora.ui.theme.LocalReducedEffects.current) 0 else 165), label="play morph") else null
 Canvas(modifier.size(24.dp)) {
  val w=size.width;val h=size.height;val stroke=2.dp.toPx()
  fun line(x1: Float,y1: Float,x2: Float,y2: Float)=drawLine(color,Offset(w*x1,h*y1),Offset(w*x2,h*y2),stroke)
  fun triangle(left: Float,right: Float) {drawPath(Path().apply {moveTo(w*left,h*.2f);lineTo(w*right,h*.5f);lineTo(w*left,h*.8f);close()},color)}
  when(symbol) {
   Symbol.Home -> {drawPath(Path().apply {moveTo(w*.14f,h*.45f);lineTo(w*.5f,h*.16f);lineTo(w*.86f,h*.45f);lineTo(w*.78f,h*.45f);lineTo(w*.78f,h*.84f);lineTo(w*.57f,h*.84f);lineTo(w*.57f,h*.61f);lineTo(w*.43f,h*.61f);lineTo(w*.43f,h*.84f);lineTo(w*.22f,h*.84f);lineTo(w*.22f,h*.45f);close()},color,style=Stroke(stroke))}
   Symbol.Wave -> {listOf(.28f,.6f,.9f,.55f,.3f).forEachIndexed {i,v -> line(.15f+i*.17f,.5f-v*.4f,.15f+i*.17f,.5f+v*.4f)}}
   Symbol.Star -> {drawPath(Path().apply {repeat(10) {i -> val a=-Math.PI/2+i*Math.PI/5;val r=if(i%2==0) .41f else .19f;val x=w*(.5f+r*kotlin.math.cos(a).toFloat());val y=h*(.5f+r*kotlin.math.sin(a).toFloat());if(i==0) moveTo(x,y) else lineTo(x,y)};close()},color)}
   Symbol.Pin -> {line(.32f,.2f,.68f,.2f);line(.38f,.2f,.38f,.52f);line(.62f,.2f,.62f,.52f);line(.26f,.6f,.74f,.6f);line(.38f,.52f,.26f,.6f);line(.62f,.52f,.74f,.6f);line(.5f,.6f,.5f,.88f)}
   Symbol.Album -> {drawRect(color,Offset(w*.17f,h*.17f),androidx.compose.ui.geometry.Size(w*.66f,h*.66f),style=Stroke(stroke));drawCircle(color,w*.19f,style=Stroke(stroke));drawCircle(color,w*.035f)}
   Symbol.Grid -> {val s=w*.28f;val g=w*.12f;val o=w*.18f;listOf(Offset(o,o),Offset(o+s+g,o),Offset(o,o+s+g),Offset(o+s+g,o+s+g)).forEach{drawRect(color,it,androidx.compose.ui.geometry.Size(s,s))}}
   Symbol.Chevron -> {line(.35f,.2f,.65f,.5f);line(.65f,.5f,.35f,.8f)}
   Symbol.More -> {for(x in listOf(.25f,.5f,.75f)) drawCircle(color,stroke,Offset(w*x,h*.5f))}
   Symbol.Queue -> {for(y in listOf(.25f,.5f,.75f)) {line(.2f,y,.65f,y);drawCircle(color,stroke*.6f,Offset(w*.82f,h*y))}}
   Symbol.Lyrics -> {line(.2f,.2f,.8f,.2f);line(.2f,.2f,.2f,.75f);line(.8f,.2f,.8f,.75f);line(.2f,.75f,.4f,.75f);line(.4f,.75f,.4f,.9f);line(.4f,.9f,.58f,.75f);line(.58f,.75f,.8f,.75f);line(.32f,.4f,.68f,.4f);line(.32f,.56f,.6f,.56f)}
   Symbol.Globe -> {
    val rim = Stroke(stroke * .82f)
    drawCircle(color, w*.4f, style=rim)
    drawOval(color, Offset(w*.33f, h*.1f), androidx.compose.ui.geometry.Size(w*.34f,h*.8f), style=rim)
    line(.1f,.5f,.9f,.5f)
   }
   Symbol.Route -> {line(.15f,.2f,.85f,.2f);line(.15f,.2f,.15f,.65f);line(.85f,.2f,.85f,.65f);line(.15f,.65f,.35f,.65f);line(.65f,.65f,.85f,.65f);drawPath(Path().apply {moveTo(w*.5f,h*.5f);lineTo(w*.28f,h*.86f);lineTo(w*.72f,h*.86f);close()},color)}
   Symbol.Library -> {line(.2f,.2f,.2f,.8f);line(.4f,.2f,.4f,.8f);line(.6f,.2f,.8f,.8f)}
   Symbol.Search -> {drawCircle(color,w*.26f,Offset(w*.43f,h*.43f),style=Stroke(stroke));line(.63f,.63f,.86f,.86f)}
   Symbol.Sort -> {line(.18f,.28f,.82f,.28f);line(.28f,.5f,.72f,.5f);line(.38f,.72f,.62f,.72f)}
   Symbol.History -> {drawCircle(color,w*.34f,style=Stroke(stroke));line(.5f,.28f,.5f,.52f);line(.5f,.52f,.68f,.6f)}
   Symbol.Person -> {drawCircle(color,w*.13f,Offset(w*.5f,h*.32f),style=Stroke(stroke));drawArc(color,190f,160f,false,Offset(w*.2f,h*.53f),androidx.compose.ui.geometry.Size(w*.6f,h*.6f),style=Stroke(stroke))}
   Symbol.SpeakerLow,Symbol.SpeakerHigh -> {drawPath(Path().apply {moveTo(w*.15f,h*.4f);lineTo(w*.3f,h*.4f);lineTo(w*.5f,h*.23f);lineTo(w*.5f,h*.77f);lineTo(w*.3f,h*.6f);lineTo(w*.15f,h*.6f);close()},color);if(symbol==Symbol.SpeakerHigh) {drawArc(color,-55f,110f,false,Offset(w*.35f,h*.16f),androidx.compose.ui.geometry.Size(w*.55f,h*.68f),style=Stroke(stroke))}}

   Symbol.Play, Symbol.Pause -> {
    val t = requireNotNull(morph).value
    fun mix(a:Float,b:Float) = a + (b-a)*t
    fun segment(left:Float,right:Float,a:Float,b:Float) {
     drawPath(Path().apply {
      moveTo(left*w,a*h)
      lineTo(right*w,b*h)
      lineTo(right*w,(1f-b)*h)
      lineTo(left*w,(1f-a)*h)
      close()
     },color)
    }
    if (t == 0f) triangle(.3f,.8f) else {
     segment(mix(.3f,.24f),mix(.55f,.41f),.2f,mix(.35f,.2f))
     segment(mix(.55f,.59f),mix(.8f,.76f),mix(.35f,.2f),mix(.5f,.2f))
    }
   }
   Symbol.Next -> {triangle(.22f,.72f);line(.78f,.2f,.78f,.8f)}
   Symbol.Previous -> {triangle(.78f,.28f);line(.22f,.2f,.22f,.8f)}
   Symbol.Close -> {line(.25f,.25f,.75f,.75f);line(.75f,.25f,.25f,.75f)}
   Symbol.Plus -> {line(.5f,.2f,.5f,.8f);line(.2f,.5f,.8f,.5f)}
   Symbol.Edit -> {line(.22f,.7f,.72f,.2f);line(.72f,.2f,.82f,.3f);line(.82f,.3f,.32f,.8f);line(.32f,.8f,.17f,.83f);line(.17f,.83f,.22f,.7f);line(.6f,.32f,.7f,.42f)}
   Symbol.Download -> {line(.5f,.12f,.5f,.66f);line(.28f,.45f,.5f,.67f);line(.5f,.67f,.72f,.45f);line(.16f,.84f,.84f,.84f)}
   Symbol.Share -> {line(.2f,.5f,.78f,.21f);line(.2f,.5f,.78f,.79f);drawCircle(color,w*.13f,Offset(.2f*w,.5f*h));drawCircle(color,w*.13f,Offset(.78f*w,.21f*h));drawCircle(color,w*.13f,Offset(.78f*w,.79f*h))}
   Symbol.Down -> {line(.2f,.35f,.5f,.65f);line(.5f,.65f,.8f,.35f)}
   Symbol.Back -> {line(.6f,.2f,.3f,.5f);line(.3f,.5f,.6f,.8f)}
   Symbol.Refresh -> {drawArc(color,40f,280f,false,Offset(w*.2f,h*.2f),androidx.compose.ui.geometry.Size(w*.6f,h*.6f),style=Stroke(stroke));line(.8f,.22f,.8f,.5f);line(.8f,.5f,.56f,.5f)}
   Symbol.Info -> {drawCircle(color,w*.35f,style=Stroke(stroke));line(.5f,.43f,.5f,.69f);drawCircle(color,stroke*.6f,Offset(w*.5f,h*.3f))}
   Symbol.Shuffle -> {line(.18f,.25f,.8f,.75f);line(.18f,.75f,.8f,.25f);line(.6f,.25f,.8f,.25f);line(.8f,.25f,.8f,.45f);line(.6f,.75f,.8f,.75f);line(.8f,.75f,.8f,.55f)}
   Symbol.Repeat -> {line(.2f,.3f,.8f,.3f);line(.8f,.3f,.8f,.55f);line(.8f,.7f,.2f,.7f);line(.2f,.7f,.2f,.45f);line(.8f,.3f,.65f,.15f);line(.2f,.7f,.35f,.85f)}
   Symbol.Folder -> {drawPath(Path().apply {moveTo(w*.15f,h*.3f);lineTo(w*.42f,h*.3f);lineTo(w*.52f,h*.4f);lineTo(w*.85f,h*.4f);lineTo(w*.85f,h*.8f);lineTo(w*.15f,h*.8f);close()},color,style=Stroke(stroke))}
   Symbol.Lock -> {
    drawArc(color,180f,180f,false,Offset(w*.3f,h*.12f),androidx.compose.ui.geometry.Size(w*.4f,h*.44f),style=Stroke(stroke))
    drawRoundRect(color,Offset(w*.22f,h*.44f),androidx.compose.ui.geometry.Size(w*.56f,h*.4f),androidx.compose.ui.geometry.CornerRadius(w*.1f),style=Stroke(stroke))
    drawCircle(color,stroke*.6f,Offset(w*.5f,h*.64f))
   }
   Symbol.Palette -> {
    drawCircle(color,w*.36f,style=Stroke(stroke))
    drawCircle(color,stroke*.7f,Offset(w*.4f,h*.38f))
    drawCircle(color,stroke*.7f,Offset(w*.6f,h*.38f))
    drawCircle(color,stroke*.7f,Offset(w*.5f,h*.56f))
   }
   Symbol.Sun -> {drawCircle(color,w*.2f,style=Stroke(stroke));repeat(8) {val a=it*Math.PI/4;line(.5f+.32f*kotlin.math.cos(a).toFloat(),.5f+.32f*kotlin.math.sin(a).toFloat(),.5f+.43f*kotlin.math.cos(a).toFloat(),.5f+.43f*kotlin.math.sin(a).toFloat())}}
  }
 }
}
@Composable fun SymbolButton(symbol: Symbol,label: String,onClick: ()->Unit,enabled: Boolean=true) {
 IconButton(onClick,enabled=enabled,modifier=Modifier.semantics {contentDescription=label}) {Glyph(symbol)}
}
@Composable fun FormatBadge(text: String) {
 Surface(color=MaterialTheme.colorScheme.surfaceVariant,shape=RoundedCornerShape(8.dp)) {
  Text(text,Modifier.padding(horizontal=10.dp,vertical=6.dp),style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.primary)
 }
}
fun Track.formatLabel(): String = buildList {
 add(if(mimeType?.contains("flac")==true) "FLAC" else mimeType?.substringAfter('/')?.uppercase() ?: "AUDIO")
 bitDepth?.let {add("$it-bit")};if(sampleRate>0) add("${rateLabel(sampleRate)} kHz")
}.joinToString(" · ")
@OptIn(ExperimentalHazeApi::class)
@Composable fun GlassSurface(modifier: Modifier=Modifier,onClick: (() -> Unit)?=null,shape: RoundedCornerShape=GlassTokens.panel,hazeState: HazeState?=null,content: @Composable ()->Unit) {
 val interactionSource = remember { MutableInteractionSource() }
 val base = if (onClick != null) modifier.liquidPress(interactionSource) else modifier
 val glass = base.liquidGlass(shape, GlassTokens.fill, hazeState)
 val color = MaterialTheme.colorScheme.onSurface
 if (onClick == null) Surface(glass, shape, Color.Transparent, contentColor = color, content = content)
 else Surface(onClick, glass, shape = shape, color = Color.Transparent, contentColor = color, interactionSource = interactionSource, content = content)
}
fun rateLabel(rate: Int): String=if(rate%1000==0) "${rate/1000}" else java.math.BigDecimal(rate).divide(java.math.BigDecimal(1000)).stripTrailingZeros().toPlainString()
fun time(ms: Long): String = java.lang.String.format(java.util.Locale.ROOT,"%d:%02d",ms.coerceAtLeast(0)/60000,ms.coerceAtLeast(0)/1000%60)
private fun encoding(value: String?): String=when(value) {"21"->"PCM 24 packed";"22"->"PCM I32";null->"Unknown";else->value}

@Composable fun SignalPathCard(signal: AudioSignalPathDiagnostics,backend: OutputBackend,onBackend: (OutputBackend)->Unit) {
 Surface(color=MaterialTheme.colorScheme.surfaceContainer,shape=RoundedCornerShape(20.dp)) {
  Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
   Text("Signal path",style=MaterialTheme.typography.titleLarge)
   val source=signal.source
   PathStage("01  SOURCE",if(source!=null) "${source.mimeType?.substringAfter('/')?.uppercase() ?: "Audio"} · ${source.bitsPerSample?.let {"$it-bit"} ?: "Unknown depth"} / ${source.sampleRate.takeIf {it>0} ?: "Unknown"} Hz / ${source.channels}ch" else "No source open")
   HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
   val client=signal.clientStream
   PathStage("02  ENGINE / CLIENT STREAM","${client.backend.ifBlank {"Not opened"}}\nRequested: ${client.requestedRate ?: "Unknown"} Hz · ${encoding(client.requestedEncoding)}\nActual client: ${client.actualRate ?: "Unknown"} Hz · ${encoding(client.actualEncoding)}\nSharing: ${client.sharingMode ?: "Not reported"}")
   HorizontalDivider(color=MaterialTheme.colorScheme.outlineVariant)
   val route=signal.platformRoute
   PathStage("03  PLATFORM / HAL","Available: ${route.devices.joinToString {it.name}.ifBlank {"Unknown"}}\nPrimary rate hint: ${route.primaryRateHint ?: "Unknown"} Hz\nReported hardware: ${route.reportedHardwareRate?.takeIf {it>0} ?: "Unknown"} Hz · ${encoding(route.reportedHardwareFormat)}\nPhysical endpoint: not measured")
   Text("XRuns: ${signal.xrunCount ?: "Not reported"} · Starvations: ${signal.starvationCount}\nDecode errors: ${signal.decodeErrorCount}",style=MaterialTheme.typography.labelSmall)
   signal.fallbackReason?.takeIf {it!="none" && it.isNotBlank()}?.let {Text(it,style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.secondary)}
   Text("Native output",style=MaterialTheme.typography.labelMedium)
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
    FilterChip(backend==OutputBackend.Auto,{onBackend(OutputBackend.Auto)},label={Text("Auto")})
    FilterChip(backend==OutputBackend.AAudio,{onBackend(OutputBackend.AAudio)},label={Text("AAudio (Oboe)")})
    FilterChip(backend==OutputBackend.DirectPcm,{onBackend(OutputBackend.DirectPcm)},label={Text("Direct PCM")})
   }
   Text("Stream configuration does not verify the physical output or bit-perfect playback.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.onSurfaceVariant)
  }
 }
}
@Composable private fun PathStage(label: String,value: String) {
 Column(verticalArrangement=Arrangement.spacedBy(5.dp)) {
  Text(label,style=MaterialTheme.typography.labelSmall,color=MaterialTheme.colorScheme.secondary)
  Text(value,style=MaterialTheme.typography.bodyMedium)
 }
}
