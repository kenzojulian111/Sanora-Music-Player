package com.sonora.ui.lockscreen

import android.content.Context

/**
 * Layouts offered by the lockscreen. Colours always follow the playing
 * artwork; the theme only decides how the music is presented.
 */
internal enum class LockscreenTheme(val label: String, val hint: String) {
    DISC("Artwork", "Record bleeding off the edge, control rail and lyrics"),
    COVER("Cover", "Rounded cover with the clock above"),
    POSTER("Poster", "Full-bleed cover behind the controls"),
    ;

    companion object {
        fun of(name: String?): LockscreenTheme = entries.firstOrNull { it.name == name } ?: DISC
    }
}

/** The chosen lockscreen look lives beside the other playback preferences. */
internal object LockscreenThemeStore {
    private const val PREFS = "sonora_playback_settings"
    private const val KEY = "lockscreenTheme"

    fun load(context: Context): LockscreenTheme =
        LockscreenTheme.of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    fun save(context: Context, theme: LockscreenTheme) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, theme.name).apply()
    }
}
