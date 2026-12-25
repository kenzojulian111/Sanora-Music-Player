package com.sonora.ui.settings

import android.content.Context
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlin.math.roundToInt

private const val FILE = "sonora_display"
private const val ENABLED = "high_performance"
private const val RATE = "requested_hz"

private data class Panel(val modes: List<Display.Mode>, val enabled: Boolean, val hz: Int) {
    val requested = modes.firstOrNull { it.refreshRate.roundToInt() == hz } ?: modes.lastOrNull()
}

// Keep the current resolution. A faster mode with a different resolution may restart the activity.
private fun panel(display: Display?, prefs: SharedPreferences): Panel {
    val current = display?.mode
    val modes = display?.supportedModes.orEmpty()
        .filter { current != null && it.physicalWidth == current.physicalWidth &&
            it.physicalHeight == current.physicalHeight && it.refreshRate > 0f }
        .sortedBy { it.refreshRate }.distinctBy { it.refreshRate.roundToInt() }
    return Panel(modes, prefs.getBoolean(ENABLED, false), prefs.getInt(RATE, 0))
}

@Composable
private fun rememberPanel(prefs: SharedPreferences): Panel {
    val view = LocalView.current
    var current by remember(view, prefs) { mutableStateOf(panel(view.display, prefs)) }
    LifecycleResumeEffect(view, prefs) {
        val manager = checkNotNull(view.context.getSystemService(DisplayManager::class.java))
        fun refresh() { current = panel(view.display, prefs) }
        val preferences = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
        val screens = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(id: Int) { if (id == view.display?.displayId) refresh() }
            override fun onDisplayRemoved(id: Int) = refresh()
            override fun onDisplayAdded(id: Int) = refresh()
        }
        prefs.registerOnSharedPreferenceChangeListener(preferences)
        manager.registerDisplayListener(screens, null)
        refresh()
        onPauseOrDispose {
            manager.unregisterDisplayListener(screens)
            prefs.unregisterOnSharedPreferenceChangeListener(preferences)
        }
    }
    return current
}

@Composable
private fun displayPreferences(): SharedPreferences {
    val app = LocalView.current.context.applicationContext
    return remember(app) { app.getSharedPreferences(FILE, Context.MODE_PRIVATE) }
}

/** Window-only request. Android retains the final choice, including power and thermal limits. */
@Composable
internal fun ApplyDisplayPreference() {
    val window = LocalActivity.current?.window ?: return
    val panel = rememberPanel(displayPreferences())
    val initialMode = remember(window) { window.attributes.preferredDisplayModeId }
    val target = if (panel.enabled && panel.modes.size > 1) panel.requested?.modeId ?: initialMode else initialMode
    LifecycleResumeEffect(window, target) {
        fun request(id: Int) {
            val attrs = window.attributes
            if (attrs.preferredDisplayModeId != id) {
                attrs.preferredDisplayModeId = id
                window.attributes = attrs
            }
        }
        request(target)
        onPauseOrDispose { request(initialMode) }
    }
}

@Composable
internal fun DisplayPreferenceControls() {
    val prefs = displayPreferences()
    val panel = rememberPanel(prefs)
    val requested = panel.requested
    if (requested == null || panel.modes.size < 2) {
        Text(if (requested == null) "Refresh rate unavailable" else
            "Refresh rate · "+requested.refreshRate.roundToInt()+" Hz is the only mode at this resolution.",
            style = MaterialTheme.typography.bodySmall)
        return
    }
    SettingToggle("High performance mode", "Request a display rate for SONORA while it’s in the foreground.", panel.enabled) {
        prefs.edit().putBoolean(ENABLED, it).apply()
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Refresh rate", style = MaterialTheme.typography.titleSmall)
        val labels = panel.modes.map { it.refreshRate.roundToInt().toString() + " Hz" }
        val index = panel.modes.indexOf(requested)
        SettingChoices(labels, if (panel.enabled) index else -1) { selected ->
            prefs.edit().putBoolean(ENABLED, true).putInt(RATE, panel.modes[selected].refreshRate.roundToInt()).apply()
        }
        Text(if (panel.enabled) labels[index] + " requested. Android may lower it when needed."
            else "Android chooses the refresh rate. Selecting a rate turns high performance mode on.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
