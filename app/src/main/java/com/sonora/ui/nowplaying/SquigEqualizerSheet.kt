package com.sonora.ui.nowplaying

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.core.audio.Shape
import kotlinx.coroutines.*
import java.util.Locale

private fun Double.label() = String.format(Locale.ROOT,"%.2f",this)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SquigEqualizerSheet(signal:AudioSignalPathDiagnostics, close:()->Unit) {
    val context=LocalContext.current
    val store=remember { EqProfiles(context) }
    val scope=rememberCoroutineScope()
    val route=signal.platformRoute.profile?.eqRoute
    val rate=signal.clientStream.actualRate ?: 48000
    val ready=route!=null && signal.pipeline!=null && signal.clientStream.actualRate!=null && signal.clientStream.streamState!="Closed"
    val locked=signal.platformRoute.settings?.locked!=false
    var tab by remember { mutableIntStateOf(2) }
    var search by remember { mutableStateOf("") }
    var brand by remember { mutableStateOf("") }
    val library=remember { mutableStateListOf<Measurement>() }
    var input by remember { mutableStateOf<Measurement?>(null) }
    var target by remember { mutableStateOf<Measurement?>(null) }
    var choice by remember(route) { mutableStateOf(EqSelection()) }
    var guard by remember { mutableDoubleStateOf(2.5) }
    var margin by remember { mutableDoubleStateOf(1.0) }
    var review by remember(route,rate,input,target,guard,margin) { mutableStateOf<Equalizer?>(null) }
    var status by remember(route) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember(route) { mutableStateOf(false) }
    val eq=review ?: choice.eq
    val response by produceState<EqResponse?>(null,eq,rate) {
        value=null
        value=withContext(Dispatchers.Default) { eq.prepare(rate) }
    }
    LaunchedEffect(route) {
        if(route!=null) choice=withContext(Dispatchers.IO) { store.load(route) }
        loaded=true
    }
    fun job(block:suspend ()->Unit) {
        scope.launch {
            busy=true
            status=""
            try { block() } catch(e:CancellationException) { throw e }
            catch(e:Exception) { status=e.message ?: "Could not complete operation" }
            finally { busy=false }
        }
    }
    var kind by remember { mutableStateOf("") }
    val picker=rememberLauncherForActivityResult(OpenDocument()) { uri ->
        if(uri!=null) job {
            val data=withContext(Dispatchers.IO) {
                val resolver=context.contentResolver
                val name=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                    if(it.moveToFirst()) it.getString(0) else null
                } ?: ""
                val buffer=CharArray(524289)
                var length=0
                checkNotNull(resolver.openInputStream(uri)).bufferedReader().use { reader ->
                    while(length<buffer.size) {
                        val n=reader.read(buffer,length,buffer.size-length)
                        if(n<=0) break
                        length+=n
                    }
                }
                require(length<buffer.size) { "Limit 512 Ki characters" }
                val text=String(buffer,0,length)
                if(kind=="APO") Equalizer.parse(text) else Measurement.parse(name,text)
            }
            review=null
            if(data is Equalizer) choice=choice.copy(eq=data)
            if(data is Measurement) {
                if(kind=="Target") target=data else {
                    library+=data
                    input=data
                    brand=data.brand
                }
            }
            tab=2
            status="Imported $kind · review before saving"
        }
    }
    fun pick(type:String) { kind=type; picker.launch(arrayOf("*/*")) }
    val export=rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        if(uri!=null && route!=null) job {
            withContext(Dispatchers.IO) {
                val saved=store.load(route)
                val text="# Profile "+saved.slot+" · enabled="+saved.enabled+" · $rate Hz\n"+saved.eq.copy(preamp=saved.eq.prepare(rate).trim).apo()
                checkNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(text) }
            }
            status="Saved APO file"
        }
    }
    ModalBottomSheet(onDismissRequest=close,sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=Color(0xFF111113)) {
        Column(Modifier.fillMaxWidth().padding(horizontal=18.dp).imePadding(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("AutoEQ Studio",style=MaterialTheme.typography.headlineMedium)
            Text(if(ready) signal.outputName()+" · $rate Hz" else "Preview · $rate Hz · Play native FLAC to save",style=MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                listOf("Brands","Models","Equalizer").forEachIndexed { i,label -> FilterChip(tab==i,{tab=i},{Text(label)}) }
            }
            if(busy || !loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotEmpty()) Text(status,color=MaterialTheme.colorScheme.primary,maxLines=3)
            key(tab) {
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()).padding(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(tab!=2) {
                        Text("Your imports · this session",style=MaterialTheme.typography.titleMedium)
                        Text("CSV or TXT · Hz,dB or Hz,Left dB,Right dB · include 1 kHz")
                        Button({pick("Measurement")},enabled=!busy) { Text("Import measurement") }
                        if(tab==0) {
                            OutlinedTextField(search,{search=it},label={Text("Search brands")})
                            library.map { it.brand }.distinct().sorted().filter { it.contains(search,true) }.forEach { b ->
                                TextButton({ brand=b; tab=1 }) { Text(b) }
                            }
                        } else {
                            Text(brand.ifBlank { "All models" })
                            library.filter { brand.isBlank() || it.brand==brand }.forEach { m ->
                                TextButton({input=m; tab=2}) { Text(m.model+" · "+m.coverage+" · "+(m.metadata["source"] ?: m.file)+" · "+(m.metadata["license"] ?: "Personal import")) }
                            }
                        }
                    } else {
                        response?.let { Plot(input,target,it) }
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                            for(type in listOf("Measurement","Target","APO")) OutlinedButton({pick(type)},enabled=!busy) { Text("+ $type") }
                            if(target!=null) TextButton({target=null}) { Text("Use flat") }
                        }
                        input?.let { m ->
                            Text("AutoEQ v1 · "+m.model+" → "+(target?.model ?: "Flat")+" · 1 kHz reference")
                            Text("Up to 10 peaks · ±15 dB · Q 0.7–6 · fit and seal affect the result",style=MaterialTheme.typography.bodySmall)
                            SliderField("Boost cap above 10 kHz",guard,0f..6f) { guard=it }
                            SliderField("Headroom margin",margin,0f..6f) { margin=it }
                            Button({
                                val selected=target
                                val cap=guard
                                val extra=margin
                                job {
                                    val result=withContext(Dispatchers.Default) { autoEq(m,selected,rate,cap,extra) }
                                    if(input==m && guard==cap && target==selected && margin==extra) review=result
                                }
                            },enabled=!busy) { Text("Preview AutoEQ") }
                        }
                        if(review!=null) {
                            Text("Proposed · preamp "+eq.preamp.label()+" dB")
                            eq.filters.forEach { Text(it.hz.label()+" Hz · "+it.db.label()+" dB · Q "+it.q.label()) }
                            Row {
                                Button({choice=choice.copy(eq=eq); review=null}) { Text("Use in editor") }
                                TextButton({review=null}) { Text("Discard") }
                            }
                        } else {
                            if(locked && ready) Text("Turn off Pure FLAC in Signal Path to use EQ.")
                            Row(verticalAlignment=Alignment.CenterVertically) {
                                Text("Profile",Modifier.weight(1f))
                                for(i in 1..3) FilterChip(choice.slot==i,{
                                    if(route!=null) job { choice=withContext(Dispatchers.IO) {store.load(route,i)} }
                                },{Text(" $i ")},enabled=ready && !busy)
                                Switch(choice.enabled,{choice=choice.copy(enabled=it)},enabled=ready && !locked)
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                Button({ if(route!=null) job {
                                    val snapshot=choice
                                    check(withContext(Dispatchers.IO) { store.save(route,snapshot) }) { "Could not persist profile" }
                                    status=if(snapshot.enabled) "Saved · EQ enabled" else "Saved · EQ off"
                                } },enabled=loaded && ready && !busy && !locked) { Text("Save profile") }
                                OutlinedButton({export.launch("SONORA-EQ.txt")},enabled=ready && !busy) { Text("Export saved") }
                            }
                            if(ready && !locked && signal.platformRoute.eqSlot!=null) CompareButton()
                            SliderField("Preamp",choice.eq.preamp,-30f..0f) { choice=choice.copy(eq=choice.eq.copy(preamp=it)) }
                            Text("15 bands max · PK peak · LSC low shelf · HSC high shelf",style=MaterialTheme.typography.bodySmall)
                            eq.filters.forEachIndexed { i,f ->
                                BandEditor(i,f,rate) { updated ->
                                    val list=eq.filters.toMutableList()
                                    if(updated==null) list.removeAt(i) else list[i]=updated
                                    choice=choice.copy(eq=eq.copy(filters=list))
                                }
                            }
                            OutlinedButton({choice=choice.copy(eq=eq.copy(filters=eq.filters+Filter()))},enabled=eq.filters.size<15) { Text("Add filter") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SliderField(label:String, value:Double, range:ClosedFloatingPointRange<Float>, change:(Double)->Unit) {
    Text(label+" · "+value.label()+" dB",style=MaterialTheme.typography.labelLarge)
    Slider(value.toFloat(),{change(it.toDouble())},Modifier.semantics { contentDescription=label },valueRange=range)
}

@Composable
private fun CompareButton() {
    var held by remember { mutableStateOf(false) }
    fun hold(value:Boolean) { held=value; EqProfiles.compare(value) }
    DisposableEffect(Unit) { onDispose { EqProfiles.compare(false) } }
    Text(if(held) "Bypassed" else "Hold to bypass · estimated level match",
        Modifier.fillMaxWidth().background(Color(0xFF29292C),RoundedCornerShape(20.dp))
            .semantics { onClick("Toggle bypass") { hold(!held); true } }
            .pointerInput(Unit) { detectTapGestures(onPress={ hold(true); try { tryAwaitRelease() } finally { hold(false) } }) }
            .padding(16.dp))
}

@Composable
private fun BandEditor(index:Int,f:Filter,rate:Int,update:(Filter?)->Unit) {
    Column(Modifier.fillMaxWidth().background(Color(0xFF1C1C1E),RoundedCornerShape(18.dp)).padding(12.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text("Band "+(index+1),Modifier.weight(1f))
            Switch(f.enabled,{ update(f.copy(enabled=it)) })
            TextButton({update(null)}) { Text("Remove") }
        }
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            Shape.entries.forEach { s -> FilterChip(f.shape==s,{update(f.copy(shape=s))},{Text(s.name)}) }
        }
        var fields by remember(f) { mutableStateOf(listOf(f.hz.toString(),f.db.toString(),f.q.toString())) }
        val next=runCatching { f.copy(hz=fields[0].toDouble(),db=fields[1].toDouble(),q=fields[2].toDouble()) }
        Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            listOf("Hz","dB","Q").forEachIndexed { i,name ->
                OutlinedTextField(fields[i],{ v -> fields=fields.toMutableList().apply { set(i,v) } },
                    Modifier.weight(1f),singleLine=true,label={Text(name)},isError=next.isFailure)
            }
        }
        if(next.isFailure) Text("20-20000 Hz, -15 to 15 dB, Q 0.1-16")
        else if(next.getOrThrow()!=f) Button({update(next.getOrThrow())}) { Text("Apply band") }
        if(f.hz*2>=rate) Text("Disabled · frequency must be below "+rate/2+" Hz")
    }
}

@Composable
private fun Plot(input:Measurement?,target:Measurement?,response:EqResponse) {
    val data=remember(input) { input?.grid() }
    val goal=remember(target) { target?.grid() }
    val reduced = com.sonora.ui.theme.LocalReducedEffects.current
    val curve = remember(response) { DoubleArray(frequencies.size) { i ->
        if (frequencies[i]*2 < response.rate) response.db(frequencies[i]) else 0.0
    } }
    val displayed = remember(response.rate) { curve.copyOf() }
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(curve, reduced) {
        val from = displayed.copyOf()
        if (reduced) {
            curve.copyInto(displayed)
            frame++
        } else if (!from.contentEquals(curve)) {
            androidx.compose.animation.core.animate(0f, 1f, animationSpec = androidx.compose.animation.core.tween(200)) { t, _ ->
                for (i in displayed.indices) displayed[i] = from[i] + t * (curve[i] - from[i])
                frame++
            }
        }
    }
    val prediction=Color(0xFF2059BF)
    val summary=(input?.let { it.file+" · "+it.coverage+" · "+it.points.first().hz.label()+"–"+it.points.last().hz.label()+" Hz" } ?: "Filter response")+
        " · "+response.stages.size+" active bands · effective preamp "+response.trim.label()+" dB"
    Text(summary,style=MaterialTheme.typography.bodySmall)
    Box(Modifier.fillMaxWidth().height(208.dp).graphicsLayer { clip=true }.background(Color(0xFFF9FAFC)).semantics { contentDescription=summary }.drawWithCache {
        val curves=mutableListOf<Pair<Path,Color>>()
        fun line(color:Color,point:(Int)->Double?) {
            val path=Path()
            var start=true
            for(i in frequencies.indices) {
                val v=point(i)
                if(v==null) { start=true; continue }
                val x=size.width*i/511f
                val y=size.height*(.5f-v.toFloat()/30f)
                if(start) path.moveTo(x,y) else path.lineTo(x,y)
                start=false
            }
            curves+=path to color
        }
        if(data!=null) {
            line(Color(0xFFE89E42)) { data[it]?.left }
            line(Color(0xFF008B7B)) { data[it]?.right }
        }
        line(Color(0xFF727781)) { if(goal==null) 0.0 else goal[it]?.mean() }
        frame
        line(prediction) { i -> if(frequencies[i]*2>=response.rate || data!=null && data[i]==null) null else (data?.get(i)?.mean() ?: 0.0)+displayed[i] }
        val missing=frequencies.indices.filter { data!=null && data[it]==null || frequencies[it]*2>=response.rate }
        val stroke=Stroke(1.6.dp.toPx())
        onDrawBehind {
            for(i in 0..3) {
                val x=size.width*i/3
                val y=size.height*i/3
                drawLine(Color(0xFFD2D6DE),Offset(x,0f),Offset(x,size.height))
                drawLine(Color(0xFFD2D6DE),Offset(0f,y),Offset(size.width,y))
            }
            for(i in missing) {
                val x=size.width*i/511
                drawLine(Color(0xFFD2D6DE),Offset(x,0f),Offset(x,size.height),size.width/511)
            }
            curves.forEach { (path,color) -> drawPath(path,color,style=stroke) }
        }
    })
    Text("20 Hz      ·      200 Hz      ·      2 kHz      ·      20 kHz     ±15 dB",style=MaterialTheme.typography.labelSmall)
    Text("Amber L · Teal R · Gray target · Blue prediction before trim · Log interpolation · Gray gaps unavailable",style=MaterialTheme.typography.bodySmall)
}
