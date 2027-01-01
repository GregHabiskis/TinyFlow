// SPDX-License-Identifier: GPL-3.0-or-later
package org.tinyflow

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/**
 * Quick Settings tile: opens the dictation bubble. The transcript is copied
 * to the clipboard (there is no editor on the other end of a QS tap).
 * This is a launch action, not a recording-state indicator.
 */
class DictationTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            label = getString(R.string.tile_label)
            icon = Icon.createWithResource(
                this@DictationTileService, R.drawable.ic_wave
            )
            if (Build.VERSION.SDK_INT >= 29) subtitle = getString(R.string.tile_subtitle)
            state = Tile.STATE_INACTIVE
            contentDescription = getString(R.string.tile_label)
            updateTile()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        val launch = Runnable {
            // Opening another activity would pause and cancel the current shortcut.
            if (DictationHost.busy()) return@Runnable
            val intent = Intent(this, TileDictateActivity::class.java)
                .setAction(TileDictateActivity.ACTION_DICTATE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (Build.VERSION.SDK_INT >= 34) {
                val pending = PendingIntent.getActivity(
                    this, 0, intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                startActivityAndCollapse(pending)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        }
        if (isLocked) unlockAndRun(launch) else launch.run()
    }
}
