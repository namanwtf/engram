package io.github.namanwtf.engram.capture

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import io.github.namanwtf.engram.R

/**
 * The home-screen widget (D400): two buttons, Note and Record, each opening the capture pill in that mode.
 *
 * It goes through the app shortcuts' door ([ShortcutActivity], D292) exactly as a shortcut does: an explicit intent with the one
 * string extra [ShortcutRequest.EXTRA_MODE] and nothing else, so the door's rule holds and the pill gets only the mode and the source
 * `manual`. The pending intents are immutable, so the launcher holding them cannot add anything. The widget shows nothing from the
 * memory, has no update period and does no work beyond setting the two intents (D401).
 */
class CaptureWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        manager.updateAppWidget(appWidgetIds, views(context))
    }

    companion object {
        /** The modes the widget offers, in order. Picture needs the photo picker first, which a one-tap widget does not suit. */
        val MODES = listOf(QuickMode.NOTE, QuickMode.RECORD)

        /** What a tap starts: the shortcut door, with the mode and nothing else. */
        fun intent(context: Context, mode: QuickMode): Intent =
            Intent(context, ShortcutActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .putExtra(ShortcutRequest.EXTRA_MODE, mode.wire)
                // a launcher starts it outside any task of Engram's
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** One immutable pending intent per mode (its own request code, so the two never replace each other). */
        fun pendingIntent(context: Context, mode: QuickMode): PendingIntent =
            PendingIntent.getActivity(context, REQUEST_BASE + mode.ordinal, intent(context, mode),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        /** The widget as drawn: the layout, and the two buttons' pending intents. */
        fun views(context: Context): RemoteViews = RemoteViews(context.packageName, R.layout.capture_widget).apply {
            setOnClickPendingIntent(R.id.widget_note, pendingIntent(context, QuickMode.NOTE))
            setOnClickPendingIntent(R.id.widget_record, pendingIntent(context, QuickMode.RECORD))
        }

        /**
         * Asks the launcher to put the widget on the home screen (Settings, Sources). False when the launcher cannot be asked; the
         * person is then told how to add it by hand.
         */
        fun requestPin(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context) ?: return false
            return runCatching {
                manager.isRequestPinAppWidgetSupported &&
                    manager.requestPinAppWidget(ComponentName(context, CaptureWidget::class.java), null, null)
            }.getOrDefault(false)
        }

        private const val REQUEST_BASE = 4400
    }
}
