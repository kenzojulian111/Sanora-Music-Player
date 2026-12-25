package com.sonora.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp

@Composable
internal fun ConnectedServices(
    profileName: String = "", profileAvatar: String? = null,
    profileHandle: String? = null, onProfile: (() -> Unit)? = null,
) {
    var youtubeStatus by remember { mutableStateOf(ServiceConnectionStatus.Checking) }
    var qobuzStatus by remember { mutableStateOf(ServiceConnectionStatus.Checking) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ConnectedServiceCard(
            title = "YouTube Music",
            subtitle = "Streaming · Video & Audio",
            detail = "Sign in with Google · Encrypted & excluded from backup",
            icon = com.sonora.R.drawable.ic_brand_youtube_music,
            status = youtubeStatus,
        ) {
            YtmAccountSettings(profileName, profileAvatar, profileHandle, onProfile) {
                youtubeStatus = it
            }
        }
        ConnectedServiceCard(
            title = "Qobuz",
            subtitle = "Native FLAC engine",
            detail = "Lossless streaming · Account credentials encrypted on this device",
            icon = com.sonora.R.drawable.ic_brand_qobuz,
            status = qobuzStatus,
        ) {
            QobuzAccount { qobuzStatus = it }
        }
    }
}
