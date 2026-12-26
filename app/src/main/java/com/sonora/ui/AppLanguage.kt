package com.sonora.ui

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import java.util.Locale

internal enum class AppLanguage(val tag: String, val nativeName: String, val englishName: String = nativeName) {
    System("", "System default"),
    English("en", "English"),
    Indonesian("id", "Bahasa Indonesia", "Indonesian"),
    Japanese("ja", "日本語", "Japanese"),
    Korean("ko", "한국어", "Korean"),
    Chinese("zh-CN", "简体中文", "Simplified Chinese");

    companion object {
        fun resolve(tag: String): AppLanguage {
            val normalized = tag.replace(Regex("-r(?=[A-Z]{2}$)"), "-").replace('_', '-')
            val locale = Locale.forLanguageTag(normalized)
            val language = if (locale.language == "in") "id" else locale.language
            return entries.firstOrNull { it.tag.equals(normalized, true) }
                ?: entries.firstOrNull { it.tag == language }
                ?: System
        }
    }
}

internal val LocalAppLanguage = compositionLocalOf { AppLanguage.System }
private var localeRevision by mutableIntStateOf(0)
private var legacyChoice by mutableStateOf<AppLanguage?>(null)
private fun Context.languagePrefs() = getSharedPreferences("ui_locale", Context.MODE_PRIVATE)

internal fun Context.selectLanguage(language: AppLanguage) {
    if (Build.VERSION.SDK_INT >= 33) {
        getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(language.tag)
        // Selecting the device language explicitly may leave Configuration unchanged.
        localeRevision++
    } else {
        languagePrefs().edit().putString("tag", language.tag).apply()
        legacyChoice = language
    }
}

// Keep the Activity context stable for launchers, lifecycle owners and the active audio session.
@Composable
internal fun LanguageProvider(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val config = LocalConfiguration.current
    val choice = if (Build.VERSION.SDK_INT >= 33) {
        remember(context, config, localeRevision) {
            val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (locales.isEmpty) AppLanguage.System else AppLanguage.resolve(locales[0].toLanguageTag())
        }
    } else legacyChoice ?: remember(context) {
        AppLanguage.resolve(context.languagePrefs().getString("tag", "").orEmpty())
    }
    val resources = remember(context, config, choice) {
        if (choice == AppLanguage.System || Build.VERSION.SDK_INT >= 33) context.resources else {
            val override = Configuration(config).apply { setLocale(Locale.forLanguageTag(choice.tag)) }
            context.createConfigurationContext(override).resources
        }
    }
    CompositionLocalProvider(
        LocalAppLanguage provides choice,
        LocalConfiguration provides Configuration(resources.configuration),
        LocalResources provides resources,
        content = content,
    )
}
