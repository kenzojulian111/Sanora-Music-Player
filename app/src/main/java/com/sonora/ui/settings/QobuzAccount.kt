package com.sonora.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.sonora.qobuz.QobuzApiClient
import com.sonora.qobuz.QobuzAuthState
import com.sonora.qobuz.QobuzQualityTier
import kotlinx.coroutines.*

@Composable
internal fun QobuzAccount() {
    val context = LocalContext.current
    val result by produceState<Result<QobuzApiClient>?>(null, context) {
        value = withContext(Dispatchers.IO) { runCatching { QobuzApiClient.get(context) } }
    }
    val client = result?.getOrNull()
    if (client == null) {
        Text(if (result == null) "Loading account…" else "Secure account storage unavailable")
        return
    }
    val account = client.account
    val state by account.state.collectAsState()
    if (state == QobuzAuthState.ACTIVE) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                listOf(account.name, account.subscription).filter { it.isNotBlank() }.joinToString(" · "),
                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            )
            TextButton(onClick = { client.logout() }) { Text("Sign out") }
        }
    } else {
        if (state == QobuzAuthState.EXPIRED) {
            Text("Session expired. Sign in again to stream.")
        }
        key(state) { QobuzLogin(client) }
    }
    var quality by remember(account) { mutableStateOf(account.quality) }
    var expanded by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Maximum FLAC quality", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        TextButton(onClick = { expanded = true }) { Text(quality.label + " ▾") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            QobuzQualityTier.entries.forEach { tier ->
                DropdownMenuItem(text = { Text(tier.label.replace("/", " bit / ") + " kHz") }, onClick = {
                    account.quality = tier
                    quality = tier
                    expanded = false
                })
            }
        }
    }
}

@Composable
private fun QobuzLogin(client: QobuzApiClient) {
    var open by remember { mutableStateOf(false) }
    if (!open) {
        TextButton(onClick = { open = true }) { Text("Sign in to Qobuz") }
        if (client.account.appId.isNotBlank()) {
            TextButton(onClick = { client.logout() }) { Text("Forget API configuration") }
        }
        return
    }
    val scope = rememberCoroutineScope()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var appId by remember { mutableStateOf(client.account.appId) }
    var secret by remember { mutableStateOf(client.account.secret) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Text("Use your authorized Qobuz API configuration.", style = MaterialTheme.typography.bodySmall)
    OutlinedTextField(appId, { appId = it }, Modifier.fillMaxWidth(), enabled = !busy,
        singleLine = true, label = { Text("App ID") })
    OutlinedTextField(secret, { secret = it }, Modifier.fillMaxWidth(), enabled = !busy,
        singleLine = true, label = { Text("App secret") }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    OutlinedTextField(email, { email = it }, Modifier.fillMaxWidth(), enabled = !busy,
        singleLine = true, label = { Text("Email") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
    OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), enabled = !busy,
        singleLine = true, label = { Text("Password") }, visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
    if (failed) Text("Sign-in failed. Check your connection, credentials and API configuration.",
        color = MaterialTheme.colorScheme.error)
    Button(enabled = !busy && listOf(email, password, appId, secret).all { it.isNotBlank() }, onClick = {
        busy = true
        failed = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { client.login(email, password, appId.trim(), secret.trim()) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } finally {
                password = ""
                busy = false
            }
        }
    }) { Text(if (busy) "Signing in…" else "Sign in") }
    TextButton(enabled = !busy, onClick = { open = false }) { Text("Cancel") }
}
