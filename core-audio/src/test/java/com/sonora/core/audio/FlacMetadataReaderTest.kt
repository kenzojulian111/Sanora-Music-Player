package com.sonora.core.audio

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class FlacMetadataReaderTest {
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
  val meta=FlacMetadataReader.read(fixture(listOf("TITLE=Recording","ARTIST=One","artist=Two","TRACKNUMBER=1/12","REPLAYGAIN_TRACK_GAIN=-3.2 dB")).inputStream())
  assertEquals(96000,meta.source.sampleRate);assertEquals(24,meta.source.bitsPerSample);assertEquals(2,meta.source.channels)
  assertEquals(2880000L,meta.source.totalSamples);assertEquals(30000L,meta.source.durationMs)
  assertEquals(listOf("One","Two"),meta.tags["ARTIST"]);assertEquals(1,meta.trackNumber);assertEquals(12,meta.totalTracks)
  assertEquals("000102030405060708090a0b0c0d0e0f",meta.md5)
  assertEquals("-3.2 dB",meta.tag("REPLAYGAIN_TRACK_GAIN"))
 }
 @Test fun missingTagsAnd32BitPrecision() {
  val meta=FlacMetadataReader.read(fixture(emptyList(),44100,32).inputStream())
  assertNull(meta.tag("TITLE"));assertNull(meta.trackNumber);assertEquals(32,meta.source.bitsPerSample);assertNull(meta.pictureOffset)
 }
 @Test fun corruptLengthsRejected() {assertThrows(Exception::class.java) {FlacMetadataReader.read(fixture(listOf("TITLE=x")).dropLast(3).toByteArray().inputStream())}}
 @Test fun invalidMagicRejected() {assertThrows(IllegalArgumentException::class.java) {FlacMetadataReader.read("xxxx".byteInputStream())}}
}
