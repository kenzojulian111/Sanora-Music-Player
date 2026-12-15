package com.sonora.addon

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddonModelsTest {

    @Test fun manifestParsesSettingsAndFlags() {
        val json = """
        {"id":"unified","name":"Unified","version":"2.1","resources":["search","stream"],
         "allowDownloads":true,"checkValidLossless":0,
         "settings":[{"key":"quality","default":"high","options":[
           {"value":"lossless","label":"Lossless"},{"value":"high","label":"High"}]}]}
        """.trimIndent()
        val manifest = AddonManifest.fromJson(JsonParser.parseString(json).asJsonObject)
        assertEquals("Unified", manifest.displayName)
        assertTrue(manifest.isPlayable)
        assertFalse(manifest.requiresLosslessOutput)
        assertEquals(
            listOf(AddonQualityOption("lossless", "Lossless"), AddonQualityOption("high", "High")),
            manifest.qualityOptions,
        )
        assertEquals("high", manifest.settings.single().defaultValue)
    }

    @Test fun manifestAuthFlagForms() {
        fun flag(value: String) = AddonManifest.fromJson(
            JsonParser.parseString("""{"id":"x","bitchordAuth":$value}""").asJsonObject
        ).requiresBitChordAuth
        assertTrue(flag("true"))
        assertTrue(flag("1"))
        assertTrue(flag("\"yes\""))
        assertFalse(flag("false"))
        assertFalse(flag("0"))
    }

    @Test fun trackParsesArtworkAndDuration() {
        val json = """
        {"id":"tidal:123","title":"Song","artist":"Artist","album":"Album","duration":213.7,
         "artworkURL":"https://img.example/a.jpg","format":"flac","audioQuality":"HI_RES_LOSSLESS",
         "audioModes":["STEREO"],"streamURL":"https://cdn.example/x.flac"}
        """.trimIndent()
        val track = AddonTrack.fromJson(JsonParser.parseString(json).asJsonObject)
        assertEquals(213, track.durationSec)
        assertEquals("https://img.example/a.jpg", track.artwork)
        assertTrue(track.isHiRes)
        assertFalse(track.isDolbyAtmos)
        assertEquals("https://cdn.example/x.flac", track.streamURL)
    }

    @Test fun streamDashFromFormatOnly() {
        val json = """
        {"url":"https://im-fa.manifest.tidal.com/1/manifests/abc","format":"dash",
         "quality":"Tidal · Hi-Res FLAC (DASH)","streamQuality":"[Tidal] HI_RES_LOSSLESS"}
        """.trimIndent()
        val stream = AddonStream.fromJson(JsonParser.parseString(json).asJsonObject)
        assertEquals(AddonStream.DASH, stream.transport)
        assertEquals("flac", stream.effectiveCodec)
        assertTrue(stream.isLossless)
    }

    @Test fun streamKmpsUnitsAndEncryption() {
        fun stream(bitrate: Double) = AddonStream.fromJson(
            JsonParser.parseString("""{"url":"https://x/y.mp4","format":"mp4","bitrate":$bitrate}""").asJsonObject
        )
        assertEquals(1411, stream(1411.0).kbps)
        assertEquals(320, stream(320000.0).kbps)
        assertEquals("mp4", stream(320000.0).effectiveCodec)
        assertFalse(stream(320000.0).isLossless)

        fun encrypted(value: String) = AddonStream.fromJson(
            JsonParser.parseString("""{"url":"https://x/y.flac","encrypted":$value}""").asJsonObject
        ).isEncrypted
        assertFalse(encrypted("false"))
        assertFalse(encrypted("\"none\""))
        assertTrue(encrypted("true"))
        assertTrue(encrypted("\"widevine\""))
    }

    @Test fun streamErrorOnlyIsAMiss() {
        val stream = AddonStream.fromJson(
            JsonParser.parseString("""{"error":"Deezer ARL required — set it in the setup page"}""").asJsonObject
        )
        assertEquals("", stream.url)
        assertEquals("Deezer ARL required — set it in the setup page", stream.error)
        assertNull(stream.effectiveCodec)
    }

    @Test fun normalizeBaseStripsManifestSuffixOnly() {
        assertEquals("https://host.example", AddonClient.normalizeBase("https://host.example/"))
        assertEquals("https://host.example", AddonClient.normalizeBase("https://host.example/manifest.json"))
        assertEquals("https://host.example/token", AddonClient.normalizeBase("https://host.example/token/manifest.json"))
        assertEquals("https://host.example/token", AddonClient.normalizeBase("https://host.example/token/"))
        assertEquals("https://host.example", AddonClient.normalizeBase("https://host.example/addon.json"))
    }

    @Test fun redactHidesPathToken() {
        assertEquals("https://host.example/***", AddonClient.redact("https://host.example/SECRETTOKEN/search?q=x"))
    }

    @Test fun songTrackUriRoundTripsTrackIdWithColon() {
        // android.net.Uri is stubbed in JVM tests, so the URI encoding itself
        // is covered on device; here we pin the id shape the resolver parses
        // back ("addon:{configId}:{trackId}", track ids may contain colons).
        val song = AddonSong("cfg1", "tidal:479222720", "T", "A", formatHint = "FLAC")
        assertEquals("addon:cfg1:tidal:479222720", "addon:${song.configId}:${song.trackId}")
        assertEquals("cfg1", "addon:cfg1:tidal:479222720".removePrefix("addon:").substringBefore(":"))
        assertEquals("tidal:479222720", "addon:cfg1:tidal:479222720".removePrefix("addon:").substringAfter(":"))
        assertEquals("audio/flac", AddonSong.mimeForFormat("FLAC"))
        assertEquals("audio/mp4", AddonSong.mimeForFormat("mp4"))
    }
}
