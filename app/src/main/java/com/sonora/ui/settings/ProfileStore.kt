package com.sonora.ui.settings

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal const val SPOTIFY = "com.spotify.music"
internal const val YOUTUBE = "com.google.android.apps.youtube.music"

internal class Profile(val provider: String, val id: String, val name: String, val expires: Long,
    val scope: String, val access: String = "", val refresh: String = "", val checked: Long = System.currentTimeMillis()) {
    init { require(id.isNotBlank() && name.isNotBlank()) }
    val expired get() = expires <= System.currentTimeMillis() + 30_000
}

internal class ProfileStore(context: Context, private val provider: String) {
    private val alias = "sonora.profile.$provider"
    private val file = AtomicFile(File(context.noBackupFilesDir, alias))
    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key() = keys().getKey(alias, null) as SecretKey? ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
        init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        generateKey()
    }
    fun clear() {
        file.delete()
        keys().deleteEntry(alias)
    }
    fun save(p: Profile) {
        require(provider == p.provider && !p.expired)
        val json = JSONObject().put("id", p.id).put("name", p.name).put("expires", p.expires)
            .put("scope", p.scope).put("access", p.access).put("refresh", p.refresh).put("checked", p.checked)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(json.toString().toByteArray())
        val output = file.startWrite()
        try {
            output.write(bytes)
            file.finishWrite(output)
        } catch (e: Exception) {
            file.failWrite(output)
            throw e
        }
    }
    fun read(): Profile? {
        if (!file.baseFile.exists()) return null
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        }
        return with(JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString())) {
            Profile(provider, getString("id"), getString("name"), getLong("expires"), getString("scope"),
                getString("access"), getString("refresh"), getLong("checked"))
        }
    }
}
