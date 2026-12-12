package io.github.namanwtf.engram.remind

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Not exported: only Engram's own alarm reaches it. Posts the reminder the person asked for and takes it out of the book. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Reminders.isDue(intent)) return
        val itemId = intent.data?.schemeSpecificPart?.takeIf { it.isNotBlank() } ?: return
        if (Reminders.book(context).at(itemId) == null) return // cancelled or forgotten meanwhile
        Reminders.book(context).remove(listOf(itemId))
        Reminders.post(context, itemId)
    }
}
