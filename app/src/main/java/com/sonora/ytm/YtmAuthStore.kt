package com.sonora.ytm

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

/** One Personal or Brand identity available under a Google login. */
data class YtmProfile(
    val profileId: String,
    val name: String,
    val pageId: String? = null,
    val dataSyncId: String? = null,
    val authUser: String? = null,
    val visitorData: String? = null,
    val clientVersion: String? = null,
    val isBrandAccount: Boolean = false,
    val avatarUrl: String? = null,
    val handle: String = "",
)

/** A Google login kept independently from every other captured login. */
data class YtmAccountSession(
    val accountId: String,
    val cookie: String,
    val name: String = "",
    val profiles: List<YtmProfile> = emptyList(),
    val activeProfileId: String? = null,
) {
    val activeProfile: YtmProfile?
        get() = profiles.firstOrNull { it.profileId == activeProfileId } ?: profiles.firstOrNull()
}

/**
 * A session lifted out of the login WebView: the cookie, plus who the page
 * being looked at says it is (read from the page's own `ytcfg`).
 */
data class CapturedYtmSession(
    val cookie: String,
    val pageId: String?,
    val dataSyncId: String?,
    val authUser: String?,
    val visitorData: String?,
    val clientVersion: String?,
    val loggedIn: Boolean,
)

/**
 * Encrypted-at-rest registry of YouTube Music sessions.
 *
 * Follows the same pattern as SONORA's ProfileStore (AndroidKeyStore AES-GCM
 * file in noBackupFilesDir): the cookie grants full access to the account, so
 * it never goes in plain prefs, never in a backup export, and the app's
 * backup rules already exclude this storage from cloud backup.
 */
class YtmAuthStore(context: Context) {
    private val app = context.applicationContext
    private val alias = "sonora.ytm.sessions"
    private val file = AtomicFile(File(app.noBackupFilesDir, alias))

    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun key(): SecretKey = keys().getKey(alias, null) as SecretKey? ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        )
        generateKey()
    }

    private fun readPlain(): JSONObject {
        if (!file.baseFile.exists()) return JSONObject().put("sessions", JSONArray())
        val bytes = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        }
        return runCatching { JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()) }
            .getOrDefault(JSONObject().put("sessions", JSONArray()))
    }

    private fun writePlain(root: JSONObject) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes = cipher.iv + cipher.doFinal(root.toString().toByteArray())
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
    fun sessions(): List<YtmAccountSession> = parseSessions(readPlain())

    private fun parseSessions(root: JSONObject): List<YtmAccountSession> {
        val array = root.optJSONArray("sessions") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val cookie = item.optString("cookie")
                if (cookie.isBlank()) continue
                val profiles = item.optJSONArray("profiles") ?: JSONArray()
                add(
                    YtmAccountSession(
                        accountId = item.optString("id", sessionId(cookie, null)),
                        cookie = cookie,
                        name = item.optString("name"),
                        activeProfileId = item.optString("activeProfileId").ifBlank { null },
                        profiles = buildList {
                            for (p in 0 until profiles.length()) {
                                val v = profiles.optJSONObject(p) ?: continue
                                val name = v.optString("name").ifBlank { "Personal" }
                                add(
                                    YtmProfile(
                                        profileId = v.optString("id", profileId(null, null, name)),
                                        name = name,
                                        pageId = v.optString("pageId").ifBlank { null },
                                        dataSyncId = v.optString("dataSyncId").ifBlank { null },
                                        authUser = v.optString("authUser").ifBlank { null },
                                        visitorData = v.optString("visitorData").ifBlank { null },
                                        clientVersion = v.optString("clientVersion").ifBlank { null },
                                        isBrandAccount = v.optBoolean("brand"),
                                        avatarUrl = v.optString("avatarUrl").ifBlank { null },
                                        handle = v.optString("handle").ifBlank { "" },
                                    )
                                )
                            }
                        },
                    )
                )
            }
        }
    }

    private fun saveAll(sessions: List<YtmAccountSession>, activeAccountId: String?) {
        val array = JSONArray()
        sessions.forEach { s ->
            array.put(
                JSONObject().apply {
                    put("id", s.accountId); put("cookie", s.cookie); put("name", s.name)
                    put("activeProfileId", s.activeProfileId)
                    put("profiles", JSONArray().apply {
                        s.profiles.forEach { p ->
                                put(JSONObject().apply {
                                    put("id", p.profileId); put("name", p.name)
                                    put("pageId", p.pageId); put("dataSyncId", p.dataSyncId)
                                    put("authUser", p.authUser); put("visitorData", p.visitorData)
                                    put("clientVersion", p.clientVersion); put("brand", p.isBrandAccount)
                                    put("avatarUrl", p.avatarUrl); put("handle", p.handle)
                                })
                        }
                    })
                }
            )
        }
        writePlain(JSONObject().put("sessions", array).put("activeAccountId", activeAccountId))
        changes.value = changes.value + 1
    }

    @Synchronized
    fun activeAccountId(): String? = readPlain().optString("activeAccountId").ifBlank { null }

    @Synchronized
    fun activeSession(): YtmAccountSession? {
        // Resolve the selected account and the sessions from a single snapshot.
        val root = readPlain()
        val activeId = root.optString("activeAccountId")
        val all = parseSessions(root)
        return all.firstOrNull { it.accountId == activeId } ?: all.firstOrNull()
    }

    /** The session + profile requests should be made as right now. */
    @Synchronized
    fun activeProfileWithSession(): Pair<YtmAccountSession, YtmProfile?>? =
        activeSession()?.let { it to it.activeProfile }

    val isSignedIn: Boolean
        @Synchronized get() = activeSession()?.cookie?.let { hasApiSid(it) } == true

    /**
     * Records a freshly captured login. A new session for the same account
     * replaces its cookie and merges the captured profile; other accounts are
     * untouched. The captured profile becomes active.
     */
    @Synchronized
    fun upsert(captured: CapturedYtmSession, displayName: String = "Personal") {
        require(captured.loggedIn && hasApiSid(captured.cookie)) { "Captured session is not signed in" }
        val dataSyncId = captured.pageId ?: normalizeDataSyncId(captured.dataSyncId)
        val profile = YtmProfile(
            profileId = profileId(captured.pageId, dataSyncId, displayName),
            name = displayName,
            pageId = captured.pageId,
            dataSyncId = dataSyncId,
            authUser = captured.authUser,
            visitorData = captured.visitorData,
            clientVersion = captured.clientVersion,
            isBrandAccount = captured.pageId != null,
        )
        val accountId = sessionId(captured.cookie, dataSyncId)
        val all = sessions().toMutableList()
        val index = all.indexOfFirst { it.accountId == accountId }
        val merged = if (index >= 0) {
            val old = all[index]
            val profiles = old.profiles.filter { it.profileId != profile.profileId } + profile
            old.copy(cookie = captured.cookie, profiles = profiles, activeProfileId = profile.profileId)
        } else {
            YtmAccountSession(accountId, captured.cookie, displayName, listOf(profile), profile.profileId)
        }
        if (index >= 0) all[index] = merged else all += merged
        saveAll(all, accountId)
    }

    @Synchronized
    fun select(accountId: String, profileId: String?) {
        val all = sessions().map {
            if (it.accountId == accountId && profileId != null) it.copy(activeProfileId = profileId) else it
        }
        saveAll(all, accountId)
    }

    /** Enriches/renames a stored profile (e.g. names learned from accounts_list). */
    @Synchronized
    fun updateProfile(accountId: String, updated: YtmProfile) {
        val all = sessions().map { s ->
            if (s.accountId != accountId) s
            else s.copy(profiles = s.profiles.map { if (it.profileId == updated.profileId) updated else it })
        }
        saveAll(all, activeAccountId())
    }

    /** Adds or replaces one channel profile under an existing login and activates it. */
    @Synchronized
    fun upsertChannel(accountId: String, profile: YtmProfile) {
        val all = sessions().map { s ->
            if (s.accountId != accountId) s
            else s.copy(
                profiles = s.profiles.filter { it.profileId != profile.profileId } + profile,
                activeProfileId = profile.profileId,
            )
        }
        saveAll(all, accountId)
    }

    @Synchronized
    fun removeAccount(accountId: String) {
        val remaining = sessions().filterNot { it.accountId == accountId }
        val nextActive = remaining.firstOrNull()?.accountId
        saveAll(remaining, nextActive)
        // The in-app browser keeps its own copy of the Google login; leaving it
        // would silently sign the next sign-in back in as the removed account.
        YtmBrowserSession.clearGoogleCookies()
    }

    @Synchronized
    fun signOutAll() {
        saveAll(emptyList(), null)
        YtmBrowserSession.clearGoogleCookies()
    }

    companion object {
        val changes = kotlinx.coroutines.flow.MutableStateFlow(0L)
        /**
         * Whether a cookie header carries a secret InnerTube requests can be
         * signed with. Matched on the cookie *name*: `__Secure-3PAPISID`
         * contains the substring "SAPISID", so a substring test would accept a
         * jar that cannot actually sign a request.
         */
        fun hasApiSid(cookieHeader: String): Boolean =
            cookieHeader.split(';').any { entry ->
                val name = entry.substringBefore('=').trim()
                val value = entry.substringAfter('=', "").trim()
                name in API_SID_NAMES && value.isNotEmpty()
            }

        private val API_SID_NAMES = setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

        internal fun sessionId(cookie: String, dataSyncId: String?): String =
            dataSyncId?.takeIf { it.isNotBlank() } ?: sha256(cookie).take(24)

        internal fun profileId(pageId: String?, dataSyncId: String?, name: String): String =
            pageId ?: dataSyncId ?: "profile:${sha256(name).take(16)}"

        fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}

/**
 * Value accepted by InnerTube as `context.user.onBehalfOfUser`.
 * YouTube commonly exposes `DATASYNC_ID` as `account||delegated`; the second
 * half is the active identity, while plain accounts can leave it empty.
 */
fun normalizeDataSyncId(raw: String?): String? {
    val value = raw?.takeIf { it.isNotBlank() } ?: return null
    if (!value.contains("||")) return value
    return value.substringAfter("||").takeIf { it.isNotBlank() }
        ?: value.substringBefore("||").takeIf { it.isNotBlank() }
}
