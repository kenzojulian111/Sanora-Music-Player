package com.sonora.ui.nowplaying

import com.sonora.ui.glass.*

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
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.sonora.playback.openBackend
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.core.audio.Shape
import kotlinx.coroutines.*

private fun Double.eqLabel(): String = eqGraphNumber(this)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SquigEqualizerSheet(signal:AudioSignalPathDiagnostics, close:()->Unit) {
    val context=LocalContext.current
    val store=remember(context) { RouteEqProfiles(context) }
    val scope=rememberCoroutineScope()
    val profile = signal.platformRoute.profile?.takeIf { it.deviceId == signal.routeId() && it.eqRoute != null }
    val route = profile?.eqRoute
    val rate = signal.clientStream.actualRate?.takeIf { it > 0 } ?: 48000
    // The Media3 fallback engine never publishes a native pipeline snapshot,
    // so requiring one permanently locked EQ saving for streamed songs. The
    // sheet only needs the live rate (from the client stream) to prepare DSP.
    val ready = profile != null && signal.openBackend() != null
    val locked=signal.platformRoute.settings?.locked!=false
    var tab by remember { mutableIntStateOf(2) }
    var selected by remember(route) { mutableIntStateOf(0) }
    var expanded by remember { mutableStateOf(false) }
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
    // The exact headroom scan is expensive. Only run it for settled values, never on every drag frame.
    val trim by produceState<Double?>(null, eq, rate) {
        value = null
        delay(180)
        value = withContext(Dispatchers.Default) { eq.prepare(rate).trim }
    }
    LaunchedEffect(route) {
        if (profile != null) choice = withContext(Dispatchers.IO) { store.load(profile) }
        loaded = true
    }
    fun edit(value: Equalizer, index: Int = 0) {
        selected = index.coerceIn(0, value.filters.lastIndex.coerceAtLeast(0))
        choice = choice.copy(eq = value)
        status = ""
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
            if(data is Equalizer) edit(data)
            if(data is Measurement) {
                if(kind=="Target") target=data else {
                    library+=data
                    input=data
                    brand=""
                }
            }
            tab=2
            status="Imported $kind · review before saving"
        }
    }
    fun pick(type:String) { kind=type; picker.launch(arrayOf("*/*")) }
    val export=rememberLauncherForActivityResult(CreateDocument("text/plain")) { uri ->
        if(uri!=null && profile!=null) job {
            withContext(Dispatchers.IO) {
                val saved=store.load(profile)
                val text="# Profile "+saved.slot+" · enabled="+saved.enabled+" · $rate Hz\n"+saved.eq.copy(preamp=saved.eq.prepare(rate).trim).apo()
                checkNotNull(context.contentResolver.openOutputStream(uri,"wt")).bufferedWriter().use { it.write(text) }
            }
            status="Saved APO file"
        }
    }
    GlassModalSheet(close) {
        Column(Modifier.fillMaxWidth().padding(horizontal=18.dp).imePadding(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text("EQ Advanced",style=MaterialTheme.typography.headlineMedium)
            Text(if(ready) signal.outputName()+" · $rate Hz" else "Preview · $rate Hz · Play native FLAC to save",style=MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                listOf("Brands","Models","Equalizer").forEachIndexed { i,label -> FilterChip(tab==i,{tab=i},{Text(label)}) }
            }
            if(busy || !loaded) LinearProgressIndicator(Modifier.fillMaxWidth())
            if(status.isNotEmpty()) Text(status,color=MaterialTheme.colorScheme.primary,maxLines=3)
            key(tab) {
                Column(Modifier.weight(1f,false).verticalScroll(rememberScrollState()).padding(bottom=24.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    if(tab!=2) {
                        EqCatalog(tab, brand, profile, { brand = it; tab = 1 },
                            onMeasurement = { measurement ->
                                input = measurement
                                review = null
                                tab = 2
                            }) { preset, name ->
                            review = null
                            input = null
                            target = null
                            edit(preset)
                            status = "$name · review before saving"
                            tab = 2
                        }
                        if (library.isNotEmpty()) {
                            Text("Your measurements", style = MaterialTheme.typography.labelMedium)
                            library.forEach { m ->
                                TextButton({ input=m; review=null; tab=2 }) { Text(m.model+" · "+m.coverage+" · "+(m.metadata["source"] ?: m.file)) }
                            }
                        }
                        TextButton({pick("Measurement")}, enabled=!busy) { Text("+ Measurement") }
                    } else {
                        EqGraph(input, target, eq, rate, selected, review == null && loaded && !busy,
                            onSelect = { selected = it }, onChange = ::edit)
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
                            Text("Proposed · preamp "+eq.preamp.eqLabel()+" dB")
                            eq.filters.forEach { Text(it.hz.eqLabel()+" Hz · "+it.db.eqLabel()+" dB · Q "+it.q.eqLabel()) }
                            Row {
                                Button({edit(eq); review=null}) { Text("Use in editor") }
                                TextButton({review=null}) { Text("Discard") }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                TextButton({ expanded = !expanded }, Modifier.weight(1f)) {
                                    Text(if (expanded) "Hide precision" else "Precision")
                                }
                                TextButton({
                                    edit(eq.copy(filters = eq.filters + Filter()), eq.filters.size)
                                    expanded = true
                                }, enabled = eq.filters.size < 15 && loaded && !busy) { Text("Add filter") }
                                TextButton({ edit(Equalizer()) }, enabled = loaded && !busy) { Text("Reset") }
                            }
                            if (expanded) {
                                val band = eq.filters.getOrNull(selected)
                                if (band == null) Text("Double-tap the graph or add a filter to edit a band.")
                                else BandEditor(selected, band, rate) { updated ->
                                    val filters = eq.filters.toMutableList()
                                    if (updated == null) filters.removeAt(selected) else filters[selected] = updated
                                    edit(eq.copy(filters = filters), selected)
                                }
                            }
                            SliderField("Preamp", eq.preamp, minOf(-30f, eq.preamp.toFloat())..0f) {
                                edit(eq.copy(preamp = it), selected)
                            }
                            Text("Effective preamp · " + (trim?.let { it.eqLabel()+" dB" } ?: "…"),
                                style = MaterialTheme.typography.labelSmall, color = Color.White.copy(.7f))
                            if (locked && ready) Text("Turn off Bit-Perfect Mode in Audio Pipeline to use EQ.")
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (i in 1..3) FilterChip(choice.slot == i, {
                                    if (profile != null) job {
                                        choice = withContext(Dispatchers.IO) { store.load(profile, i) }
                                        selected = 0
                                    }
                                }, { Text("Profile $i") }, enabled = loaded && ready && !busy)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Enable on this output", Modifier.weight(1f))
                                Switch(choice.enabled, { choice=choice.copy(enabled=it); status="" },
                                    enabled = loaded && ready && !locked && !busy)
                            }
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button({ if (profile != null) job {
                                    val snapshot=choice
                                    check(withContext(Dispatchers.IO) { store.save(profile,snapshot) }) { "Could not persist profile" }
                                    status=if(snapshot.enabled) "Saved · EQ enabled" else "Saved · EQ off"
                                } }, enabled=loaded && ready && !busy && !locked) { Text("Save profile") }
                                OutlinedButton({export.launch("SONORA-EQ.txt")},enabled=ready && !busy) { Text("Export saved") }
                            }
                            if(ready && !locked && signal.platformRoute.eqSlot!=null) CompareButton()
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SliderField(label:String, value:Double, range:ClosedFloatingPointRange<Float>, change:(Double)->Unit) {
    Text(label+" · "+value.eqLabel()+" dB",style=MaterialTheme.typography.labelLarge)
    val interaction = remember { MutableInteractionSource() }
    Slider(value.toFloat(), { change(it.toDouble()) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).semantics { contentDescription = label },
        valueRange = range, interactionSource = interaction,
        thumb = { Spacer(Modifier.size(18.dp).background(Color.White, CircleShape)) },
        track = { slider ->
            val fraction = ((slider.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
            Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(.17f), CircleShape)) {
                Spacer(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(Color.White, CircleShape))
            }
        })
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
        var fields by remember(index, f) { mutableStateOf(listOf(f.hz.toString(),f.db.toString(),f.q.toString())) }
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
