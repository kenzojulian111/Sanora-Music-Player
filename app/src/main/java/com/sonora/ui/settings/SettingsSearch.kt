package com.sonora.ui.settings

import com.sonora.R
import com.sonora.ui.Symbol
import java.time.Year

internal enum class SettingsGroup(val title: String) {
    Profile(""), Audio("AUDIO ENGINE"), Playback("PLAYBACK & LIBRARY"), Appearance("APPEARANCE & SYSTEM"), About("ABOUT"),
}

internal enum class SettingsPage(
    val group: SettingsGroup, val symbol: Symbol, val title: String, @param:androidx.annotation.StringRes val subtitle: Int, val keywords: String,
) {
    Replay(SettingsGroup.Profile, Symbol.Person, "Profile & REPLAY'" + Year.now().value.toString().takeLast(2),
        R.string.listening_history, "account listener name avatar stats songs albums artists genres"),
    Services(SettingsGroup.Profile, Symbol.Globe, "Connected Services", R.string.service_summary,
        "YouTube Music YTM Qobuz channels sign in sign out switch listen as streaming"),
    Output(SettingsGroup.Audio, Symbol.Route, "Audio Output", R.string.output_summary,
        "audio track AudioTrack PCM AAudio Oboe USB DAC FLAC Media3 fallback routing"),
    BitPerfect(SettingsGroup.Audio, Symbol.Lock, "Bit-Perfect Mode", R.string.bit_summary,
        "bitperfect bypass processing lossless"),
    Eq(SettingsGroup.Audio, Symbol.Wave, "EQ Advanced", R.string.eq_summary,
        "AutoEq preset profile filter bass gain preamp APO measurement target brands models"),
    Pipeline(SettingsGroup.Audio, Symbol.Info, "Audio Pipeline", R.string.pipeline_summary,
        "overview raw telemetry decoder shared exclusive no android mixer dither replaygain xruns"),
    Playback(SettingsGroup.Playback, Symbol.Shuffle, "Playback", R.string.playback_summary,
        "offline random genre pre open pause disconnect replaygain tag"),
    Library(SettingsGroup.Playback, Symbol.Folder, "Library & Folders", R.string.library_summary,
        "library add remove folder full rescan local music tracks"),
    Storage(SettingsGroup.Playback, Symbol.Download, "Storage & Cache", R.string.storage_summary,
        "cover artwork clear disk memory cache OPUS AAC download location storage index"),
    Backup(SettingsGroup.Playback, Symbol.Share, "Backup & Restore", R.string.backup_summary,
        "JSON replay history playlist lyrics offset settings EQ profiles"),
    Appearance(SettingsGroup.Appearance, Symbol.Palette, "Appearance & Layouts", R.string.style_summary,
        "default vinyl poster video cassette reel animation speed technical badge tint ambience AMOLED black"),
    Lockscreen(SettingsGroup.Appearance, Symbol.Lock, "Lockscreen Player", R.string.lock_summary,
        "lock screen vinyl tile overlay permission display over apps"),
    Performance(SettingsGroup.Appearance, Symbol.Refresh, "Performance", R.string.performance_summary,
        "refresh rate high performance mode display hz fps frame time GPU reduced effects quality ultra balanced"),
    Language(SettingsGroup.Appearance, Symbol.Globe, "Language", R.string.language_note, "Bahasa Indonesia 日本語 한국어 简体中文 语言 言語 언어 locale system language formatting Android"),
    Updates(SettingsGroup.About, Symbol.Download, "Software Update", R.string.upd_version,
        "check for updates auto-check version releases"),
    GitHub(SettingsGroup.About, Symbol.Globe, "GitHub", R.string.github_summary, "repository project releases"),
    Licenses(SettingsGroup.About, Symbol.Info, "Licenses & Credits", R.string.licenses_summary, "libFLAC Oboe AutoEq GPL MIT"),
}

private val delimiters = Regex("[^\\p{L}\\p{N}]+")
private fun String.searchTerms() = lowercase().replace(delimiters, " ").trim()

internal fun searchSettings(query: String, profile: String = "", subtitle: (SettingsPage) -> String = { "" }): List<SettingsPage> {
    val terms = query.searchTerms().split(' ')
    if (terms.first().isEmpty()) return SettingsPage.entries
    return SettingsPage.entries.filter { page ->
        val extra = when (page) {
            SettingsPage.Replay -> profile
            else -> ""
        }
        val text = listOf(page.title, subtitle(page), page.keywords, page.group.title, extra).joinToString(" ").searchTerms()
        terms.all { it in text }
    }
}
