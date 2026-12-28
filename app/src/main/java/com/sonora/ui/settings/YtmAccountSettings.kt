package com.sonora.ui.settings

import androidx.compose.ui.platform.LocalResources
import com.sonora.R
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.style.TextOverflow
import com.sonora.ui.ProfileAvatar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonora.ui.Symbol
import com.sonora.ui.SymbolButton
import com.sonora.ui.profile.accountTitle
import com.sonora.ui.profile.publicProfileHandle
import com.sonora.ytm.YtmAccountSession
import com.sonora.ytm.YtmAuthStore
import com.sonora.ytm.YtmChannel
import com.sonora.ytm.YtmInnerTubeClient
import com.sonora.ytm.YtmParser
import com.sonora.ytm.YtmProfile
import com.sonora.ytm.YtmStreamResolver
import com.sonora.ytm.YtmWebSessionMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * YouTube Music account management in Settings: saved logins and channels
 * (encrypted on this device), sign-in through the in-app Google page, and
 * channel switching through YouTube Music's own Accounts list.
 */
@Composable
internal fun YtmAccountSettings(
    profileName: String = "", profileAvatar: String? = null, profileHandle: String? = null, onProfile: (() -> Unit)? = null,
    onStatusChanged: (ServiceConnectionStatus) -> Unit = {},
) {
    val resources = LocalResources.current
    val context = LocalContext.current
    val store = remember { YtmAuthStore(context) }
    val client = remember(store) { YtmInnerTubeClient(store) }
    val scope = rememberCoroutineScope()

    var sessions by remember { mutableStateOf<List<YtmAccountSession>>(emptyList()) }
    var activeId by remember { mutableStateOf<String?>(null) }
    var loginMode by remember { mutableStateOf<YtmWebSessionMode?>(null) }
    var channels by remember { mutableStateOf<List<YtmChannel>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var manageAccounts by remember { mutableStateOf(false) }

    suspend fun refresh() {
        val loaded = withContext(Dispatchers.IO) { store.sessions() to store.activeAccountId() }
        sessions = loaded.first
        activeId = loaded.second
        onStatusChanged(youtubeMusicConnectionStatus(loaded.second, loaded.first.map { it.accountId }))
    }

    LaunchedEffect(Unit) {
        runCatching { refresh() }
            .onFailure {
                if (it !is CancellationException) {
                    error = resources.getString(R.string.accounts_failed)
                    onStatusChanged(ServiceConnectionStatus.Unavailable)
                }
            }
    }

    fun loadChannels() {
        busy = true
        error = null
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    YtmParser.parseAccountChannels(client.accountsList())
                }
            }.onSuccess { channels = it }
                .onFailure { if (it !is CancellationException) error = resources.getString(R.string.channels_failed) }
            busy = false
        }
    }

    val current = sessions.firstOrNull { it.accountId == activeId }
    val channel = current?.activeProfile
    val service = resources.getString(R.string.profile_ytm)
    val accountTitle = if (current != null) channel.accountTitle(current.name, service) else profileName
    val handle = channel?.handle.publicProfileHandle() ?: profileHandle.publicProfileHandle()
    if (current != null || profileName.isNotBlank()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ProfileAvatar(channel?.avatarUrl ?: profileAvatar, Modifier.size(48.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(accountTitle, style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (handle != null && handle != accountTitle) Text(handle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(if (current == null) "Local profile" else "YouTube Music account",
                    style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = .58f))
            }
            if (current != null) {
                TextButton({
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) { store.removeAccount(current.accountId) }
                            YtmStreamResolver.onSessionChanged()
                            channels = emptyList()
                            manageAccounts = false
                            refresh()
                        }.onFailure { if (it !is CancellationException) error = resources.getString(R.string.account_remove_failed) }
                    }
                }) { Text("Disconnect") }
                TextButton({ manageAccounts = !manageAccounts }) { Text(if (manageAccounts) "Done" else "Manage") }
            } else if (onProfile != null) {
                TextButton(onProfile) { Text("Edit") }
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        if (current == null) {
            Button(
                onClick = { loginMode = YtmWebSessionMode.SIGN_IN },
                modifier = Modifier.fillMaxWidth().height(44.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE3C57E), contentColor = Color(0xFF17130A)),
            ) { Text(if (sessions.isEmpty()) "Sign in with Google" else "Add account") }
        }

        if (sessions.isNotEmpty() && current == null) {
            TextButton({ manageAccounts = !manageAccounts }) { Text(if (manageAccounts) "Hide saved accounts" else "Manage saved accounts") }
        }
        if (manageAccounts) {
            if (current != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { loginMode = YtmWebSessionMode.SIGN_IN },
                        modifier = Modifier.weight(1f).height(44.dp), shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE3C57E), contentColor = Color(0xFF17130A)),
                    ) { Text("Add account", maxLines = 1) }
                    OutlinedButton(
                        onClick = { loginMode = YtmWebSessionMode.SWITCH_CHANNEL },
                        modifier = Modifier.weight(1f).height(44.dp), shape = CircleShape,
                        border = BorderStroke(1.dp, Color(0xFFE3C57E).copy(alpha = .28f)),
                    ) { Text("Switch channel", maxLines = 1) }
                }
                OutlinedButton(::loadChannels, Modifier.fillMaxWidth().height(42.dp), shape = CircleShape) {
                    Text("My channels")
                }
            }
            if (sessions.isNotEmpty()) Text("Listen as", style = MaterialTheme.typography.titleSmall)
            sessions.forEach { session ->
                val isActive = session.accountId == activeId
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            session.activeProfile.accountTitle(session.name, service) +
                                if (isActive) " · Active" else "",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (!isActive) TextButton({
                            scope.launch {
                                withContext(Dispatchers.IO) { store.removeAccount(session.accountId) }
                                YtmStreamResolver.onSessionChanged()
                                refresh()
                            }
                        }) { Text("Remove") }
                    }
                    session.profiles.forEach { profile ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(
                                selected = isActive && session.activeProfile?.profileId == profile.profileId,
                                onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { store.select(session.accountId, profile.profileId) }
                                        YtmStreamResolver.onSessionChanged()
                                        channels = emptyList()
                                        refresh()
                                    }
                                },
                            )
                            Column(Modifier.weight(1f)) {
                                Text(profile.accountTitle(session.name, service), style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    if (profile.isBrandAccount) "Brand channel" else "Personal account",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }

        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (manageAccounts) channels.forEach { channel ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(channel.name, style = MaterialTheme.typography.bodyMedium)
                    if (channel.subtitle.isNotBlank()) {
                        Text(channel.subtitle, style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton({
                    val account = sessions.firstOrNull { it.accountId == activeId } ?: return@TextButton
                    val profile = YtmProfile(
                        profileId = channel.pageId ?: channel.dataSyncId ?: "profile:${channel.name}",
                        name = channel.name,
                        pageId = channel.pageId,
                        dataSyncId = channel.dataSyncId,
                        authUser = account.activeProfile?.authUser,
                        isBrandAccount = channel.pageId != null,
                        avatarUrl = channel.artworkUrl,
                        handle = channel.handle.publicProfileHandle().orEmpty(),
                    )
                    scope.launch {
                        withContext(Dispatchers.IO) { store.upsertChannel(account.accountId, profile) }
                        YtmStreamResolver.onSessionChanged()
                        refresh()
                    }
                }) { Text("Use") }
            }
        }
        if (manageAccounts && sessions.size > 1) {
            TextButton({
                scope.launch {
                    withContext(Dispatchers.IO) { store.signOutAll() }
                    YtmStreamResolver.onSessionChanged()
                    channels = emptyList()
                    refresh()
                }
            }) { Text("Sign out of all accounts") }
        }
    }

    loginMode?.let { mode ->
        YtmSignInDialog(
            store = store, client = client, initialCookie = current?.cookie, mode = mode,
            onDismiss = { loginMode = null }, onSuccess = { refresh() },
        )
    }
}

@Composable
internal fun YtmSignInDialog(
    store: YtmAuthStore,
    client: YtmInnerTubeClient,
    initialCookie: String?,
    mode: YtmWebSessionMode = YtmWebSessionMode.SIGN_IN,
    onDismiss: () -> Unit,
    onSuccess: suspend () -> Unit,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var captureRequest by remember(mode) { mutableIntStateOf(0) }
    var pageReady by remember(mode) { mutableStateOf(false) }
    var loginMessage by remember(mode) { mutableStateOf<String?>(null) }
    var signingIn by remember(mode) { mutableStateOf(false) }
    Dialog(
        onDismissRequest = { if (!signingIn) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(top = 10.dp),
        ) {
            Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                SymbolButton(Symbol.Back, "Close sign-in", { if (!signingIn) onDismiss() })
                Text(
                    if (mode == YtmWebSessionMode.SIGN_IN) resources.getString(R.string.playlist_sign_in) else "Switch channel",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                )
                Button(
                    onClick = { captureRequest++ },
                    enabled = pageReady && !signingIn,
                ) { Text("Use this account") }
            }
            if (signingIn) LinearProgressIndicator(Modifier.fillMaxWidth())
            loginMessage?.let {
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = Color.White)
            }
            YtmLoginScreen(
                mode = mode,
                initialCookie = initialCookie,
                captureRequest = captureRequest,
                onPageReady = { pageReady = it },
                onCaptureUnavailable = {
                    loginMessage =
                        resources.getString(R.string.login_help)
                },
                onCaptured = { captured ->
                    signingIn = true
                    loginMessage = null
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                store.upsert(
                                    captured,
                                    if (captured.pageId != null) "Channel" else "Personal",
                                )
                            }
                            // Name the profile from the account itself, now that
                            // the new cookie is the active one.
                            val account = withContext(Dispatchers.IO) {
                                runCatching { YtmParser.parseAccount(client.accountMenu()) }.getOrNull()
                            }
                            val active = withContext(Dispatchers.IO) { store.activeProfileWithSession() }
                            if (account != null && active != null && active.second != null) {
                                withContext(Dispatchers.IO) {
                                    store.updateProfile(
                                        active.first.accountId,
                                        active.second!!.copy(
                                            name = account.name,
                                            avatarUrl = account.artworkUrl,
                                            handle = account.handle.publicProfileHandle().orEmpty(),
                                        ),
                                    )
                                }
                            }
                            YtmStreamResolver.onSessionChanged()
                            onSuccess()
                        }.onSuccess { onDismiss() }.onFailure {
                            if (it !is CancellationException) {
                                loginMessage = resources.getString(R.string.login_save_failed)
                            }
                        }
                        signingIn = false
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        }
    }
}
