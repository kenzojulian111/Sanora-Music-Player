package com.sonora.core.audio

import com.sonora.audio.*

internal data class StreamPlan(val tier:Int,val backend:OutputBackend,val rate:Int,val encoding:Int,val perfect:Boolean=false)

internal object StreamNegotiator {
    fun plans(source:SourceStreamInfo, profile:HardwareProfile, backend:OutputBackend, api:Int, lock:Boolean=true):List<StreamPlan> = buildList {
        val bits=source.bitsPerSample ?: 32
        val mask=if(source.channels==1) 4 else 12
        val formats=when {bits<=16 -> listOf(2,22); bits<=24 -> listOf(21,22,2);else -> listOf(22,2)}
        val direct=backend!=OutputBackend.AAudio
        val oboe=backend!=OutputBackend.DirectPcm
        fun attempt(rate:Int, fallback:Int=0) {
            if(direct && api>=34 && lock) for(enc in formats) {
                if(enc==2 && bits>16) continue
                if(MixerMode(rate,enc,mask) in profile.bitPerfectModes) add(StreamPlan(if(fallback==0) 1 else fallback,OutputBackend.DirectPcm,rate,enc,true))
            }
            val integers=formats.filter {api>=31 || it !in 21..22}
            for(encodings in listOf(integers,listOf(4))) {
                val tier=if(fallback!=0) fallback else if(4 in encodings) 3 else 2
                if(direct) for(enc in encodings) add(StreamPlan(tier,OutputBackend.DirectPcm,rate,enc))
                if(oboe) for(enc in encodings) add(StreamPlan(tier,OutputBackend.AAudio,rate,enc))
            }
        }
        // Avoid an unadvertised native client rate. On shared-only routes that
        // forces platform resampling and can underrun during rapid reopens.
        val exactSupported = profile.supportsExactRate(source.sampleRate,formats,mask)
        if (exactSupported) attempt(source.sampleRate)
        if(direct || oboe) {
            val family=if(source.sampleRate%44100==0) 44100 else 48000
            val candidates=profile.supportedSampleRates.filter {it>0 && it<source.sampleRate && it%family==0 && source.sampleRate%it==0 && it!=profile.nativeMixerRateHz}.distinct().sortedDescending()
            candidates.forEach {attempt(it,4)}
            if(source.sampleRate!=profile.nativeMixerRateHz) attempt(profile.nativeMixerRateHz,5)
        }
    }
}
