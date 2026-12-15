package com.sonora.ytm

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JavaScriptUtilTest {

    @Test fun stringToU8EncodesUtf8Bytes() {
        assertEquals("new Uint8Array([97,98,99])", stringToU8("abc"))
    }

    @Test fun u8ToBase64UsesUrlSafeAlphabetWithoutPadding() {
        assertEquals("YWJj", u8ToBase64("97,98,99"))
        // 0xFB 0xFF -> standard "+/8=" becomes url-safe "-_8"
        assertEquals("-_8", u8ToBase64("251,255"))
    }

    @Test fun parseIntegrityTokenDataDecodesBase64AndTtl() {
        // "abc" in base64 is "YWJj".
        val (u8, ttl) = parseIntegrityTokenData("""["YWJj", 3600]""")
        assertEquals("new Uint8Array([97,98,99])", u8)
        assertEquals(3600L, ttl)
    }

    @Test fun parseChallengeDataReadsPlainShape() {
        val raw = """[[ "msg1", ["interp"], ["https://example.invalid/x.js"], "hash", "program", "globalName", "unused", "blob" ]]"""
        val parsed = JsonParser.parseString(parseChallengeData(raw)).asJsonObject
        assertEquals("msg1", parsed.get("messageId").asString)
        assertEquals("hash", parsed.get("interpreterHash").asString)
        assertEquals("program", parsed.get("program").asString)
        assertEquals("globalName", parsed.get("globalName").asString)
        assertEquals("blob", parsed.get("clientExperimentsStateBlob").asString)
        val interpreter = parsed.getAsJsonObject("interpreterJavascript")
        assertEquals("interp", interpreter.get("privateDoNotAccessOrElseSafeScriptWrappedValue").asString)
        assertEquals(
            "https://example.invalid/x.js",
            interpreter.get("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue").asString,
        )
    }

    @Test fun parseChallengeDataReadsScrambledShape() {
        // Scrambled = base64 of (plainJson bytes - 97). Build it the inverse way.
        val plain = """["m",["interp2"],null,"h2","p2","g2","u","b2"]"""
        val scrambled = java.util.Base64.getEncoder()
            .encodeToString(plain.toByteArray().map { (it - 97).toByte() }.toByteArray())
        val parsed = JsonParser.parseString(parseChallengeData("""[["x"], "$scrambled"]""")).asJsonObject
        assertEquals("m", parsed.get("messageId").asString)
        assertEquals("interp2", parsed.getAsJsonObject("interpreterJavascript")
            .get("privateDoNotAccessOrElseSafeScriptWrappedValue").asString)
        assertTrue(parsed.getAsJsonObject("interpreterJavascript")
            .get("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue").isJsonNull)
    }
}
