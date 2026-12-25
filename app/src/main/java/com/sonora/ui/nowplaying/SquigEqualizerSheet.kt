package com.sonora.ui.nowplaying

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.sonora.core.audio.*
import com.sonora.core.audio.Shape
import kotlinx.coroutines.*
import java.util.Locale
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.ln
import kotlin.math.roundToInt

private fun Double.label(): String {
    val clean = if (kotlin.math.abs(this) < 0.005) 0.0 else this
    return String.format(Locale.ROOT, "%.2f", clean)
}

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
        // Keep the previous plot visible while the new response is computed:
        // nulling it would remove Plot (and any in-flight band drag) from the tree.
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
                        response?.let { Plot(input,target,it,eq.filters) { idx,db ->
                            if(review==null) choice=choice.copy(eq=eq.copy(filters=eq.filters.mapIndexed { i,f -> if(i==idx) f.copy(db=db) else f }))
                        } }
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
                            if(locked && ready) Text("Turn off Bit-Perfect Mode in Signal Path to use EQ.")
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
private fun Plot(input:Measurement?,target:Measurement?,response:EqResponse,filters:List<Filter>,onGain:(Int,Double)->Unit) {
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
    // Squiglink-style framing: log frequency across, relative dB down (1 kHz = 0 dB).
    val (minDb,maxDb) = remember(data,goal,curve,filters) {
        val values = mutableListOf(-15.0,15.0)
        data?.forEach { it?.let { p -> values += p.left; p.right?.let { r -> values += r } } }
        goal?.forEach { it?.let { p -> values += p.mean() } }
        values += curve.asIterable().filter { it.isFinite() }
        filters.forEach { values += it.db }
        var lo = kotlin.math.floor((values.min() - 2.0) / 5.0) * 5.0
        var hi = kotlin.math.ceil((values.max() + 2.0) / 5.0) * 5.0
        if (hi - lo < 30.0) { lo = minOf(lo, -15.0); hi = maxOf(hi, 15.0) }
        if (hi - lo < 30.0) { val c = (hi + lo) / 2; lo = c - 15.0; hi = c + 15.0 }
        lo to hi
    }
    val tickStep = if (maxDb - minDb > 60.0) 10.0 else 5.0
    fun frac(hz: Double) = (ln(hz / 20.0) / ln(1000.0)).toFloat().coerceIn(0f, 1f)
    val summary=(input?.let { it.file+" · "+it.coverage+" · "+it.points.first().hz.label()+"–"+it.points.last().hz.label()+" Hz" } ?: "Filter response")+
        " · "+response.stages.size+" active bands · effective preamp "+response.trim.label()+" dB"
    val localDensity = LocalDensity.current
    Text(summary,style=MaterialTheme.typography.bodySmall)
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(252.dp)
            .background(Color(0xFF0E0F14), RoundedCornerShape(14.dp))
            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
            .graphicsLayer { clip = true }
            .semantics { contentDescription = summary }
    ) {
        val leftPad = 38.dp
        val plotWidth = (maxWidth - leftPad - 10.dp).coerceAtLeast(1.dp)
        val plotHeight = (maxHeight - 36.dp).coerceAtLeast(1.dp)
        fun xDp(hz: Double) = leftPad + plotWidth * frac(hz)
        fun yDp(db: Double) = 8.dp + plotHeight * ((maxDb - db) / (maxDb - minDb)).toFloat()
        var graphHeightPx by remember { mutableFloatStateOf(0f) }
        val xTicks = listOf(20.0,30.0,40.0,50.0,60.0,70.0,80.0,90.0,100.0,150.0,200.0,300.0,400.0,500.0,600.0,800.0,1000.0,1500.0,2000.0,3000.0,4000.0,5000.0,6000.0,8000.0,10000.0,15000.0,20000.0)
        fun tickLabel(hz: Double) = when {
            hz < 1000.0 -> hz.toInt().toString()
            hz == 20000.0 -> "20kHz"
            else -> (hz / 1000.0).let { if (it == it.toInt().toDouble()) it.toInt().toString() + "k" else it.toString() + "k" }
        }
        Canvas(Modifier.fillMaxSize().onSizeChanged { graphHeightPx = it.height.toFloat() }) {
            val leftPx = 38.dp.toPx()
            val rightPx = 10.dp.toPx()
            val topPx = 8.dp.toPx()
            val bottomPx = 28.dp.toPx()
            val pw = size.width - leftPx - rightPx
            val ph = size.height - topPx - bottomPx
            fun xPx(hz: Double) = leftPx + frac(hz) * pw
            fun yPx(db: Double) = topPx + ((maxDb - db) / (maxDb - minDb)).toFloat() * ph
            val gridLight = Color(0xFFE4E8EF)
            val gridMajor = Color(0xFFC6CEDC)
            val axisColor = Color(0xFF8B93A1)
            // Unavailable / above-Nyquist regions.
            for (i in frequencies.indices) {
                if (data != null && data[i] == null || frequencies[i] * 2 >= response.rate) {
                    drawRect(Color(0xFFEDEFF3), Offset(xPx(frequencies[i]), topPx), Size(pw / 511f, ph))
                }
            }
            // Vertical log-frequency grid + labels.
            val hzPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                textSize = 8.5.dp.toPx()
                color = android.graphics.Color.rgb(95, 101, 112)
                textAlign = android.graphics.Paint.Align.CENTER
            }
            for (hz in xTicks) {
                val x = xPx(hz)
                val major = hz == 20.0 || hz == 200.0 || hz == 2000.0 || hz == 20000.0
                drawLine(if (major) gridMajor else gridLight, Offset(x, topPx), Offset(x, topPx + ph), if (major) 1.4.dp.toPx() else 0.8.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(tickLabel(hz), x, size.height - 11.dp.toPx(), hzPaint)
            }
            // Horizontal dB grid + labels, zero line emphasized.
            val dbPaint = android.graphics.Paint().apply {
                isAntiAlias = true
                textSize = 8.5.dp.toPx()
                color = android.graphics.Color.rgb(95, 101, 112)
                textAlign = android.graphics.Paint.Align.RIGHT
            }
            var t = kotlin.math.ceil(minDb / tickStep) * tickStep
            while (t <= maxDb + 1e-9) {
                val y = yPx(t)
                val isZero = kotlin.math.abs(t) < 1e-9
                drawLine(if (isZero) axisColor else gridLight, Offset(leftPx, y), Offset(leftPx + pw, y), if (isZero) 1.4.dp.toPx() else 0.8.dp.toPx())
                drawContext.canvas.nativeCanvas.drawText(if (t == 0.0) "0" else t.toInt().toString(), leftPx - 5.dp.toPx(), y + 3.dp.toPx(), dbPaint)
                t += tickStep
            }
            drawContext.canvas.nativeCanvas.drawText("dB", 4.dp.toPx(), topPx + 2.dp.toPx(), dbPaint.apply { textAlign = android.graphics.Paint.Align.LEFT })
            fun line(color: Color, widthDp: Float, dash: Boolean = false, point: (Int) -> Double?) {
                val path = Path()
                var start = true
                for (i in frequencies.indices) {
                    val v = point(i) ?: continue
                    if (!v.isFinite()) { start = true; continue }
                    val x = xPx(frequencies[i])
                    val y = yPx(v)
                    if (start) path.moveTo(x, y) else path.lineTo(x, y)
                    start = false
                }
                val effect = if (dash) PathEffect.dashPathEffect(floatArrayOf(9f, 7f)) else null
                drawPath(path, color, style = Stroke(widthDp.dp.toPx(), pathEffect = effect))
            }
            // Measurement (blue, like a Squiglink graph), target, EQ response, prediction.
            if (data != null) {
                line(Color(0xFF1447B8), 2.2f) { data[it]?.left }
                line(Color(0xFF7FA8E8), 1.6f) { data[it]?.right }
            }
            line(Color(0xFF727781), 1.2f, dash = true) { goal?.get(it)?.mean() }
            frame
            line(Color(0xFFE8590C), 2f) { i -> if (frequencies[i] * 2 < response.rate) displayed[i] else null }
            if (data != null) {
                line(Color(0xFF20242B), 1.2f, dash = true) { i ->
                    if (frequencies[i] * 2 >= response.rate || data[i] == null) null else data[i]!!.mean() + displayed[i]
                }
            }
            // Stems from each band node down to the summed EQ curve.
            for (f in filters) {
                if (f.hz * 2 >= response.rate) continue
                val x = xPx(f.hz)
                drawLine(Color(0xFFE8590C).copy(alpha = .55f), Offset(x, yPx(f.db.coerceIn(-15.0, 15.0))), Offset(x, yPx(response.db(f.hz))), 1.4.dp.toPx())
            }
            // Frame.
            drawRect(axisColor, Offset(leftPx, topPx), Size(pw, ph), style = Stroke(1.dp.toPx()))
        }
        if (filters.isNotEmpty()) Text(
            "Drag a node up / down to change gain",
            Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 14.dp),
            style = MaterialTheme.typography.labelSmall, color = Color(0xFFE8590C)
        )
        // Draggable band nodes: vertical drag sets that band's gain (±15 dB).
        filters.forEachIndexed { index, f ->
            val nodeX = xDp(f.hz)
            val nodeY = yDp(f.db.coerceIn(-15.0, 15.0))
            val currentFilter by rememberUpdatedState(f)
            val currentMin by rememberUpdatedState(minDb)
            val currentMax by rememberUpdatedState(maxDb)
            var startDb by remember(index) { mutableDoubleStateOf(0.0) }
            var totalDy by remember(index) { mutableFloatStateOf(0f) }
            val nodeColor = if (f.enabled) Color(0xFFE8590C) else Color(0xFF9AA1AD)
            Box(
                Modifier.offset(nodeX - 17.dp, nodeY - 17.dp).size(34.dp)
                    .semantics { contentDescription = "Band ${index + 1} ${f.hz.label()} Hz ${f.db.label()} dB, drag up or down to change gain" }
                    .pointerInput(index) {
                        detectDragGestures(
                            onDragStart = { startDb = currentFilter.db; totalDy = 0f },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                totalDy += dragAmount.y
                                val plotPx = (graphHeightPx - with(localDensity) { 36.dp.toPx() }).coerceAtLeast(1f)
                                val db = (startDb - totalDy / plotPx * (currentMax - currentMin)).coerceIn(-15.0, 15.0)
                                onGain(index, (db * 10).roundToInt() / 10.0)
                            }
                        )
                    }
                    .background(if (f.enabled) Color.White else Color(0xFFD8DCE3), CircleShape)
                    .border(2.dp, nodeColor, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(12.dp).background(nodeColor, CircleShape))
            }
        }
    }
    // Frequency-region labels under the axis, weighted by log width.
    val regions = listOf(
        "Sub bass" to 60.0, "Mid bass" to 250.0, "Lower midrange" to 500.0,
        "Upper midrange" to 2000.0, "Presence region" to 6000.0, "Low treble" to 10000.0, "Air" to 20000.0
    )
    Row(Modifier.fillMaxWidth().padding(start = 38.dp, end = 10.dp, top = 3.dp)) {
        var prev = 20.0
        for ((label, until) in regions) {
            val w = (ln(until / prev) / ln(1000.0)).toFloat()
            prev = until
            Text(label, Modifier.weight(w), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
    Text("Blue L/R measurement · Gray dashed target · Orange EQ response · Black dashed after EQ · Gray gaps unavailable",
        style=MaterialTheme.typography.bodySmall)
}
