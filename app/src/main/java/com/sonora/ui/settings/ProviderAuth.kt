package com.sonora.ui.settings

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.sonora.BuildConfig
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import kotlinx.coroutines.*
import org.json.JSONObject
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.util.Base64
import javax.net.ssl.HttpsURLConnection

internal val redirect = "https://${BuildConfig.SPOTIFY_REDIRECT_HOST}/spotify/callback"
private val encoder = Base64.getUrlEncoder().withoutPadding()
private fun random() = encoder.encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })
internal fun challenge(verifier: String): String = encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

internal class SpotifyLogin(private val callback: String = redirect) {
    val state = random()
    val verifier = random()
    val result = CompletableDeferred<String>()
    fun uri(): Uri = AuthorizationRequest.Builder(BuildConfig.SPOTIFY_CLIENT_ID, AuthorizationResponse.Type.CODE, callback)
        .setState(state).setShowDialog(true).setScopes(arrayOf("app-remote-control", "user-read-private"))
        .setCustomParam("code_challenge_method", "S256").setCustomParam("code_challenge", challenge(verifier)).build().toUri()

    fun accept(uri: Uri?) {
        val code = runCatching {
            require(uri != null && uri.toString().substringBefore('?') == callback && uri.fragment == null)
            require(uri.getQueryParameters("state").single() == state && "error" !in uri.queryParameterNames)
            uri.getQueryParameters("code").single().also { require(it.isNotBlank()) }
        }.getOrDefault("")
        result.complete(code)
    }
    companion object { var current: SpotifyLogin? = null }
}

class SpotifyCallback : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SpotifyLogin.current?.accept(intent.data)
        finish()
    }
}

private fun request(url: String, bearer: String? = null, form: String? = null): JSONObject {
    val connection = URL(url).openConnection() as HttpsURLConnection
    try {
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        connection.connectTimeout = 10000
        connection.readTimeout = 10000
        if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
        if (form != null) {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.outputStream.use { it.write(form.toByteArray()) }
        }
        check(connection.responseCode == 200)
        return JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
    } finally { connection.disconnect() }
}

internal class SpotifyGrant(val token: String, val refresh: String, val expiry: Long, val scope: String) {
    fun profile(): Profile {
        val me = request("https://api.spotify.com/v1/me", token)
        require(!me.isNull("id") && expiry > System.currentTimeMillis())
        val id = me.getString("id")
        return Profile(SPOTIFY, id, me.optString("display_name").takeUnless { it.isBlank() || it == "null" } ?: id,
            expiry, scope, token, refresh)
    }
}

internal fun exchange(login: SpotifyLogin? = null, code: String = "", previous: Profile? = null): SpotifyGrant {
    val form = Uri.Builder().appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
    if (previous == null) {
        require(login != null && code.isNotBlank())
        form.appendQueryParameter("grant_type", "authorization_code").appendQueryParameter("code", code)
            .appendQueryParameter("redirect_uri", redirect).appendQueryParameter("code_verifier", login.verifier)
    } else {
        require(previous.refresh.isNotBlank())
        form.appendQueryParameter("grant_type", "refresh_token").appendQueryParameter("refresh_token", previous.refresh)
    }
    val json = request("https://accounts.spotify.com/api/token", form = form.build().encodedQuery)
    val scope = json.optString("scope", previous?.scope.orEmpty())
    require("app-remote-control" in scope.split(' ') && json.getString("token_type").equals("Bearer", true))
    return SpotifyGrant(json.getString("access_token"), json.optString("refresh_token", previous?.refresh.orEmpty()),
        System.currentTimeMillis() + json.getInt("expires_in") * 1000L, scope)
}

internal suspend fun googleIdentity(context: Context): Profile? {
    val nonce = random()
    val client = BuildConfig.GOOGLE_WEB_CLIENT_ID
    val option = GetSignInWithGoogleOption.Builder(client).setNonce(nonce).build()
    val credential = try {
        CredentialManager.create(context).getCredential(context, GetCredentialRequest(listOf(option))).credential
    } catch (_: androidx.credentials.exceptions.NoCredentialException) { return null }
    require(credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL)
    val token = GoogleIdTokenCredential.createFrom(credential.data).idToken
    return withContext(Dispatchers.IO) {
        val parts = token.split('.')
        require(parts.size == 3)
        fun decode(index: Int) = Base64.getUrlDecoder().decode(parts[index])
        val header = JSONObject(decode(0).decodeToString())
        require(header.getString("alg") == "RS256")
        val pem = request("https://www.googleapis.com/oauth2/v1/certs").getString(header.getString("kid"))
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(pem.byteInputStream())
        Signature.getInstance("SHA256withRSA").run {
            initVerify(cert)
            update(token.substringBeforeLast('.').toByteArray())
            require(verify(decode(2)))
        }
        val claims = JSONObject(decode(1).decodeToString())
        require(claims.getString("iss") in listOf("accounts.google.com", "https://accounts.google.com"))
        require(claims.getString("aud") == client && claims.getString("nonce") == nonce)
        val expiry = claims.getLong("exp") * 1000L
        require(expiry > System.currentTimeMillis())
        Profile(YOUTUBE, claims.getString("sub"), claims.optString("name").ifBlank { claims.getString("email") }, expiry, "Google identity only")
    }
}
