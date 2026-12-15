package com.sonora.addon

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One configured addon server. [baseUrl] may carry a token in its path, so it is stored encrypted. */
data class AddonConfig(
    val id: String,
    val baseUrl: String,
    val name: String = "",
    val pickedQuality: String? = null,
) {
    val displayName: String get() = name.ifBlank { AddonClient.hostOf(baseUrl) }
    val host: String get() = AddonClient.hostOf(baseUrl)
}

/**
 * Encrypted-at-rest registry of configured addon servers, following the same
 * pattern as SONORA's other credential stores (AndroidKeyStore AES-GCM file
 * in noBackupFilesDir): an addon URL can contain a private token in its path,
 * so it never goes in plain prefs or a backup export.
 */
class AddonStore(context: Context) {
    private val app = context.applicationContext
    private val alias = "sonora.addons"
    private val file = AtomicFile(File(app.noBackupFilesDir, alias))

    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(): SecretKey =
        keys().getKey(alias, null) as SecretKey? ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
            )
            generateKey()
        }

    private fun readPlain(): JSONArray {
        if (!file.baseFile.exists()) return JSONArray()
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        }
        return runCatching { JSONArray(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()) }
            .getOrDefault(JSONArray())
    }

    private fun writePlain(array: JSONArray) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(array.toString().toByteArray())
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }

    @Synchronized
    fun list(): List<AddonConfig> {
        val array = readPlain()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val baseUrl = item.optString("baseUrl")
                if (baseUrl.isBlank()) continue
                add(
                    AddonConfig(
                        id = item.optString("id", idFor(baseUrl)),
                        baseUrl = baseUrl,
                        name = item.optString("name"),
                        pickedQuality = item.optString("pickedQuality").ifBlank { null },
                    )
                )
            }
        }
    }

    private fun saveAll(configs: List<AddonConfig>) {
        val array = JSONArray()
        configs.forEach { config ->
            array.put(
                JSONObject().apply {
                    put("id", config.id); put("baseUrl", config.baseUrl); put("name", config.name)
                    put("pickedQuality", config.pickedQuality)
                }
            )
        }
        writePlain(array)
    }

    @Synchronized
    fun find(id: String): AddonConfig? = list().firstOrNull { it.id == id }

    /** Adds (or returns the existing entry for) a normalized base URL. */
    @Synchronized
    fun add(rawBaseUrl: String, name: String = ""): AddonConfig {
        val baseUrl = AddonClient.normalizeBase(rawBaseUrl)
        val existing = list().firstOrNull { it.baseUrl == baseUrl }
        if (existing != null) return existing
        val config = AddonConfig(id = idFor(baseUrl), baseUrl = baseUrl, name = name)
        saveAll(list() + config)
        return config
    }

    @Synchronized
    fun remove(id: String) {
        saveAll(list().filterNot { it.id == id })
    }

    @Synchronized
    fun update(id: String, name: String? = null, pickedQuality: String? = null) {
        saveAll(list().map { config ->
            if (config.id != id) config
            else config.copy(
                name = name ?: config.name,
                pickedQuality = pickedQuality ?: config.pickedQuality,
            )
        })
    }

    companion object {
        internal fun idFor(baseUrl: String): String =
            MessageDigest.getInstance("SHA-256").digest(baseUrl.toByteArray())
                .joinToString("") { "%02x".format(it) }.take(16)
    }
}
