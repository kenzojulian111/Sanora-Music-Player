package com.sonora.ui.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import com.sonora.ui.components.liquidGlass
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import com.sonora.ui.sheetSpring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sonora.ui.components.topChromeInsets
import com.sonora.ui.Glyph
import com.sonora.ui.SymbolButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.sonora.ui.ProfileAvatar
import com.sonora.ui.Symbol
import com.sonora.ytm.YtmAccountSession
import java.time.Year

@Composable
fun ProfilePopoverSheet(
    name: String,
    avatarUri: String?,
    scanning: Boolean,
    scanMessage: String,
    onNameChange: (String) -> Unit,
    onAvatarChange: (String) -> Unit,
    onWrapped: () -> Unit,
    onRescan: () -> Unit,
    onSettings: () -> Unit,
    onDismiss: () -> Unit,
    ytmSessions: List<YtmAccountSession> = emptyList(),
    ytmActiveAccountId: String? = null,
    onSelectYtmAccount: (String, String?) -> Unit = { _, _ -> },
    onAddYtmAccount: () -> Unit = {},
    onManageYtmAccounts: () -> Unit = {},
) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val reveal by animateFloatAsState(if (visible) 1f else 0f, sheetSpring, label = "profile reveal",
        finishedListener = { if (!visible) onDismiss() })
    LaunchedEffect(Unit) { visible = true }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            onAvatarChange(uri.toString())
        }
    }
    Dialog(
        onDismissRequest = { visible = false },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize()) {
        Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = .6f * reveal.coerceIn(0f, 1f))).clickable { visible = false })
        val shape = RoundedCornerShape(28.dp)
        Surface(
            modifier = Modifier.align(Alignment.TopEnd).topChromeInsets().padding(horizontal = 16.dp).widthIn(max = 340.dp).fillMaxWidth().graphicsLayer {
                alpha = reveal.coerceIn(0f, 1f); scaleX = .9f + .1f * reveal; scaleY = scaleX
                transformOrigin = TransformOrigin(.9f, .05f)
            }.liquidGlass(shape, Color(0xEB16161A)),
            shape = shape,
            color = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
                    Box {
                        Surface(onClick = { avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, shape = CircleShape) {
                            ProfileAvatar(avatarUri, Modifier.size(58.dp))
                        }
                        Surface(Modifier.align(Alignment.BottomEnd), shape = CircleShape, color = MaterialTheme.colorScheme.primary, border = BorderStroke(2.dp, Color(0xE01C1C1E))) {
                            Glyph(Symbol.Plus, Modifier.padding(3.dp).size(12.dp))
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (editing) TextField(
                            value = name,
                            onValueChange = onNameChange,
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            label = { Text("Local profile name") },
                            singleLine = true,
                            shape = RoundedCornerShape(15.dp),
                            trailingIcon = { TextButton({ editing = false }) { Text("Done") } },
                        ) else Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(name.takeIf { it.isNotBlank() && it != "null" } ?: "Local Listener", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            SymbolButton(Symbol.Edit, "Edit local profile", { editing = true })
                        }
                        Text("@local-audiophile", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(color = Color.White.copy(alpha = .09f))
                ProfileAction("Wrapped '" + Year.now().value.toString().takeLast(2), "Your year in local listening", Symbol.History, onWrapped)
                ProfileAction("Rescan Local Folders", if (scanning) scanMessage.ifBlank { "Scanning local music…" } else "Check saved SAF folders for changes", Symbol.Refresh, onRescan, enabled = !scanning)
                if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
                // YouTube Music account switching, in the same popover: pick
                // the active login/channel, add another, or manage them all
                // in Settings. Playback itself stays in SONORA's engine.
                Text("Switch account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                val activeProfile = ytmSessions.firstOrNull { it.accountId == ytmActiveAccountId }?.activeProfile
                    ?: ytmSessions.firstOrNull()?.activeProfile
                Text(
                    activeProfile?.name?.lowercase()?.replace(Regex("[^a-z0-9]+"), "")?.let { "@$it" } ?: "YouTube Music",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (ytmSessions.isEmpty()) {
                    Text("Not signed in to YouTube Music.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    ytmSessions.forEach { session ->
                        val isActiveAccount = session.accountId == ytmActiveAccountId ||
                            (ytmActiveAccountId == null && session == ytmSessions.first())
                        session.profiles.forEach { ytmProfile ->
                            val selected = isActiveAccount && session.activeProfile?.profileId == ytmProfile.profileId
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    onSelectYtmAccount(session.accountId, ytmProfile.profileId)
                                    visible = false
                                }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(40.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            ytmProfile.name.take(1).uppercase(),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(ytmProfile.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        if (ytmProfile.isBrandAccount) "Brand channel" else "Personal",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (selected) Text("✓", style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { onAddYtmAccount() }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(shape = CircleShape, color = Color.White.copy(alpha = .07f), modifier = Modifier.size(40.dp)) {
                        Box(contentAlignment = Alignment.Center) { Glyph(Symbol.Plus, Modifier.size(19.dp)) }
                    }
                    Text("Add account", style = MaterialTheme.typography.titleSmall)
                }
                Row(
                    Modifier.fillMaxWidth().clickable { onManageYtmAccounts() }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(shape = CircleShape, color = Color.White.copy(alpha = .07f), modifier = Modifier.size(40.dp)) {
                        Box(contentAlignment = Alignment.Center) { Glyph(Symbol.Close, Modifier.size(18.dp)) }
                    }
                    Text("Manage accounts", style = MaterialTheme.typography.titleSmall)
                }
                ProfileAction("Settings", "Audio, library, and local backup", Symbol.Route, onSettings)
            }
        }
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
        Surface(shape = RoundedCornerShape(12.dp), color = Color.White.copy(alpha = .07f)) {
            Glyph(icon, Modifier.padding(10.dp).size(19.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Glyph(Symbol.Chevron, Modifier.size(16.dp))
    }
}

