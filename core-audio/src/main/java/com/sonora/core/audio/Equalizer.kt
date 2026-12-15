package com.sonora.core.audio

import kotlin.math.*

enum class Shape { PK, LSC, HSC }

data class Filter(val shape: Shape = Shape.PK, val hz: Double = 1000.0, val db: Double = 0.0,
                  val q: Double = 1.0, val enabled: Boolean = true) {
    init {
        require(hz in 20.0..20000.0) { "Frequency must be 20–20000 Hz" }
        require(q in .1..16.0) { "Q must be 0.1–16" }
        require(db in -15.0..15.0) { "Gain must be ±15 dB or less" }
    }

    // RBJ cookbook, with Q (not shelf slope) for all three shapes.
    fun coefficients(rate: Int): Biquad {
        require(hz * 2 < rate)
        val w = 2 * PI * hz / rate
        val a = 10.0.pow(db / 40)
        val c = cos(w)
        val alpha = sin(w) / (2 * q)
        if (shape == Shape.PK) {
            val n = 1 + alpha / a
            return Biquad((1 + alpha*a)/n, -2*c/n, (1 - alpha*a)/n, -2*c/n, (1 - alpha/a)/n)
        }
        val s = if (shape == Shape.LSC) 1 else -1
        val p = a+1
        val m = a-1
        val t = 2*sqrt(a)*alpha
        val n = p+s*m*c+t
        return Biquad(a*(p-s*m*c+t)/n, 2*a*(s*m-p*c)/n, a*(p-s*m*c-t)/n,
            -2*(s*m+p*c)/n, (p+s*m*c-t)/n)
    }
}

data class Biquad(val b0:Double,val b1:Double,val b2:Double,val a1:Double,val a2:Double) {
    fun response(c: Double): Double {
        fun power(x:Double,y:Double,z:Double): Double {
            val real = (x+z)*c+y
            return real*real + (x-z)*(x-z)*(1-c*c)
        }
        return 10*log10(power(b0,b1,b2)/power(1.0,a1,a2))
    }
}

data class Equalizer(val filters: List<Filter> = emptyList(), val preamp: Double = 0.0) {
    init {
        require(filters.size <= 15) { "Maximum 15 filters" }
        require(preamp in -300.0..0.0) { "Preamp must be -300 to 0 dB" }
    }
    fun prepare(rate: Int): EqResponse {
        require(rate > 0)
        val valid = filters.filter { it.enabled && it.db != 0.0 && it.hz*2 < rate }
        val stages = valid.map { it.coefficients(rate) }
        fun db(hz:Double):Double {
            val c = cos(2*PI*hz/rate)
            return stages.sumOf { it.response(c) }
        }
        var peak = 0.0
        if (valid.isNotEmpty()) {
            peak = max(0.0, db(0.0))
            valid.forEach { peak = max(peak, db(it.hz)) }
            for (i in 0..16384) peak = max(peak, db(rate*.5*2.0.pow(-i/1024.0)))
        }
        val trim = min(-peak, preamp)
        val energy = frequencies.filter { it*2 < rate }.map { 10.0.pow(db(it)/10) }.average().takeIf { it.isFinite() } ?: 1.0
        val dry = min(1.0, sqrt(energy)*10.0.pow(trim/20))
        return EqResponse(stages, rate, trim, dry)
    }

    fun apo() = buildString {
        appendLine("# SONORA EQ v1")
        appendLine("Preamp: $preamp dB")
        filters.forEachIndexed { i, f ->
            appendLine("Filter "+(i+1)+": "+(if(f.enabled) "ON" else "OFF")+" "+f.shape+" Fc "+f.hz+" Hz Gain "+f.db+" dB Q "+f.q)
        }
    }

    companion object {
        private val pre = Regex("Preamp: +([^ ]+) +dB")
        private val band = Regex("Filter +[0-9]+: +(ON|OFF) +(PK|LSC|HSC) +Fc +([^ ]+) +Hz +Gain +([^ ]+) +dB +Q +([^ ]+)")
        fun parse(text:String):Equalizer {
            var trim:Double? = null
            val bands = mutableListOf<Filter>()
            text.lineSequence().forEachIndexed { i, raw ->
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith('#')) return@forEachIndexed
                try {
                    val p = pre.matchEntire(line)
                    if (p != null) {
                        require(trim == null) { "Duplicate preamp" }
                        trim = p.groupValues[1].toDouble()
                        require(trim in -300.0..0.0) { "Unsafe preamp" }
                    } else {
                        val g = requireNotNull(band.matchEntire(line)) { "Unsupported APO directive" }.groupValues
                        require(bands.size < 15) { "Too many filters" }
                        bands += Filter(Shape.valueOf(g[2]),g[3].toDouble(),g[4].toDouble(),g[5].toDouble(),g[1]=="ON")
                    }
                } catch(e:IllegalArgumentException) { throw IllegalArgumentException("Row "+(i+1)+" · "+e.message) }
            }
            require(trim != null || bands.isNotEmpty()) { "Empty APO file" }
            return Equalizer(bands,trim ?: 0.0)
        }
    }
}

val frequencies = List(512) { 20*1000.0.pow(it/511.0) }

data class EqResponse(val stages:List<Biquad>, val rate:Int, val trim:Double, val dry:Double) {
    fun db(hz:Double):Double {
        val c = cos(2*PI*hz/rate)
        return stages.sumOf { it.response(c) }
    }
    fun packet() = doubleArrayOf(10.0.pow(trim/20), dry, *stages.flatMap {
        listOf(it.b0,it.b1,it.b2,it.a1,it.a2)
    }.toDoubleArray())
}
