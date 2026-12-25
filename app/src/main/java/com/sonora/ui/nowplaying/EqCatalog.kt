package com.sonora.ui.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sonora.audio.HardwareProfile
import com.sonora.core.audio.Equalizer
import com.sonora.core.audio.Measurement
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

private const val PAGE_SIZE = 12

@Composable
internal fun EqCatalog(
    tab: Int, brand: String, profile: HardwareProfile?, onBrand: (String) -> Unit,
    onMeasurement: ((Measurement) -> Unit)? = null, onPreset: (Equalizer, String) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var search by remember(tab, brand) { mutableStateOf("") }
    var page by remember(tab, brand, search) { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<String?>(null) }
    var issue by remember { mutableStateOf<String?>(null) }
    val loaded by produceState<Result<AutoEqIndex>?>(null, context) {
        value = withContext(Dispatchers.IO) { runCatching { AutoEqIndex.read(context.assets) } }
    }
    val brands = tab == 0
    val muted = Color.White.copy(alpha = .68f)
    if (!brands) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(brand.ifBlank { "All models" }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (brand.isNotBlank()) TextButton({ onBrand("") }) { Text("All models") }
    }
    OutlinedTextField(
        search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(if (brands) "Search brands" else "Search models") },
        shape = RoundedCornerShape(18.dp),
        trailingIcon = { if (search.isNotBlank()) TextButton({ search = "" }) { Text("Clear") } },
    )
    val index = loaded?.getOrNull()
    if (index == null) {
        if (loaded == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Text("AutoEq catalogue unavailable.", color = MaterialTheme.colorScheme.error)
        return
    }
    val files = remember(index) { AutoEqFiles(context.filesDir, index) }
    val suggestion = remember(index, profile?.productName, profile?.deviceType, profile?.connected) {
        index.suggestion(profile)
    }
    val term = search.trim()
    val shownBrands = remember(index, term, brands) {
        if (brands) index.brands.keys.filter { it.contains(term, true) } else emptyList()
    }
    val shownModels = remember(index, term, brands, brand) {
        if (brands) emptyList() else index.models.filter {
            (brand.isBlank() || it.brand == brand) && it.name.contains(term, true)
        }
    }
    fun load(model: AutoEqModel, curve: Boolean) {
        if (pending != null) return
        pending = model.name
        issue = null
        scope.launch {
            try {
                if (curve) {
                    val measurement = withContext(Dispatchers.IO) { files.measurement(model) }
                    onMeasurement?.invoke(measurement)
                } else {
                    val eq = withContext(Dispatchers.IO) { files.preset(model) }
                    onPreset(eq, model.name)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                issue = "Couldn’t download " + model.name + ". Check your connection and tap again."
            } catch (_: Exception) {
                issue = "Unsupported AutoEq data for " + model.name + "."
            } finally { pending = null }
        }
    }
    Text("AutoEq · Jaakko Pasanen · MIT", color = muted, style = MaterialTheme.typography.labelMedium)
    Text("Tap a model for its EQ preset. Additional presets and raw curves download once on demand.",
        color = muted, style = MaterialTheme.typography.bodySmall)
    if (suggestion != null && term.isBlank() && (brands || brand.isBlank() || brand == suggestion.brand)) {
        OutlinedButton({ load(suggestion, false) }, enabled = pending == null) {
            Text("Device name match · " + suggestion.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    pending?.let { Text("Loading $it…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
    issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val count = if (brands) shownBrands.size else shownModels.size
    if (count == 0) {
        Text(if (brands) "No matching brands" else "No matching models", color = muted)
        return
    }
    // This content is already inside the sheet's scrolling column. Compose a bounded page only.
    val first = page * PAGE_SIZE
    val end = minOf(count, first + PAGE_SIZE)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${first + 1}–$end of $count", Modifier.weight(1f), color = muted,
            style = MaterialTheme.typography.labelMedium)
        if (count > PAGE_SIZE) {
            TextButton({ page-- }, enabled = page > 0) { Text("Previous") }
            TextButton({ page++ }, enabled = end < count) { Text("Next") }
        }
    }
    Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha = .055f), RoundedCornerShape(18.dp))) {
        for (i in first until end) {
            if (i > first) HorizontalDivider(Modifier.padding(horizontal = 14.dp), color = Color.White.copy(alpha = .09f))
            val model = shownModels.getOrNull(i)
            val label = model?.name ?: shownBrands[i]
            Row(Modifier.fillMaxWidth().clickable(enabled = pending == null) {
                if (model == null) onBrand(label) else load(model, false)
            }.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                    if (model != null) Text(model.source.replace("/", " · ") +
                        if (model.bundled != null) " · Built in" else "", color = muted,
                        style = MaterialTheme.typography.labelSmall)
                }
                if (model == null) Text("${index.brands[label]}  ›", color = muted)
                else if (onMeasurement != null) {
                    TextButton({ load(model, true) }, enabled = pending == null) { Text("+ Curve") }
                }
            }
        }
    }
}
