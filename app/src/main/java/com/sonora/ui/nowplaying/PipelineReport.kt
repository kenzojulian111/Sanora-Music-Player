package com.sonora.ui.nowplaying

import com.sonora.core.audio.*
import java.time.Instant

internal enum class PathStatus {
    SOURCE_RATE_STREAM_OPENED, EXCLUSIVE_STREAM_OPENED, SHARED_STREAM_OPENED,
    BIT_PERFECT_MIXER_REQUEST_ACCEPTED, PROCESSING_ACTIVE, STREAM_MISMATCH,
    PLATFORM_CONVERSION_SUSPECTED, UNVERIFIED_OUTPUT
}
internal data class Finding(
    val id: PathStatus, val observed: String, val comparison: String, val evidence: String,
    val verified: Boolean, val generation: Long?, val timestamp: Instant, val action: String? = null,
) {
    val severity get() = if (action == null) "Info" else "Attention"
}
internal data class Stage(val label:String, val title:String, val facts:String)
internal data class PipelineReport(val stages:List<Stage>, val findings:List<Finding>) {
    fun exportText(version:String) = buildString {
        appendLine("SONORA $version    /    Signal Path")
        findings.firstOrNull()?.timestamp?.let { appendLine(it) }
        stages.forEach { appendLine(); appendLine(it.label.uppercase()); appendLine(it.title); appendLine(it.facts) }
        append("Downstream output UNVERIFIED")
    }
}

private fun Int?.hz() = this?.takeIf { it>0 }?.let { "$it Hz" } ?: "rate unavailable"
private fun format(rate:Int?, encoding:String?, channels:Int?) = listOfNotNull(rate.hz(),
    pcmLabel(encoding?.takeIf { it in listOf("I16","I24","I32","Float","FLOAT","2","4","21","22") }),
    channels?.takeIf { it>0 }?.let { "${it}ch" }).joinToString(" · ")

internal fun AudioSignalPathDiagnostics.report(bitrate:Long?, time:Instant = Instant.now()): PipelineReport {
    val s = source
    val c = clientStream
    val r = platformRoute
    val p = pipeline
    val media = c.backend.contains("Media3")
    val open = if (directUsb) usbOpen else c.actualRate != null && c.streamState != "Closed"
    val mixer = if (directUsb) null else negotiation?.attempts?.lastOrNull()?.mixer
    val codec = s?.mimeType?.substringAfter('/')?.takeIf { it in setOf("flac","x-flac","mpeg","aac","mp4a-latm","ogg","opus","vorbis","wav","raw","alac") }?.uppercase() ?: "Codec unavailable"
    val origin = when (sourceScheme) { "file" -> "Local file"; "content" -> "Content provider"; else -> "Source unavailable" }
    val bits = s?.bitsPerSample
    val payload = if (s != null && bits != null && s.channels>0 && s.sampleRate>0) s.sampleRate.toLong()*bits*s.channels/1000.0 else null
    val sharing = c.sharingMode?.takeIf { !directUsb && it in listOf("Exclusive","Shared") }
    val active = buildList {
        if (p != null && open) {
            if (p.filters>0) add("EQ")
            if (p.preamp!=1.0) add("Preamp")
            if (r.gain!=1.0) add(if (directUsb) "Software gain" else "ReplayGain")
            if (p.dither) add("TPDF")
        }
    }
    val width = when(c.actualEncoding) { "I16" -> 16; "I24" -> 24; "I32" -> 32; else -> null }
    val reason = when {
        !open -> "UNVERIFIED · no active PCM stream reported"
        active.isNotEmpty() -> "No · processing active"
        c.actualRate != s?.sampleRate -> "No · rate changed"
        width != null && bits != null && width<bits -> "No · reduced precision"
        else -> "UNVERIFIED · no live sample comparison"
    }
    val stages = listOf(
        Stage("Track info", "$origin · $codec", buildString {
            append(s?.sampleRate.hz())
            append(when(s?.channels) { 1 -> " · Mono"; 2 -> " · Stereo"; null,0 -> ""; else -> " · "+s.channels+"ch" })
            append("\nValid bits · "+(bits ?: "unknown")+" · Encoded container width · "+if (codec=="FLAC") "variable" else "unknown")
            bitrate?.takeIf { it>0 }?.let { append("\nFile average · $it kbit/s") }
            payload?.let { append("\nPCM payload (valid bits) · $it kbit/s") }
        }),
        Stage("Decoder", when { p!=null -> "libFLAC 1.5.0"; media -> "Media3 1.8.0 · decoder unavailable"; else -> "Unavailable" }, buildString {
            progress?.let { append(if (media) "Estimated frame " else "Frame "); append(it.actualPlaybackFrame); append(" / "); append(it.totalFrames.takeIf { n -> n>0 } ?: "unknown") }
            if (p!=null) {
                append("\nSigned I32 · left aligned · ring "+p.bufferedSamples+" / "+p.capacitySamples+" samples")
                if (directUsb) {
                    append(if (open && xrunCount != null) "\nVERIFIED · USB XRuns · $xrunCount" else "\nUNAVAILABLE · USB XRuns")
                } else append("\nPlatform underruns / XRuns · " + (xrunCount ?: "unknown"))
                append("\nShort reads before EOF · $starvationCount · Decode errors · $decodeErrorCount")
            } else append("\nPCM and counters unavailable")
        }),
        Stage("DSP", when { !open || p==null -> "Unavailable"; active.isNotEmpty() -> active.joinToString(" · "); directUsb -> "USB gain stage"; else -> "Bypassed" }, buildString {
            if (p!=null && open) {
                append((r.eqSlot?.let { "EQ profile $it" } ?: "EQ off")+" · "+p.filters+" filters · Preamp ×"+p.preamp)
                if (directUsb) {
                    append("\nREPORTED · Combined software gain ×" + r.gain)
                    append("\nDither " + if (p.dither) "TPDF" else "off")
                } else {
                    append("\nReplayGain · "+(if (r.settings?.locked==true) "Locked" else r.settings?.mode ?: "unknown")+" · App gain ×"+r.gain)
                    append("\nLimiter off · Dither "+if(p.dither) "TPDF" else "off")
                    append("\nSample rate · source rate only (no conversion)")
                }
            }
        }),
        Stage("Output / Transport", engineName() + when {
            usbOutputBlocked -> " · Blocked"
            usbOpening -> " · Opening"
            c.streamState == "Closed" || directUsb && !open -> " · Closed"
            else -> ""
        }, buildString {
            if (usbOutputBlocked) {
                append("REPORTED · Direct USB blocked · Android fallback disabled\n$detail")
                return@buildString
            }
            if (directUsb) {
                if (c.requestedRate != null) appendLine("REPORTED · Requested · " + format(c.requestedRate,c.requestedEncoding,c.requestedChannels))
                if (open) {
                    appendLine("REPORTED · User-space USB transport active")
                    appendLine("REPORTED · Opened · " + format(c.actualRate,c.actualEncoding,c.actualChannels))
                    appendLine("REPORTED · " + rateExplanation())
                    if (width != null && bits != null && width < bits) {
                        appendLine("REPORTED · Precision reduced · $bits → $width bits")
                    }
                } else appendLine("UNAVAILABLE · No active USB stream reported")
                appendLine("UNAVAILABLE · AudioFlinger unverified")
                appendLine("UNAVAILABLE · Electrical output at the DAC is not measured")
                append("Bit-exact · $reason")
                return@buildString
            }
            append("Requested · "+format(c.requestedRate,c.requestedEncoding,c.requestedChannels))
            append("\nOpened · "+format(c.actualRate,c.actualEncoding,c.actualChannels))
            if (open && c.wiredDirectProfile) append("\nWired · Direct PCM profile matches · Mixer bypass unverified")
            append("\nSharing · "+(sharing ?: "unknown"))
            append("\nPerformance · "+(c.requestedPerformanceMode ?: "unknown")+" requested / "+(c.actualPerformanceMode ?: "unknown")+" opened")
            append("\nMixer preference · "+when(mixer?.accepted) { true -> "accepted"; false -> "declined"; null -> "unavailable" })
            append(" · Readback "+when(mixer?.readBackMatches) { true -> "matches"; false -> "differs"; null -> "unknown" })
            append("\nHardware report · "+format(r.reportedHardwareRate,r.reportedHardwareFormat,r.reportedHardwareChannels))
            append("\nBit-exact · $reason\nDAC UNVERIFIED · no independent measurement")
        })
    )
    val findings = mutableListOf<Finding>()
    fun record(id:PathStatus, value:String, expected:String, evidence:String, verified:Boolean=true, action:String?=null) {
        findings += Finding(id,value,expected,evidence,verified,negotiation?.generation ?: progress?.seekGeneration,time,action)
    }
    if(open) {
        if (c.actualRate==s?.sampleRate) record(PathStatus.SOURCE_RATE_STREAM_OPENED,"Source rate opened",c.actualRate.hz(),"Stream API")
        if (c.requestedRate!=null && c.requestedRate!=c.actualRate) record(PathStatus.STREAM_MISMATCH,"Opened "+c.actualRate.hz(),"requested "+c.requestedRate.hz(),"Stream API", action="Review output attempts")
        if (sharing!=null) record(if(sharing=="Exclusive") PathStatus.EXCLUSIVE_STREAM_OPENED else PathStatus.SHARED_STREAM_OPENED, sharing,"requested "+(c.requestedSharingMode ?: "unknown"),"Stream API")
        if (mixer?.accepted==true) record(PathStatus.BIT_PERFECT_MIXER_REQUEST_ACCEPTED,"Mixer request accepted","readback "+(mixer.readBackMatches ?: "unknown"),"AudioManager")
        if(active.isNotEmpty()) record(PathStatus.PROCESSING_ACTIVE,active.joinToString(),"bypass","Native renderer")
        if(!directUsb && r.reportedHardwareRate!=null && r.reportedHardwareRate!=c.actualRate) record(PathStatus.PLATFORM_CONVERSION_SUSPECTED,"Reported "+r.reportedHardwareRate.hz(),"client "+c.actualRate.hz(),"Platform report",false,"Conversion stage unknown")
    }
    record(PathStatus.UNVERIFIED_OUTPUT,"DAC unverified","independent digital capture","No physical measurement",false)
    return PipelineReport(stages,findings)
}
