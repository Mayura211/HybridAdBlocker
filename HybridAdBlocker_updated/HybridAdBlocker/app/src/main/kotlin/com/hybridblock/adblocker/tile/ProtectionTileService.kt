package com.hybridblock.adblocker.tile

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.hybridblock.adblocker.R
import com.hybridblock.adblocker.core.AppSettings
import com.hybridblock.adblocker.core.Protection
import com.hybridblock.adblocker.core.StateBus
import com.hybridblock.adblocker.core.Status
import com.hybridblock.adblocker.ui.MainActivity

/** Quick Settings tile. It reads and writes the same master switch as the dashboard, so both always agree. */
class ProtectionTileService : TileService() {
    private val listener = Runnable { refresh() }

    override fun onStartListening() {
        super.onStartListening()
        StateBus.add(listener)
        refresh()
    }

    override fun onStopListening() {
        StateBus.remove(listener)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val snap = Protection.snapshot(this)
        if (snap.master) {
            AppSettings.masterEnabled = false
        } else {
            AppSettings.masterEnabled = true
            if (AppSettings.accessibilityModule && !Protection.a11yPermissionGranted(this)) openApp()
        }
        refresh()
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val status = Protection.snapshot(this).status
        // ACTIVE only when every enabled module is really running.
        tile.state = if (status == Status.ACTIVE) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_label)
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = when (status) {
                Status.ACTIVE -> getString(R.string.tile_on)
                Status.OFF -> getString(R.string.tile_off)
                Status.PARTIAL -> getString(R.string.tile_setup)
                Status.NOTHING_ENABLED -> getString(R.string.tile_none)
            }
        }
        tile.updateTile()
    }
}
