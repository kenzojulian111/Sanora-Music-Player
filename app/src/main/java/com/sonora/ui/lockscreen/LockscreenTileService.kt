package com.sonora.ui.lockscreen

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.sonora.R

/** Quick-settings tile that opens the artwork-themed lockscreen overlay. */
class LockscreenTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = "SONORA Lockscreen"
            state = Tile.STATE_INACTIVE
            icon = Icon.createWithResource(this@LockscreenTileService, R.drawable.ic_tile_lockscreen)
            updateTile()
        }
    }

    // The PendingIntent overload is unavailable before Android 14.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openLegacy(intent: Intent) = startActivityAndCollapse(intent)

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, LockscreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pending = PendingIntent.getActivity(
                this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        } else {
            openLegacy(intent)
        }
    }
}
