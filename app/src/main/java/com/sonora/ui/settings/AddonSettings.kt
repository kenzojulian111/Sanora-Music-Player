package com.sonora.ui.settings

import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import com.sonora.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.addon.AddonClient
import com.sonora.addon.AddonConfig
import com.sonora.addon.AddonQualityOption
import com.sonora.addon.AddonStore
import com.sonora.addon.AddonStreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Music addon servers (the BitChord/ReChord addon protocol): paste an addon
 * URL to search and stream its catalogue — FLAC and AAC/MP4 renditions play
 * through SONORA's own engine. URLs can carry a private token, so they are
 * stored encrypted and shown redacted.
 */
@Composable
internal fun AddonSettings() {
    val resources = LocalResources.current
    val context = LocalContext.current
    val store = remember { AddonStore(context) }
    val scope = rememberCoroutineScope()

    var configs by remember { mutableStateOf<List<AddonConfig>>(emptyList()) }
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var qualityOptions by remember { mutableStateOf<Map<String, List<AddonQualityOption>>>(emptyMap()) }
    var tested by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    suspend fun refresh() {
        configs = withContext(Dispatchers.IO) { store.list() }
    }

    LaunchedEffect(Unit) {
        runCatching { refresh() }
            .onFailure { if (it !is CancellationException) error = resources.getString(R.string.addon_load) }
    }

    fun test(config: AddonConfig) {
        scope.launch {
            busy = true
            error = null
            runCatching {
                val client = AddonClient(config.baseUrl) { config.pickedQuality }
                val manifest = client.manifest().getOrThrow()
                withContext(Dispatchers.IO) {
                    if (manifest.displayName.isNotBlank() && manifest.displayName != config.name) {
                        store.update(config.id, name = manifest.displayName)
                    }
                }
                qualityOptions = qualityOptions + (config.id to manifest.qualityOptions)
                val detail = listOfNotNull(
                    manifest.displayName.takeIf { it.isNotBlank() },
                    manifest.version.takeIf { it.isNotBlank() }?.let { "v$it" },
                    if (manifest.resources.isEmpty()) "search works" else null,
                ).joinToString(" · ")
                tested = tested + (config.id to detail.ifBlank { "Reachable" })
                refresh()
            }.onFailure {
                if (it !is CancellationException) {
                    // No readable manifest is not the same as no addon: one
                    // that never published one still answers search.
                    val probe = runCatching { AddonClient(config.baseUrl).probeSearch().getOrThrow() }
                    if (probe.isSuccess) {
                        tested = tested + (config.id to "No manifest · search works")
                    } else {
                        error = it.message ?: resources.getString(R.string.addon_error)
                    }
                }
            }
            busy = false
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.addon_help),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }

        configs.forEach { config ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(config.displayName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            AddonClient.redact(config.baseUrl),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        tested[config.id]?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    TextButton({ test(config) }) { Text("Test") }
                    TextButton({
                        scope.launch {
                            withContext(Dispatchers.IO) { store.remove(config.id) }
                            AddonStreamResolver.invalidate(config.id)
                            tested = tested - config.id
                            refresh()
                        }
                    }) { Text("Remove") }
                }
                val options = qualityOptions[config.id].orEmpty()
                if (options.size > 1) {
                    var expanded by remember(config.id) { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Default quality", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        androidx.compose.foundation.layout.Box {
                            TextButton({ expanded = true }) {
                                Text(
                                    options.firstOrNull { it.value == config.pickedQuality }?.label
                                        ?: options.first().label + " ▾",
                                )
                            }
                            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                options.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        onClick = {
                                            expanded = false
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    store.update(config.id, pickedQuality = option.value)
                                                }
                                                AddonStreamResolver.invalidate(config.id)
                                                refresh()
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider(color = Color.White.copy(alpha = .08f))
        }

        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("Addon URL") },
            placeholder = { Text("https://your-addon.example") },
            shape = RoundedCornerShape(16.dp),
            enabled = !busy,
        )
        Button(
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy && url.isNotBlank(),
            onClick = {
                busy = true
                error = null
                message = null
                val pasted = url.trim()
                scope.launch {
                    var addedName: String? = null
                    var failureMessage: String? = null
                    runCatching {
                        val client = AddonClient(pasted)
                        val manifest = client.manifest().getOrThrow()
                        withContext(Dispatchers.IO) { store.add(pasted, manifest.displayName) }
                        addedName = manifest.displayName.ifBlank { "Addon" }
                    }.onFailure { failure ->
                        if (failure is CancellationException) throw failure
                        // Manifestless addons are still addons: probe /search.
                        val probeOk = runCatching {
                            withContext(Dispatchers.IO) { AddonClient(pasted).probeSearch().getOrThrow() }
                        }.isSuccess
                        if (probeOk) {
                            withContext(Dispatchers.IO) { store.add(pasted) }
                            addedName = "Addon (no manifest · search works)"
                        } else {
                            failureMessage = failure.message ?: resources.getString(R.string.addon_url_error)
                        }
                    }
                    if (addedName != null) {
                        AddonStreamResolver.invalidate()
                        url = ""
                        message = resources.getString(R.string.addon_added, addedName)
                        refresh()
                    } else {
                        error = failureMessage
                    }
                    busy = false
                }
            },
        ) { Text(if (busy) "Checking…" else "Add addon") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (configs.isNotEmpty()) {
            Text(
                stringResource(R.string.addon_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
