package com.sonora.core.audio

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FlacMetadataReaderTest {
 @Test fun emptyTruncatedAndMissingStreamInfoRejected() {
  for(bytes in listOf(byteArrayOf(),"fLaC".toByteArray(),byteArrayOf(102,76,97,67,0x81.toByte(),0,0,0))) {
   assertThrows(Exception::class.java) {FlacMetadataReader.read(bytes.inputStream())}
  }
  assertThrows(IllegalArgumentException::class.java) {FlacMetadataReader.read(fixture(emptyList(),0).inputStream())}
 }
 @Test fun duplicateStreamInfoAndInvalidPictureReferencesRejected() {
  val bytes=fixture(emptyList())
  val duplicate=bytes.copyOfRange(0,42)+bytes.copyOfRange(4,42).also {it[0]=0x80.toByte()}
  assertThrows(IllegalArgumentException::class.java) {FlacMetadataReader.read(duplicate.inputStream())}
  assertThrows(IllegalArgumentException::class.java) {FlacMetadataReader.artwork(bytes.inputStream(),-1,34)}
  assertThrows(IllegalArgumentException::class.java) {FlacMetadataReader.artwork(bytes.inputStream(),0,Int.MAX_VALUE)}
 }
 @Test fun boundedRandomMetadataFailsWithoutUnboundedAllocation() {
  val random=java.util.Random(73)
  repeat(300) {
   val bytes=ByteArray(256).also(random::nextBytes)
   try {FlacMetadataReader.read(bytes.inputStream());fail("random magic should not parse")} catch (_: java.io.IOException) {} catch (_: IllegalArgumentException) {}
  }
 }
 private fun fixture(tags: List<String>, rate: Int=96000,bits: Int=24): ByteArray {
  val out=ByteArrayOutputStream();val d=DataOutputStream(out);d.writeInt(0x664c6143)
  d.write(byteArrayOf(0,0,0,34));d.write(ByteArray(10))
  d.writeLong((rate.toLong() shl 44) or (1L shl 41) or ((bits-1).toLong() shl 36) or 2880000)
  d.write(ByteArray(16) {it.toByte()})
  val b=ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN);b.putInt(4);b.put("test".toByteArray());b.putInt(tags.size)
  tags.forEach {val bytes=it.toByteArray();b.putInt(bytes.size);b.put(bytes)}
  d.writeByte(0x84);d.writeByte(b.position() ushr 16);d.writeShort(b.position());d.write(b.array(),0,b.position())
  return out.toByteArray()
 }
 @Test fun sourceTagsAndFractions() {
  val meta=FlacMetadataReader.read(fixture(listOf("TITLE=Recording","ARTIST=One","artist=Two","TRACKNUMBER=1/12","DISCNUMBER=2/3","DATE=1999","REPLAYGAIN_TRACK_GAIN=-3.2 dB","REPLAYGAIN_ALBUM_GAIN=-2.1 dB","LYRICS=embedded lyrics")).inputStream())
  assertEquals(96000,meta.source.sampleRate);assertEquals(24,meta.source.bitsPerSample);assertEquals(2,meta.source.channels)
  assertEquals(2880000L,meta.source.totalSamples);assertEquals(30000L,meta.source.durationMs)
  assertEquals(listOf("One","Two"),meta.tags["ARTIST"]);assertEquals(1,meta.trackNumber);assertEquals(12,meta.totalTracks)
  assertEquals("000102030405060708090a0b0c0d0e0f",meta.md5)
  assertEquals("-3.2 dB",meta.tag("REPLAYGAIN_TRACK_GAIN"))
  assertEquals(2,meta.discNumber);assertEquals(3,meta.discTotal);assertEquals("-2.1 dB",meta.replayGainAlbum)
  assertEquals("1999",meta.year);assertEquals("embedded lyrics",meta.tag("LYRICS"))
 }
 @Test fun missingTagsAnd32BitPrecision() {
  val meta=FlacMetadataReader.read(fixture(emptyList(),44100,32).inputStream())
  assertNull(meta.tag("TITLE"));assertNull(meta.trackNumber);assertEquals(32,meta.source.bitsPerSample);assertNull(meta.pictureOffset)
 }
 @Test fun corruptLengthsRejected() {assertThrows(Exception::class.java) {FlacMetadataReader.read(fixture(listOf("TITLE=x")).dropLast(3).toByteArray().inputStream())}}
 @Test fun invalidMagicRejected() {assertThrows(IllegalArgumentException::class.java) {FlacMetadataReader.read("xxxx".byteInputStream())}}
}
