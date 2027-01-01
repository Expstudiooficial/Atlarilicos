package com.expstudio.atlarilic.fathom

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

/** Atla as a button in Android's quick settings. */
class Tile : TileService() {
    override fun onStartListening() { qsTile?.run { state = android.service.quicksettings.Tile.STATE_INACTIVE; label = "Atla"; updateTile() } }
    @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") override fun onClick() { val i = Intent(this, Pop::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 5, i, PendingIntent.FLAG_IMMUTABLE)) else startActivityAndCollapse(i) }
}
