package com.sonora.core.audio

import java.io.DataInputStream
import java.io.InputStream
import java.util.Locale

data class FlacMetadata(val source: SourceStreamInfo, val md5: String,
    val tags: Map<String, List<String>>, val pictureOffset: Long? = null, val pictureLength: Int = 0) {
    fun tag(name: String): String? = tags[name]?.firstOrNull()
    val trackNumber get() = numberPart("TRACKNUMBER", 0)
    val totalTracks get() = numberPart("TRACKNUMBER", 1) ?: tag("TRACKTOTAL")?.toIntOrNull()
    val discNumber get() = numberPart("DISCNUMBER", 0)
    val discTotal get() = numberPart("DISCNUMBER", 1) ?: tag("DISCTOTAL")?.toIntOrNull() ?: tag("TOTALDISCS")?.toIntOrNull()
    val replayGainTrack get() = tag("REPLAYGAIN_TRACK_GAIN")
    val replayGainAlbum get() = tag("REPLAYGAIN_ALBUM_GAIN")
    val year get() = tag("DATE") ?: tag("YEAR")
    private fun numberPart(name: String, part: Int): Int? = tag(name)?.split('/', limit = 2)?.getOrNull(part)?.trim()?.toIntOrNull()
}

/** Reads embedded image bytes only when requested by an image loader. No bitmap is decoded here. */
object FlacArtworkLoader {
    suspend fun read(context: android.content.Context, uri: android.net.Uri, offset: Long, blockLength: Int): ByteArray =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            require(offset >= 0 && blockLength > 0) { "Invalid FLAC picture reference" }
            context.contentResolver.openInputStream(uri)?.use { FlacMetadataReader.artwork(it, offset, blockLength) }
                ?: error("Cannot open FLAC artwork source")
        }
}

/** Metadata only. Picture payloads are skipped during indexing, never decoded into bitmaps here. */
object FlacMetadataReader {
    fun read(input: InputStream): FlacMetadata {
        val data = DataInputStream(input)
        require(data.readInt() == 0x664c6143) { "Not a FLAC stream" }
        var source: SourceStreamInfo? = null
        var md5 = ""
        val tags = linkedMapOf<String, MutableList<String>>()
        var offset = 4L
        var picture: Long? = null
        var pictureLength = 0
        var front = false
        var blocks = 0
        var commentBytes = 0
        do {
            require(++blocks <= 4096) { "Too many metadata blocks" }
            val flags = data.readUnsignedByte()
            val size = (data.readUnsignedByte() shl 16) or (data.readUnsignedByte() shl 8) or data.readUnsignedByte()
            offset += 4
            require(blocks != 1 || flags and 127 == 0) { "STREAMINFO must be first" }
            when (flags and 127) {
                0 -> {
                    require(source == null) { "Duplicate STREAMINFO" }
                    require(size == 34)
                    val bytes = ByteArray(34); data.readFully(bytes)
                    var packed = 0L
                    for (i in 10..17) packed = (packed shl 8) or (bytes[i].toLong() and 255)
                    source = SourceStreamInfo((packed ushr 44).toInt(), ((packed ushr 36) and 31).toInt()+1,
                        ((packed ushr 41) and 7).toInt()+1, packed and 0xfffffffffL, "audio/flac")
                    require(source.sampleRate > 0 && source.bitsPerSample in 4..32) { "Invalid STREAMINFO format" }
                    md5 = bytes.copyOfRange(18,34).joinToString("") { "%02x".format(it.toInt() and 255) }
                }
                4 -> {
                    commentBytes += size
                    require(commentBytes <= 4*1024*1024) { "Oversized Vorbis comments" }
                    val bytes = ByteArray(size); data.readFully(bytes)
                    val b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                    fun length(): Int { val n=b.int; require(n>=0 && n<=b.remaining()); return n }
                    val vendorLength=length(); b.position(b.position()+vendorLength)
                    val count=b.int; require(count in 0..100000)
                    repeat(count) {
                        val value=ByteArray(length()); b.get(value)
                        val text=value.toString(Charsets.UTF_8); val split=text.indexOf('=')
                        if(split>0) tags.getOrPut(text.substring(0,split).uppercase(Locale.ROOT)) { mutableListOf() }.add(text.substring(split+1))
                    }
                }
                6 -> {
                    require(size>=4)
                    val type=data.readInt()
                    if(picture==null || (type==3 && !front)) { picture=offset;pictureLength=size;front=type==3 }
                    skip(data, (size-4).toLong())
                }
                else -> skip(data,size.toLong())
            }
            offset += size
        } while(flags and 128 == 0)
        return FlacMetadata(requireNotNull(source) { "Missing STREAMINFO" },md5,tags,picture,pictureLength)
    }
    fun artwork(input: InputStream, offset: Long, length: Int): ByteArray {
        require(offset >= 0 && length in 32..0xffffff) { "Invalid FLAC picture reference" }
        val data=DataInputStream(input);skip(data,offset)
        var remaining=length
        fun integer(): Int { require(remaining>=4);remaining-=4;return data.readInt() }
        fun discard() { val n=integer();require(n>=0 && n<=remaining);skip(data,n.toLong());remaining-=n }
        integer();discard();discard();repeat(4) {integer()}
        val n=integer();require(n in 1..minOf(remaining,16*1024*1024))
        return ByteArray(n).also(data::readFully)
    }
    private fun skip(input: InputStream, count: Long) {
        var left=count
        while(left>0) { val n=input.skip(left);if(n>0) left-=n else {check(input.read()!=-1) {"Truncated metadata"};left--} }
    }
}
