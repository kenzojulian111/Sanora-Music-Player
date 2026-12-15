package com.sonora.ui.settings

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.sonora.BuildConfig
import kotlinx.coroutines.*
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ProviderAccount(pkg: String, name: String, installed: Boolean, select: (String?) -> Unit, remote: Boolean) {
    if (pkg == "com.qobuz.music") {
        QobuzAccount()
        return
    }
    val spotify = pkg == SPOTIFY
    val configured = when (pkg) {
        SPOTIFY -> BuildConfig.SPOTIFY_CLIENT_ID.isNotBlank() && BuildConfig.SPOTIFY_REDIRECT_HOST.isNotBlank()
        YOUTUBE -> BuildConfig.GOOGLE_WEB_CLIENT_ID.isNotBlank()
        else -> false
    }
    val capability = when (pkg) {
        SPOTIFY -> "Spotify plays audio using its active account. Check that it matches your profile."
        YOUTUBE -> "Google identity only. YouTube Music controls use Android media access separately."
        else -> "External app only"
    }
    Text(capability, style = MaterialTheme.typography.bodySmall)
    if (!configured) {
        if (spotify || pkg == YOUTUBE) Text("Account sign-in unavailable in this build", style = MaterialTheme.typography.labelSmall)
        return
    }
    val context = LocalContext.current
    val store = remember { ProfileStore(context, pkg) }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<Profile?>(null) }
    var pending by remember { mutableStateOf<Profile?>(null) }
    var grant by remember { mutableStateOf<SpotifyGrant?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var committing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(store) {
        try { saved = withContext(Dispatchers.IO) { store.read() } }
        catch (_: Exception) { error = "Profile unavailable. Disconnect and sign in again." }
        ready = true
    }
    if (!ready) return
    Text("Confirmed profiles are encrypted on this device. Disconnect removes the saved profile.", style = MaterialTheme.typography.bodySmall)
    fun cancel() {
        job?.cancel()
        job = null
        pending = null
        grant = null
        error = null
    }
    fun runAction(commit: Boolean = false, block: suspend () -> Unit) {
        error = null
        committing = commit
        job = scope.launch(start = CoroutineStart.LAZY) {
            try { block() }
            catch (_: androidx.credentials.exceptions.GetCredentialCancellationException) { }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Connection failed or permission denied. Check your account and retry." }
            finally { if (job === coroutineContext.job) job = null }
        }
        job?.start()
    }
    fun connect() {
        cancel()
        select(null)
        runAction {
            if (!spotify) {
                pending = googleIdentity(context)
                if (pending == null) error = "No Google account available. Add one in Android Settings."
            } else {
                val login = SpotifyLogin()
                SpotifyLogin.current = login
                val code = try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, login.uri()))
                    withTimeoutOrNull(300000) { login.result.await() }.orEmpty()
                } finally { if (SpotifyLogin.current === login) SpotifyLogin.current = null }
                require(code.isNotBlank())
                grant = withContext(Dispatchers.IO) { exchange(login, code) }
                pending = withContext(Dispatchers.IO) { grant!!.profile() }
            }
        }
    }
    val profile = saved
    if (profile != null) {
        Text(profile.name + if (profile.expired) " · Reconnect" else " · Connected")
        Text(profile.scope + " · Checked " + DateFormat.getDateTimeInstance().format(Date(profile.checked)), style = MaterialTheme.typography.bodySmall)
    }
    error?.let { Text(it) }
    if (job != null) {
        LinearProgressIndicator()
        if (!committing) TextButton(::cancel) { Text("Cancel") }
        return
    }
    val candidate = pending
    if (candidate != null) {
        error?.let { TextButton(::cancel) { Text("Cancel") }; return }
        ConfirmProfile(name, candidate, capability, ::cancel, ::connect) {
            runAction(commit = true) {
                val validated = withContext(Dispatchers.IO) {
                    val checked = grant?.profile() ?: candidate
                    require(checked.id == candidate.id)
                    store.save(checked)
                    checked
                }
                saved = validated
                pending = null
                grant = null
                if (spotify && installed) select(REMOTE)
            }
        }
    } else if (grant != null) {
        TextButton({ runAction { pending = withContext(Dispatchers.IO) { grant!!.profile() } } }) { Text("Retry profile") }
        TextButton(::cancel) { Text("Cancel") }
    } else {
        Row {
            TextButton(::connect) { Text(if (profile == null) "Connect $name" else "Switch Account") }
            if (profile != null || error != null) TextButton({
                select(null)
                runAction(commit = true) { withContext(Dispatchers.IO) { store.clear() }; saved = null }
            }) { Text("Disconnect") }
        }
        if (profile != null && spotify && installed) {
            TextButton({
                if (remote) select(null) else runAction {
                    val verified = withContext(Dispatchers.IO) {
                        val fresh = if (profile.expired) exchange(previous = profile)
                            else SpotifyGrant(profile.access, profile.refresh, profile.expires, profile.scope)
                        fresh.profile().also { require(it.id == profile.id); store.save(it) }
                    }
                    saved = verified
                    select(REMOTE)
                }
            }) { Text(if (remote) "Close App Remote" else "Reconnect App Remote") }
        } else if (profile != null) TextButton(::connect) { Text("Reconnect") }
    }
}

@Composable
internal fun ConfirmProfile(name: String, profile: Profile, capability: String, cancel: () -> Unit, switch: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = cancel, title = { Text("Use This Profile?") }, text = {
        Column {
            Text(name, style = MaterialTheme.typography.labelLarge)
            Text(profile.name, style = MaterialTheme.typography.titleLarge)
            Text("Account ••••" + profile.id.takeLast(3))
            Text(capability)
        }
    }, confirmButton = { Button(confirm) { Text("Use This Profile") } }, dismissButton = {
        Row {
            TextButton(switch) { Text("Switch Account") }
            TextButton(cancel) { Text("Cancel") }
        }
    })
}
