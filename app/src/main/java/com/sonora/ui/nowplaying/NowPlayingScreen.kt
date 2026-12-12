package com.sonora.ui.nowplaying

import android.media.AudioManager
import android.content.Context
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.data.*
import com.sonora.playback.PlaybackState
import com.sonora.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun NowPlayingScreen(p: PlaybackState,track: Track?,signal: AudioSignalPathDiagnostics,backend: OutputBackend,
 liked: Boolean,onFavorite: ()->Unit,onMore: ()->Unit,onClose: ()->Unit,onToggle: ()->Unit,onSeek: (Long)->Unit,
 onNext: ()->Unit,onPrevious: ()->Unit,onRepeat: ()->Unit,onShuffle: ()->Unit,onBackend: (OutputBackend)->Unit,onQueue: (Int)->Unit) {
 val bitmap=rememberCoverBitmap(track)
 val tint by produceState(Color(0xFF29252E),bitmap) {
  value=withContext(Dispatchers.Default) {
   if(bitmap==null) Color(0xFF29252E) else {
    var r=0L;var g=0L;var b=0L;var n=0
    for(y in 0 until bitmap.height step maxOf(1,bitmap.height/24)) for(x in 0 until bitmap.width step maxOf(1,bitmap.width/24)) {
     val pixel=bitmap.getPixel(x,y);r+=(pixel ushr 16) and 255;g+=(pixel ushr 8) and 255;b+=pixel and 255;n++
    }
    Color((r/n/255f*.42f).coerceIn(.035f,.4f),(g/n/255f*.42f).coerceIn(.035f,.4f),(b/n/255f*.42f).coerceIn(.035f,.4f))
   }
  }
 }
 var section by remember {mutableIntStateOf(0)}
 var seeking by remember(p.currentId) {mutableStateOf<Float?>(null)}
 val lines=remember(track?.lyrics) {LrcParser.parse(track?.lyrics.orEmpty())}
 val lyricPosition=p.positionMs+(if(track!=null && track.sampleRate>0) track.startFrame*1000/track.sampleRate else 0)
 val active=LrcParser.activeIndex(lines,lyricPosition)
 val white=Color(0xFFF9F8FC);val muted=white.copy(alpha=.65f)
 CompositionLocalProvider(LocalContentColor provides white) {
 Box(Modifier.fillMaxSize().background(tint)) {
  bitmap?.let {Image(it.asImageBitmap(),null,Modifier.fillMaxSize().blur(70.dp),contentScale=ContentScale.Crop)}
  Box(Modifier.fillMaxSize().background(tint.copy(alpha=.78f)))
  Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
   Box(Modifier.fillMaxWidth().heightIn(min=340.dp,max=520.dp).aspectRatio(.95f)) {
    bitmap?.let {Image(it.asImageBitmap(),"Album artwork",Modifier.fillMaxSize(),contentScale=ContentScale.Crop)} ?: CoverArt(track,Modifier.fillMaxSize())
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha=.25f),Color.Transparent,tint.copy(alpha=.12f),tint))))
    Column(Modifier.fillMaxWidth().safeDrawingPadding().padding(top=8.dp),horizontalAlignment=Alignment.CenterHorizontally) {
     Box(Modifier.width(36.dp).height(4.dp).clip(CircleShape).background(white.copy(alpha=.45f)).clickable(onClick=onClose))
     Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
      SymbolButton(Symbol.Down,"Close Now Playing",onClose)
      Text("Playing from ${p.album.ifBlank {"Local collection"}}",Modifier.weight(1f),style=MaterialTheme.typography.labelMedium,maxLines=1,color=white)
      SymbolButton(Symbol.More,"Track options",onMore)
     }
    }
   }
   Column(Modifier.fillMaxWidth().padding(horizontal=26.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
    val source=signal.source
    val format=if(source!=null && source.sampleRate>0) buildList {
     add(source.mimeType?.substringAfter('/')?.uppercase() ?: "Audio");source.bitsPerSample?.let {add("$it-bit")};add("${rateLabel(source.sampleRate)} kHz")
     track?.bitrate?.let {add("$it kbps")};add(when(source.channels) {1->"Mono";2->"Stereo";else->"${source.channels}ch"})
    }.joinToString(" · ") else track?.formatLabel() ?: "Format unavailable"
    Text(format,Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
     Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
      Text(p.title,style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.Bold,color=white)
      Text(p.artist,style=MaterialTheme.typography.titleMedium,color=muted)
     }
     Surface(shape=CircleShape,color=white.copy(alpha=.10f)) {CompositionLocalProvider(LocalContentColor provides if(liked) Color(0xFFFF6A85) else white) {SymbolButton(Symbol.Heart,if(liked) "Remove from liked music" else "Like track",onFavorite)}}
    }
    Column {
     Slider(value=seeking ?: p.positionMs.toFloat().coerceIn(0f,p.durationMs.coerceAtLeast(1).toFloat()),
      onValueChange={seeking=it},onValueChangeFinished={seeking?.let {onSeek(it.toLong())};seeking=null},
      valueRange=0f..p.durationMs.coerceAtLeast(1).toFloat(),enabled=p.durationMs>0,
      colors=SliderDefaults.colors(thumbColor=white,activeTrackColor=white,inactiveTrackColor=white.copy(alpha=.2f)))
     Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.SpaceBetween) {
      Text(time(seeking?.toLong() ?: p.positionMs),style=MaterialTheme.typography.labelSmall,color=muted)
      TextButton({section=2}) {Glyph(Symbol.Route,Modifier.size(16.dp));Spacer(Modifier.width(5.dp));Text("Signal Path",style=MaterialTheme.typography.labelSmall,color=white)}
      Text("-${time((p.durationMs-(seeking?.toLong() ?: p.positionMs)).coerceAtLeast(0))}",style=MaterialTheme.typography.labelSmall,color=muted)
     }
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
     CompositionLocalProvider(LocalContentColor provides if(p.shuffle) Color(0xFFFF8BA0) else muted) {SymbolButton(Symbol.Shuffle,"Toggle shuffle",onShuffle)}
     IconButton(onPrevious,Modifier.size(58.dp).semantics {contentDescription="Previous track"}) {Glyph(Symbol.Previous,Modifier.size(34.dp))}
     IconButton(onToggle,Modifier.size(80.dp).semantics {contentDescription=if(p.playing) "Pause playback" else "Start playback"}) {Glyph(if(p.playing) Symbol.Pause else Symbol.Play,Modifier.size(54.dp))}
     IconButton(onNext,Modifier.size(58.dp).semantics {contentDescription="Next track"}) {Glyph(Symbol.Next,Modifier.size(34.dp))}
     CompositionLocalProvider(LocalContentColor provides if(p.repeatMode>0) Color(0xFFFF8BA0) else muted) {Column(horizontalAlignment=Alignment.CenterHorizontally) {SymbolButton(Symbol.Repeat,"Repeat mode ${p.repeatMode}",onRepeat);if(p.repeatMode==1) Text("1",style=MaterialTheme.typography.labelSmall)}}
    }
    HardwareVolume(white)
    Row(Modifier.fillMaxWidth().padding(top=4.dp),horizontalArrangement=Arrangement.SpaceEvenly) {
     SymbolButton(Symbol.Lyrics,"Synchronized lyrics",{section=1})
     SymbolButton(Symbol.Route,"Output route and signal path",{section=2})
     SymbolButton(Symbol.Queue,"Up Next queue",{section=3})
    }
    val device=signal.platformRoute.devices.find {it.id==signal.clientStream.routedDeviceId}
    Text(device?.name ?: "Output route not reported",Modifier.align(Alignment.CenterHorizontally),style=MaterialTheme.typography.labelSmall,color=muted)
    if(p.buffering) LinearProgressIndicator(Modifier.fillMaxWidth())
    p.error?.let {Text(it,color=Color(0xFFFFA4A4))}
    Spacer(Modifier.height(32.dp))
   }
  }
 }
 }
 if(section==2) SignalPathSheet(signal,backend,onBackend,{section=0})
 if(section==1 || section==3) ModalBottomSheet(onDismissRequest={section=0},containerColor=MaterialTheme.colorScheme.background) {
  Column(Modifier.fillMaxWidth().heightIn(max=650.dp).verticalScroll(rememberScrollState()).padding(24.dp),verticalArrangement=Arrangement.spacedBy(18.dp)) {
   Text(if(section==1) "Lyrics" else "Up Next",style=MaterialTheme.typography.headlineMedium)
   if(section==1) {
    if(lines.isEmpty()) Text(track?.lyrics?.takeIf {it.isNotBlank()} ?: "No local lyrics found.",color=MaterialTheme.colorScheme.onSurfaceVariant)
    lines.forEachIndexed {i,line -> Text(line.text,style=MaterialTheme.typography.headlineMedium,color=if(i==active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha=.6f))}
   } else p.queue.forEachIndexed {i,t -> TextButton({onQueue(i)},Modifier.fillMaxWidth()) {Text("${i+1}. ${t.title}",Modifier.weight(1f))}}
   Spacer(Modifier.height(24.dp))
  }
 }
}

@Composable private fun HardwareVolume(color: Color) {
 val manager=LocalContext.current.getSystemService(Context.AUDIO_SERVICE) as AudioManager
 var value by remember {mutableFloatStateOf(manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat())}
 val max=manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
 var dragging by remember {mutableStateOf(false)}
 LaunchedEffect(manager) {while(true) {if(!dragging) value=manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat();delay(500)}}
 Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
  Glyph(Symbol.SpeakerLow,Modifier.size(18.dp))
  Slider(value.coerceIn(0f,max.toFloat()),{value=it;dragging=true},Modifier.weight(1f),valueRange=0f..max.toFloat(),onValueChangeFinished={manager.setStreamVolume(AudioManager.STREAM_MUSIC,value.toInt(),0);dragging=false},colors=SliderDefaults.colors(thumbColor=color,activeTrackColor=color.copy(alpha=.65f),inactiveTrackColor=color.copy(alpha=.16f)))
  Glyph(Symbol.SpeakerHigh,Modifier.size(18.dp))
 }
}
