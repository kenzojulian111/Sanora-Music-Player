package com.sonora.ui.settings

import com.sonora.ui.glass.*

import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sonora.qobuz.QobuzApiClient
import com.sonora.qobuz.QobuzAuthState
import com.sonora.qobuz.QobuzQualityTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val qobuzGold = Color(0xFFE3C57E)

@Composable
internal fun QobuzAccount(onStatusChanged: (ServiceConnectionStatus) -> Unit = {}) {
    val context = LocalContext.current
    val result by produceState<Result<QobuzApiClient>?>(null, context) {
        value = withContext(Dispatchers.IO) { runCatching { QobuzApiClient.get(context) } }
    }
    val client = result?.getOrNull()
    if (client == null) {
        LaunchedEffect(result) {
            onStatusChanged(if (result == null) ServiceConnectionStatus.Checking else ServiceConnectionStatus.Unavailable)
        }
        Text(if (result == null) stringResource(R.string.loading_account) else stringResource(R.string.secure_error),
            style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .62f))
        return
    }

    val account = client.account
    val state by account.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { onStatusChanged(qobuzConnectionStatus(state)) }

    if (state == QobuzAuthState.ACTIVE) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(
                listOf(account.name, account.subscription).filter { it.isNotBlank() }.joinToString(" · ")
                    .ifBlank { "Qobuz account" },
                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { client.logout() }) { Text("Disconnect") }
        }
    } else {
        if (state == QobuzAuthState.EXPIRED) {
            Text(stringResource(R.string.login_expired), color = qobuzGold,
                style = MaterialTheme.typography.bodySmall)
        }
        key(state) { QobuzLogin(client) }
    }

    var quality by remember(account) { mutableStateOf(account.quality) }
    var expanded by remember { mutableStateOf(false) }
    HorizontalDivider(color = Color.White.copy(alpha = .07f))
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text("Max FLAC quality", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(
            onClick = { expanded = true },
            modifier = Modifier.height(36.dp),
            shape = CircleShape,
            border = BorderStroke(1.dp, qobuzGold.copy(alpha = .28f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = qobuzGold),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) { Text(quality.label + " ▾", style = MaterialTheme.typography.labelMedium) }
        GlassDropdownMenu(expanded, onDismissRequest = { expanded = false }) {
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
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().height(44.dp),
            shape = CircleShape,
            border = BorderStroke(1.dp, qobuzGold.copy(alpha = .3f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = qobuzGold),
        ) { Text("Connect Qobuz") }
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
    Text(stringResource(R.string.api_help), style = MaterialTheme.typography.bodySmall,
        color = Color.White.copy(alpha = .62f))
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
    if (failed) Text(stringResource(R.string.login_failed),
        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    Button(
        enabled = !busy && listOf(email, password, appId, secret).all { it.isNotBlank() },
        colors = ButtonDefaults.buttonColors(containerColor = qobuzGold, contentColor = Color(0xFF17130A)),
        onClick = {
            busy = true
            failed = false
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { client.login(email, password, appId.trim(), secret.trim()) }
                    open = false
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                } finally {
                    password = ""
                    busy = false
                }
            }
        },
    ) { Text(if (busy) "Signing in…" else "Sign in", style = MaterialTheme.typography.labelLarge) }
    TextButton(enabled = !busy, onClick = { open = false }) { Text("Cancel") }
}
