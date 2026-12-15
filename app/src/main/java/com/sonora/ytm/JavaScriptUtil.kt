package com.sonora.ytm

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Base64

/**
 * Parses the raw challenge data obtained from the Create endpoint and returns
 * an object that can be embedded in a JavaScript snippet.
 */
fun parseChallengeData(rawChallengeData: String): String {
    val scrambled = JsonParser.parseString(rawChallengeData).asJsonArray

    val challengeData: JsonArray =
        if (scrambled.size() > 1 && scrambled[1].isJsonPrimitive && scrambled[1].asJsonPrimitive.isString) {
            JsonParser.parseString(descramble(scrambled[1].asString)).asJsonArray
        } else {
            scrambled[0].asJsonArray
        }

    fun field(index: Int): String = challengeData[index].asString
    fun wrapped(index: Int) =
        challengeData[index].takeIf { !it.isJsonNull }?.asJsonArray
            ?.firstOrNull { it.isJsonPrimitive && it.asJsonPrimitive.isString }

    val interpreter = JsonObject()
    val wrappedValue = wrapped(1)
    if (wrappedValue != null) interpreter.addProperty("privateDoNotAccessOrElseSafeScriptWrappedValue", wrappedValue.asString)
    else interpreter.add("privateDoNotAccessOrElseSafeScriptWrappedValue", JsonNull.INSTANCE)
    val wrappedUrl = wrapped(2)
    if (wrappedUrl != null) interpreter.addProperty("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue", wrappedUrl.asString)
    else interpreter.add("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue", JsonNull.INSTANCE)

    return JsonObject().apply {
        addProperty("messageId", field(0))
        add("interpreterJavascript", interpreter)
        addProperty("interpreterHash", field(3))
        addProperty("program", field(4))
        addProperty("globalName", field(5))
        addProperty("clientExperimentsStateBlob", field(7))
    }.toString()
}

/**
 * Parses the raw integrity token data obtained from the GenerateIT endpoint
 * to a JavaScript `Uint8Array` that can be embedded directly in JavaScript,
 * and a [Long] representing the duration of this token in seconds.
 */
fun parseIntegrityTokenData(rawIntegrityTokenData: String): Pair<String, Long> {
    val data = JsonParser.parseString(rawIntegrityTokenData).asJsonArray
    return base64ToU8(data[0].asString) to data[1].asLong
}

/**
 * Converts a string (usually the identifier used as input to `obtainPoToken`)
 * to a JavaScript `Uint8Array` that can be embedded directly in JavaScript.
 */
fun stringToU8(identifier: String): String = newUint8Array(identifier.toByteArray())

/**
 * Takes the poToken encoded as a sequence of bytes represented as integers
 * separated by commas (e.g. "97,98,99" would be "abc"), which is the output
 * of `Uint8Array::toString()` in JavaScript, and converts it to the specific
 * base64 representation for poTokens.
 */
fun u8ToBase64(poToken: String): String {
    val bytes = poToken.split(",").map { it.toUByte().toByte() }.toByteArray()
    return Base64.getEncoder().encodeToString(bytes)
        .replace("+", "-").replace("/", "_").trimEnd('=')
}

/**
 * Takes the scrambled challenge, decodes it from base64, adds 97 to each byte.
 */
private fun descramble(scrambledChallenge: String): String =
    base64ToByteString(scrambledChallenge)
        .map { (it + 97).toByte() }
        .toByteArray()
        .decodeToString()

/**
 * Decodes a base64 string encoded in the specific base64 representation used
 * by YouTube, and returns a JavaScript `Uint8Array` that can be embedded
 * directly in JavaScript code.
 */
private fun base64ToU8(base64: String): String = newUint8Array(base64ToByteString(base64))

private fun newUint8Array(contents: ByteArray): String =
    "new Uint8Array([" + contents.joinToString(separator = ",") { it.toUByte().toString() } + "])"

/**
 * Decodes a base64 string encoded in the specific base64 representation used
 * by YouTube. The standard decoder wants padding the URL-safe form drops, so
 * it is restored before decoding.
 */
private fun base64ToByteString(base64: String): ByteArray {
    val normalized = base64
        .replace('-', '+')
        .replace('_', '/')
        .replace('.', '=')
    val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
    return runCatching { Base64.getDecoder().decode(padded) }
        .getOrElse { throw PoTokenException("Cannot base64 decode", it) }
}
