package com.sonora.ui.settings

import com.sonora.ui.Symbol
import java.time.Year

internal enum class SettingsGroup(val title: String) {
    Profile(""), Audio("AUDIO ENGINE"), Playback("PLAYBACK & LIBRARY"), Appearance("APPEARANCE & SYSTEM"), About("ABOUT"),
}

internal enum class SettingsPage(
    val group: SettingsGroup, val symbol: Symbol, val title: String, val subtitle: String, val keywords: String,
) {
    Replay(SettingsGroup.Profile, Symbol.Person, "Profile & REPLAY'" + Year.now().value.toString().takeLast(2),
        "Listening history", "account listener name avatar stats songs albums artists genres"),
    Services(SettingsGroup.Profile, Symbol.Globe, "Connected Services", "Accounts & music addons",
        "YouTube Music YTM Qobuz channels sign in sign out switch listen as streaming"),
    Output(SettingsGroup.Audio, Symbol.Route, "Audio Output", "Device & native backend",
        "audio track AudioTrack PCM AAudio Oboe USB DAC FLAC Media3 fallback routing"),
    BitPerfect(SettingsGroup.Audio, Symbol.Lock, "Bit-Perfect Mode", "Keep source rate and precision",
        "bitperfect bypass processing lossless"),
    Eq(SettingsGroup.Audio, Symbol.Wave, "EQ Advanced", "Parametric equalizer",
        "AutoEq preset profile filter bass gain preamp APO measurement target brands models"),
    Pipeline(SettingsGroup.Audio, Symbol.Info, "Audio Pipeline", "Signal path & device capabilities",
        "overview raw telemetry decoder shared exclusive no android mixer dither replaygain xruns"),
    Playback(SettingsGroup.Playback, Symbol.Shuffle, "Playback", "Shuffle, gapless & headphones",
        "offline random genre pre open pause disconnect replaygain tag"),
    Library(SettingsGroup.Playback, Symbol.Folder, "Library & Folders", "Music folders & scans",
        "library add remove folder full rescan local music tracks"),
    Storage(SettingsGroup.Playback, Symbol.Download, "Storage & Cache", "Downloads & cover artwork",
        "clear disk memory cache OPUS AAC download location storage index"),
    Backup(SettingsGroup.Playback, Symbol.Share, "Backup & Restore", "Export or import local data",
        "JSON replay history playlist lyrics offset settings EQ profiles"),
    Appearance(SettingsGroup.Appearance, Symbol.Palette, "Appearance & Layouts", "Player style & motion",
        "default vinyl poster video cassette reel animation speed technical badge tint ambience AMOLED black"),
    Lockscreen(SettingsGroup.Appearance, Symbol.Lock, "Lockscreen Player", "Picture Disc & wake options",
        "lock screen vinyl tile overlay permission display over apps"),
    Performance(SettingsGroup.Appearance, Symbol.Refresh, "Performance", "Refresh rate & rendering",
        "refresh rate high performance mode display hz fps frame time GPU reduced effects quality ultra balanced"),
    Language(SettingsGroup.Appearance, Symbol.Globe, "Language", "English", "locale system language formatting Android"),
    Updates(SettingsGroup.About, Symbol.Download, "Software Update", "Version " + com.sonora.BuildConfig.VERSION_NAME,
        "check for updates auto-check version releases"),
    GitHub(SettingsGroup.About, Symbol.Globe, "GitHub", "SONORA source code", "repository project releases"),
    Licenses(SettingsGroup.About, Symbol.Info, "Licenses & Credits", "Open source software", "libFLAC Oboe AutoEq GPL MIT"),
}

private val delimiters = Regex("[^\\p{L}\\p{N}]+")
private fun String.searchTerms() = lowercase().replace(delimiters, " ").trim()

internal fun searchSettings(query: String, profile: String = ""): List<SettingsPage> {
    val terms = query.searchTerms().split(' ')
    if (terms.first().isEmpty()) return SettingsPage.entries
    return SettingsPage.entries.filter { page ->
        val extra = when (page) {
            SettingsPage.Replay -> profile
            else -> ""
        }
        val text = listOf(page.title, page.subtitle, page.keywords, page.group.title, extra).joinToString(" ").searchTerms()
        terms.all { it in text }
    }
}
