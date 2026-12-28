package com.sonora.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.sonora.R
import com.sonora.ui.Glyph
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.sonora.ui.ProfileAvatar
import com.sonora.ui.Symbol
import com.sonora.ytm.YtmAccountSession
import java.time.Year

@Composable
internal fun ProfilePopoverSheet(
    name: String,
    avatarUri: String?,
    scanning: Boolean,
    scanMessage: String,
    onNameChange: (String) -> Unit,
    onAvatarChange: (String) -> Unit,
    onWrapped: () -> Unit,
    onRescan: () -> Unit,
    onSettings: () -> Unit,
    menu: ProfileMenuState,
    ytmSessions: List<YtmAccountSession>? = emptyList(),
    ytmActiveAccountId: String? = null,
    handle: String = "",
    syncedFromYtm: Boolean = false,
    hasCustomName: Boolean = false,
    activeProfileKey: String? = null,
    onSelectYtmAccount: (String, String?) -> Unit = { _, _ -> },
    onAddYtmAccount: () -> Unit = {},
    onManageYtmAccounts: () -> Unit = {},
) {
    val context = LocalContext.current
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            onAvatarChange(uri.toString())
        }
    }
    ProfileGlass(menu) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                Box {
                    Surface(onClick = { avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, shape = CircleShape) {
                        ProfileAvatar(avatarUri, Modifier.size(58.dp))
                    }
                    if (handle.isBlank()) {
                        Surface(Modifier.align(Alignment.BottomEnd), shape = CircleShape, color = MaterialTheme.colorScheme.primary, border = BorderStroke(2.dp, Color(0xE01C1C1E))) {
                            Glyph(Symbol.Plus, Modifier.padding(3.dp).size(12.dp))
                        }
                    }
                }
                key(activeProfileKey) {
                    ProfileNameEditor(name, handle, syncedFromYtm, hasCustomName, onNameChange, Modifier.weight(1f))
                }
            }
            HorizontalDivider(thickness = Dp.Hairline, color = Color.White.copy(alpha = .08f))
            ProfileAction("REPLAY'" + Year.now().value.toString().takeLast(2), "Your year in local listening", Symbol.History, { menu.close(onWrapped) })
            ProfileAction("Rescan Local Folders", if (scanning) scanMessage.ifBlank { "Scanning local music…" } else "Check saved folders for changes", Symbol.Refresh, onRescan, enabled = !scanning)
            if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            HorizontalDivider(thickness = Dp.Hairline, color = Color.White.copy(alpha = .08f))
            // YouTube Music account switching, in the same popover: pick
            // the active login/channel, add another, or manage them all
            // in Settings. Playback itself stays in SONORA's engine.
            Text(stringResource(R.string.profile_switch_account), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (ytmSessions.isNullOrEmpty()) {
                Text(stringResource(if (ytmSessions == null) R.string.loading_account else R.string.profile_signed_out),
                    style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.94f))
            } else {
                ytmSessions.forEach { session ->
                    val isActiveAccount = session.accountId == ytmActiveAccountId
                    session.profiles.forEach { ytmProfile ->
                        val selected = isActiveAccount && session.activeProfile?.profileId == ytmProfile.profileId
                        val service = stringResource(R.string.profile_ytm)
                        val rowName = ytmProfile.accountTitle(session.name, service)
                        val rowHandle = ytmProfile.handle.publicProfileHandle()?.takeUnless {
                            it == rowName || (selected && it == handle)
                        }
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                menu.close { onSelectYtmAccount(session.accountId, ytmProfile.profileId) }
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ProfileAvatar(ytmProfile.avatarUrl, Modifier.size(36.dp))
                            Column(Modifier.weight(1f)) {
                                Text(rowName, style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (rowHandle != null || rowName != service) Text(
                                    rowHandle ?: service,
                                    style = MaterialTheme.typography.bodySmall, color = ProfileSecondaryText,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (selected) Text("✓", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().clickable { menu.close(onAddYtmAccount) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProfileChip { Glyph(Symbol.Plus, Modifier.size(19.dp)) }
                Text(stringResource(R.string.profile_add_account), style = MaterialTheme.typography.titleSmall)
            }
            Row(
                Modifier.fillMaxWidth().clickable { menu.close(onManageYtmAccounts) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProfileChip { Glyph(Symbol.Person, Modifier.size(18.dp)) }
                Text(stringResource(R.string.profile_manage_accounts), style = MaterialTheme.typography.titleSmall)
            }
            ProfileAction("Settings", "Audio, library, and local backup", Symbol.More, { menu.close(onSettings) })
        }
    }
}

@Composable
private fun ProfileNameEditor(
    name: String, handle: String, synced: Boolean, hasCustomName: Boolean,
    onSave: (String) -> Unit, modifier: Modifier,
) {
    var draft by remember(name) { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    fun finish(input: String) {
        focus.clearFocus(force = true)
        draft = null
        if (input.trim() != name) onSave(input)
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val input = draft
        if (input == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                ProfileEditButton { draft = name }
            }
        } else {
            val requester = remember { FocusRequester() }
            val fieldShape = RoundedCornerShape(15.dp)
            TextField(
                value = input,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth().focusRequester(requester)
                    .border(1.dp, Color.White.copy(.14f), fieldShape),
                textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                label = { Text(stringResource(if (synced) R.string.profile_display_name else R.string.profile_local_name)) },
                singleLine = true,
                shape = fieldShape,
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Black.copy(.18f), unfocusedContainerColor = Color.Black.copy(.18f),
                    focusedLabelColor = Color.White, unfocusedLabelColor = Color.White.copy(.9f),
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { finish(input) }),
            )
            LaunchedEffect(requester) { requester.requestFocus() }
        }
        if (handle.isNotBlank()) Text(handle, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(stringResource(when {
            input != null -> R.string.profile_local_hint
            synced -> R.string.profile_synced
            else -> R.string.profile_local_name
        }), style = MaterialTheme.typography.labelSmall, color = ProfileSecondaryText)
        if (hasCustomName || input != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (hasCustomName) TextButton({ finish("") }) { Text(stringResource(R.string.profile_reset)) }
            Spacer(Modifier.weight(1f))
            if (input != null) TextButton({ finish(input) }) { Text(stringResource(R.string.done)) }
        }
    }
}

@Composable
private fun ProfileAction(title: String, detail: String, icon: Symbol, onClick: () -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProfileChip {
            Glyph(icon, Modifier.size(19.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(.94f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Glyph(Symbol.Chevron, Modifier.size(16.dp))
    }
}

