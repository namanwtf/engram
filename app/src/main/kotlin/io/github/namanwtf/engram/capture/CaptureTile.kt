package io.github.namanwtf.engram.capture

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService

/** A Quick Settings tile: tap to jot a note, even on the lock screen. Costs nothing while it is not tapped. */
class CaptureTile : TileService() {
    @SuppressLint("StartActivityAndCollapseDeprecated") // the Intent form is the only one below Android 14
    override fun onClick() {
        val i = Intent(this, QuickCaptureActivity::class.java)
            .putExtra(QuickCaptureActivity.EXTRA_SOURCE, "tile")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(i)
        }
    }
}
