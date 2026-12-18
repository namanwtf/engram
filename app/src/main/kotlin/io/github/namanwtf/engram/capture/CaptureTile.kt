package io.github.namanwtf.engram.capture

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.os.Build
import android.service.quicksettings.TileService
import io.github.namanwtf.engram.core.model.CaptureSource

/** A Quick Settings tile: tap to jot a note, even on the lock screen. Costs nothing while it is not tapped. */
class CaptureTile : TileService() {
    override fun onClick() = openPill(QuickMode.NOTE)
}

/** The second tile (D293): tap to record a voice note at once, even on the lock screen. Costs nothing while it is not tapped. */
class RecordTile : TileService() {
    override fun onClick() = openPill(QuickMode.RECORD)
}

/** Opens the capture pill for [mode] from a tile, and folds the Quick Settings panel away. */
@SuppressLint("StartActivityAndCollapseDeprecated") // the Intent form is the only one below Android 14
private fun TileService.openPill(mode: QuickMode) {
    val i = QuickCaptureActivity.intent(this, mode, CaptureSource.TILE)
    if (Build.VERSION.SDK_INT >= 34) {
        startActivityAndCollapse(PendingIntent.getActivity(this, mode.ordinal, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    } else {
        @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}
