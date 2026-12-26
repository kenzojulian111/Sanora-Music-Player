package com.sonora.ui.settings

import androidx.compose.ui.res.stringResource
import com.sonora.R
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
            subtitle = stringResource(R.string.streaming),
            detail = stringResource(R.string.google_help),
            icon = com.sonora.R.drawable.ic_brand_youtube_music,
            status = youtubeStatus,
        ) {
            YtmAccountSettings(profileName, profileAvatar, profileHandle, onProfile) {
                youtubeStatus = it
            }
        }
        ConnectedServiceCard(
            title = "Qobuz",
            subtitle = stringResource(R.string.flac_engine),
            detail = stringResource(R.string.qobuz_help),
            icon = com.sonora.R.drawable.ic_brand_qobuz,
            status = qobuzStatus,
        ) {
            QobuzAccount { qobuzStatus = it }
        }
    }
}
