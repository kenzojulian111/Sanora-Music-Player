package com.sonora.core.audio

import kotlin.math.*

data class Point(val hz:Double,val left:Double,val right:Double?)

data class Measurement(val file:String,val metadata:Map<String,String>,val points:List<Point>) {
    val schema = "SONORA measurement v1"
    val brand = metadata["brand"] ?: "Custom imports"
    val model = metadata["model"] ?: file
    val coverage = if(points.first().right == null) "Mono" else "L + R"
    fun sample(hz:Double):Point? {
        val i = points.binarySearchBy(hz) { it.hz }
        if (i >= 0) return points[i]
        val at = -i-1
        if (at == 0 || at == points.size) return null
        val a = points[at-1]
        val b = points[at]
        val t = ln(hz/a.hz)/ln(b.hz/a.hz)
        return Point(hz,a.left+t*(b.left-a.left),a.right?.let { it+t*(b.right!!-it) })
    }
    fun grid():List<Point?> {
        val ref = requireNotNull(sample(1000.0)) { "Include 1 kHz for normalization" }
        val zero = ref.mean()
        return frequencies.map { f -> sample(f)?.let { Point(f,it.left-zero,it.right?.minus(zero)) } }
    }
    companion object {
        fun parse(file:String, text:String):Measurement {
            require(file.substringAfterLast('.').lowercase() in listOf("csv","txt")) { "Choose .csv or .txt" }
            val metadata = mutableMapOf<String,String>()
            val points = mutableListOf<Point>()
            var separator = ','
            var factor = 0.0
            var stereo = false
            var decimal:Char? = null
            text.removePrefix("\uFEFF").lineSequence().forEachIndexed { index, raw ->
                val line = raw.trim()
                if (line.isEmpty()) return@forEachIndexed
                if (line.startsWith('#')) {
                    if ('=' in line) metadata[line.drop(1).substringBefore('=').trim().lowercase()] = line.substringAfter('=').trim()
                    return@forEachIndexed
                }
                fun errorAt(field:String):Nothing = throw IllegalArgumentException("Row "+(index+1)+" · "+field)
                if (factor == 0.0) {
                    separator = listOf(';','\t',',').firstOrNull { it in line } ?: errorAt("delimiter")
                    val header = line.lowercase().split(separator).map { it.replace(Regex("[ _()]+"), "") }
                    factor = when(header.first()) {
                        "hz","frequencyhz","freqhz" -> 1.0
                        "khz","frequencykhz","freqkhz" -> 1000.0
                        else -> errorAt("frequency needs Hz or kHz")
                    }
                    stereo = when(header.drop(1)) {
                        listOf("db"),listOf("spldb"),listOf("responsedb"),listOf("targetdb") -> false
                        listOf("leftdb","rightdb"),listOf("ldb","rdb") -> true
                        else -> errorAt("expected dB or Left dB and Right dB")
                    }
                    return@forEachIndexed
                }
                val cols = line.split(separator)
                if (cols.size != (if(stereo) 3 else 2)) errorAt("column count")
                fun value(i:Int,field:String):Double {
                    val token = cols[i].trim()
                    token.firstOrNull { it=='.' || it==',' }?.let {
                        if(decimal!=null && decimal!=it) errorAt("$field decimal separator")
                        decimal=it
                    }
                    return token.replace(',','.').toDoubleOrNull()?.takeIf { it.isFinite() && (i==0 || abs(it)<=200) } ?: errorAt(field)
                }
                val hz = value(0,"frequency")*factor
                if(hz !in .1..200000.0 || hz <= (points.lastOrNull()?.hz ?: 0.0)) errorAt("frequency range or order")
                points += Point(hz,value(1,"left/dB"),if(stereo) value(2,"right") else null)
            }
            require(points.size>=2) { "Expected at least two measurements" }
            return Measurement(file,metadata,points).also { it.grid() }
        }
    }
}

fun Point.mean() = (left+(right ?: left))/2

fun autoEq(input:Measurement,target:Measurement?,rate:Int,guard:Double,margin:Double):Equalizer {
    require(guard in 0.0..6.0 && margin in 0.0..6.0 && rate>2000)
    val measured=input.grid()
    val curve=target?.grid()
    val ids=frequencies.indices.filter { frequencies[it]*2<rate && measured[it]!=null && (curve==null || curve[it]!=null) }
    require(ids.size>=2) { "Insufficient overlapping measurements" }
    val residual=DoubleArray(512)
    ids.forEach { residual[it]=(curve?.get(it)?.mean() ?: 0.0)-measured[it]!!.mean() }
    val bands=mutableListOf<Filter>()
    val response=DoubleArray(512)
    val cosines=frequencies.map { cos(2*PI*it/rate) }
    for (step in 1..10) {
        var best=0.0
        var chosen:Filter?=null
        for(index in ids.indices step 4) for(q in listOf(.7,1.5,3.0,6.0)) {
            val i=ids[index]
            var gain=residual[i].coerceIn(-15.0,15.0)
            if(frequencies[i]>10000) gain=min(gain,guard-response[i])
            if(abs(gain)<.2) continue
            val f=Filter(hz=frequencies[i],db=gain,q=q)
            val b=f.coefficients(rate)
            if(gain>0 && frequencies.indices.any { frequencies[it]>10000 && frequencies[it]*2<rate && response[it]+b.response(cosines[it])>guard+1e-8 }) continue
            val improvement=ids.sumOf { j -> val v=b.response(cosines[j]); v*(2*residual[j]-v) }
            if(improvement>best) { best=improvement; chosen=f }
        }
        val f=chosen ?: break
        bands+=f
        val b=f.coefficients(rate)
        for(j in frequencies.indices) {
            val v=b.response(cosines[j])
            response[j]+=v
            residual[j]-=v
        }
    }
    return Equalizer(bands,Equalizer(bands).prepare(rate).trim-margin)
}
