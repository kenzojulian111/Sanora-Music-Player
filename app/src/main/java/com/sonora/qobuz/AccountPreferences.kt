package com.sonora.qobuz

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow

enum class QobuzQualityTier(val formatId: Int, val label: String) {
    CD(6, "16/44.1"), HIRES(7, "24/96"), STUDIO(27, "24/192")
}

enum class QobuzAuthState { SIGNED_OUT, ACTIVE, EXPIRED }

@Suppress("DEPRECATION")
internal class AccountPreferences(context: Context) {
    private val prefs = EncryptedSharedPreferences.create(context, "account_prefs",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
    private fun field(key: String) = prefs.getString(key, "").orEmpty()
    val appId get() = field("appId")
    val secret get() = field("secret")
    val token get() = field("token")
    val name get() = field("displayName")
    val subscription get() = field("tier")
    val state = MutableStateFlow(when {
        token.isNotEmpty() -> QobuzAuthState.ACTIVE
        prefs.getBoolean("expired", false) -> QobuzAuthState.EXPIRED
        else -> QobuzAuthState.SIGNED_OUT
    })
    var quality: QobuzQualityTier
        get() = QobuzQualityTier.entries.firstOrNull { it.formatId == prefs.getInt("format",27) } ?: QobuzQualityTier.STUDIO
        set(value) { prefs.edit().putInt("format", value.formatId).apply() }
    fun save(id: String, key: String, token: String, user: String, name: String, tier: String) {
        require(token.isNotBlank())
        prefs.edit().putString("appId",id).putString("secret",key).putString("token",token)
            .putString("user",user).putString("displayName",name).putString("tier",tier).putBoolean("expired",false).apply()
        state.value = QobuzAuthState.ACTIVE
    }
    fun clear(expired: Boolean) {
        prefs.edit().remove("token").remove("user").remove("displayName").remove("tier")
            .putBoolean("expired",expired).apply {
                if (!expired) remove("appId").remove("secret")
            }.apply()
        state.value = if (expired) QobuzAuthState.EXPIRED else QobuzAuthState.SIGNED_OUT
    }
    fun redactedSnapshot() = mapOf("qobuzAuthToken" to if(token.isEmpty()) "" else "****", "state" to state.value.name)
}
