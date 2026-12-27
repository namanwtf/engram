package io.github.namanwtf.engram.nudge

import android.content.Context
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.nudge.NudgeState
import io.github.namanwtf.engram.core.nudge.NudgeVerdict
import io.github.namanwtf.engram.core.nudge.NudgeWorker
import io.github.namanwtf.engram.core.nudge.Signals
import io.github.namanwtf.engram.engram
import java.util.concurrent.TimeUnit

/**
 * One pass of the nudge worker (spec/cosmos-link-v1-memory.md sections 5, 6). It reads the upcoming events, lets [NudgeWorker] decide
 * which to show and which to hold, posts the ones to show, and marks them posted. It posts nothing that is not already worked out, calls
 * no one, and adds no permission beyond the notification one.
 *
 * It needs the memory unlocked — the events live in the vault — so it is a no-op when the memory is locked, and the scheduler (a later
 * part) arms it again at the next unlock. The one source so far is the calendar: a meeting is a plain reminder the person always wants,
 * never held by fatigue or the daily cap (6.6). Running the same window again shows nothing twice: a reminder already posted keeps its
 * state, and only a still-`pending` one is shown.
 *
 * Call it off the main thread. The store work is done under the store lock, but the notifications are posted *outside* it (a binder call
 * should not hold the coarse store lock), then marked posted under the lock again. A reminder is posted before it is marked, so a crash
 * in between leaves it `pending` and the next run posts it again — the stable notification id makes that a replace, never a duplicate.
 */
object NudgeRunner {
    private val HORIZON_MS = TimeUnit.DAYS.toMillis(1)
    private const val SCAN = 500

    fun runOnce(context: Context) {
        val app = context.engram
        val toPost = collect(app)
        if (toPost.isEmpty()) return
        val posted = ArrayList<String>(toPost.size)
        for (p in toPost) {
            NudgeNotifications.post(context, p.id, p.title, p.whenMs) // outside the store lock
            posted += p.id
        }
        markPosted(app, posted)
    }

    /** Under the store lock: work out the window and gather the reminders to show now (id, the person's own title, when). */
    private fun collect(app: EngramApp): List<Pending> {
        val session = app.vault.session ?: return emptyList()
        return synchronized(session.store.lock) {
            if (app.vault.session !== session) return emptyList() // locked (or re-opened) while we waited for the lock
            val store = session.store
            val now = store.now()
            val to = now + HORIZON_MS
            // the live events, keyed by signal id, so a reminder can be shown with the person's own words (the store keeps no title)
            val live = store.eventsBetween(now, to, SCAN).associate { event ->
                val at = event.dueAt ?: 0L
                Signals.id(event.id, "event", Signals.dayOf(at)) to Pending("", event.title.ifBlank { event.autoTitle }, at)
            }
            NudgeWorker(store).workOut(now, to).mapNotNull { planned ->
                if (planned.verdict != NudgeVerdict.POST) return@mapNotNull null
                if (store.nudges.get(planned.id)?.state != NudgeState.PENDING) return@mapNotNull null // already shown earlier
                live[planned.signalId]?.copy(id = planned.id)
            }
        }
    }

    /** Under the store lock again: mark the posted reminders, skipping if the memory locked in between. */
    private fun markPosted(app: EngramApp, ids: List<String>) {
        val session = app.vault.session ?: return
        synchronized(session.store.lock) {
            if (app.vault.session !== session) return
            val now = session.store.now()
            for (id in ids) session.store.nudges.markPosted(id, now)
        }
    }

    private data class Pending(val id: String, val title: String, val whenMs: Long)
}
