package com.sonora.ui.profile

import android.content.SharedPreferences
import androidx.core.content.edit
import com.sonora.ytm.YtmProfile

internal const val DEFAULT_PROFILE_NAME = "Personal"
private const val CUSTOM_NAME = "customProfileName"
private const val LEGACY_NAME = "displayName"

// Earlier versions also persisted placeholders and the literal string "null".
private fun String?.usableName(): String? = this?.trim()?.takeUnless {
    it.isEmpty() || it.equals(DEFAULT_PROFILE_NAME, true) || it.equals("Local Listener", true) ||
        it.equals("null", true) || it.equals("@local-audiophile", true)
}

internal fun SharedPreferences.readCustomProfileName(): String? =
    (getString(CUSTOM_NAME, null) ?: getString(LEGACY_NAME, null)).usableName()

// One device-wide alias, independent of the selected account. Never persist YTM metadata here.
internal fun SharedPreferences.saveProfileNameEdit(profile: ActiveProfileName, input: String): String? {
    val updated = profile.customNameAfterEdit(input)
    if (updated != profile.customName) edit {
        remove(LEGACY_NAME)
        if (updated == null) remove(CUSTOM_NAME) else putString(CUSTOM_NAME, updated)
    }
    return updated
}

internal data class ActiveProfileName(val customName: String?, val ytmName: String?) {
    val displayName: String get() = customName ?: ytmName ?: DEFAULT_PROFILE_NAME
    val synced: Boolean get() = customName == null && ytmName != null

    fun customNameAfterEdit(input: String): String? {
        if (input.trim() == displayName) return customName
        return input.usableName()?.takeUnless { it == ytmName }
    }
}

// The channel is enriched after login. The session can still have its initial placeholder.
internal fun resolveActiveProfileDisplayName(
    customName: String?, channelName: String?, sessionName: String? = null,
): ActiveProfileName {
    fun String?.ytmName() = usableName()?.takeUnless { it.equals("Channel", true) }
    return ActiveProfileName(customName.usableName(), channelName.ytmName() ?: sessionName.ytmName())
}

// Account pickers must still identify each channel when the listener has a local alias.
internal fun YtmProfile?.accountTitle(sessionName: String?, service: String): String =
    resolveActiveProfileDisplayName(null, this?.name, sessionName).ytmName
        ?: this?.handle.publicProfileHandle() ?: service

// Some older YTM profiles store an email address in the handle field.
internal fun String?.publicProfileHandle(): String? = this?.trim()?.removePrefix("@")?.takeIf {
    it.isNotEmpty() && '@' !in it && it.none(Char::isWhitespace) &&
        !it.equals("null", true) && !it.equals("local-audiophile", true)
}?.let { "@$it" }
