package com.example.island

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

// Quick Settings tile: swipe down, tap Jarvis
class OrbTile : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val t = qsTile ?: return
        t.state = Tile.STATE_ACTIVE
        t.label = "Jarvis"
        t.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val i = Intent(this, AskActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(this, 3, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        try {
            // newer Android wants a PendingIntent here
            val m = TileService::class.java.getMethod("startActivityAndCollapse", PendingIntent::class.java)
            m.invoke(this, pi)
        } catch (e: Exception) {
            try {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(i)
            } catch (x: Exception) {
            }
        }
    }
}
