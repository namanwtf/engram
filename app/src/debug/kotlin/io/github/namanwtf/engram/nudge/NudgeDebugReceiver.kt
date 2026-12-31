package io.github.namanwtf.engram.nudge

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.vault.VaultState

/**
 * Debug builds only, never present in a release build (it lives in the debug source set). A handful of adb hooks so a joint round-trip
 * test can drive Engram end to end from the outside: open a test memory, drop in an event, make the reminder appear, then tap it to
 * exercise the hand-off to Atom (test #84). Each only touches this one phone — no network, no release code.
 *
 * - `RUN_NUDGES`     — one nudge pass now, so a posted reminder appears. No-op while the memory is locked. Logs how many upcoming events
 *                      are in the window and how many notifications this app has active afterwards, so a joint test can see the result.
 * - `SETUP_TEST_VAULT` — open a memory for the test: create it if there is none, then unlock. It NEVER destroys an existing memory, so it
 *                        cannot wipe real data; for a clean slate, clear the app's data or use a fresh emulator.
 * - `ADD_TEST_EVENT` — store one calendar-style event (a manual capture, so no source consent is needed) due `in_min` minutes from now
 *                      (default 120), with `title` (default "Dinner with Asha") and a `person` (default "Asha"). Needs the memory unlocked.
 * - `PREP_AND_RUN`   — all three above in order, on one thread: set up the memory, wait for it to be unlocked, add the event, run a pass.
 *                      Use this from a joint test instead of three separate broadcasts: three broadcasts each run on their own thread and
 *                      can overtake one another (a pass running before the memory is unlocked, or before the event is in, posts nothing).
 *                      Takes the same `title`/`person`/`in_min` extras as ADD_TEST_EVENT.
 *
 * Trigger, e.g.:
 *   adb shell am broadcast -p io.github.namanwtf.engram.debug -a io.github.namanwtf.engram.debug.action.PREP_AND_RUN --es title "Dinner with Asha" --es person Asha --el in_min 120
 * or the three steps on their own (allow time between them for the memory to open):
 *   adb shell am broadcast -p io.github.namanwtf.engram.debug -a io.github.namanwtf.engram.debug.action.SETUP_TEST_VAULT
 *   adb shell am broadcast -p io.github.namanwtf.engram.debug -a io.github.namanwtf.engram.debug.action.ADD_TEST_EVENT --es title "Dinner with Asha" --es person Asha --el in_min 120
 *   adb shell am broadcast -p io.github.namanwtf.engram.debug -a io.github.namanwtf.engram.debug.action.RUN_NUDGES
 */
class NudgeDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val work: () -> Unit = when (intent.action) {
            RUN_NUDGES -> { { runNudges(context) } }
            SETUP_TEST_VAULT -> { { setUpVault(context) } }
            ADD_TEST_EVENT -> {
                val (title, person, inMin) = eventArgs(intent)
                ({ addEvent(context, title, person, inMin) })
            }
            PREP_AND_RUN -> {
                val (title, person, inMin) = eventArgs(intent)
                ({ prepAndRun(context, title, person, inMin) })
            }
            else -> return
        }
        val pending = goAsync() // keep the broadcast alive while the work runs off the main thread
        Thread({ try { work() } finally { pending.finish() } }, "engram-nudge-debug").apply { isDaemon = true }.start()
    }

    private data class EventArgs(val title: String, val person: String, val inMin: Long)

    private fun eventArgs(intent: Intent) = EventArgs(
        intent.getStringExtra("title")?.ifBlank { null } ?: "Dinner with Asha",
        intent.getStringExtra("person")?.ifBlank { null } ?: "Asha",
        intent.getLongExtra("in_min", 120L),
    )

    /** Set up the memory, make sure it is unlocked, add the event, and run a pass — all in order on this one thread (no cross-broadcast race). */
    private fun prepAndRun(context: Context, title: String, person: String, inMin: Long) {
        setUpVault(context)
        if (context.engram.vault.session == null) { Log.w(TAG, "PREP_AND_RUN: memory still locked after setup; aborting"); return }
        addEvent(context, title, person, inMin)
        runNudges(context)
    }

    /** Run one nudge pass, then log what the window held and whether a reminder is now showing, so a joint test can see where it stopped. */
    private fun runNudges(context: Context) {
        val upcoming = upcomingCount(context)
        NudgeRunner.runOnce(context)
        val active = runCatching { context.getSystemService(NotificationManager::class.java)?.activeNotifications?.size ?: -1 }.getOrDefault(-1)
        Log.i(TAG, "RUN_NUDGES: upcomingEvents=$upcoming, activeNotifications=$active (-1 means locked or unavailable)")
    }

    /** Events in the pass's window `[now, now + 1 day)`, or -1 when the memory is locked. Read-only, under the store lock. */
    private fun upcomingCount(context: Context): Int {
        val app = context.engram
        val session = app.vault.session ?: return -1
        return synchronized(session.store.lock) {
            if (app.vault.session !== session) -1
            else session.store.now().let { now -> session.store.eventsBetween(now, now + 24L * 60 * 60 * 1000, 500).size }
        }
    }

    /** Open a memory for the test without ever wiping one: create it only when there is none, then unlock. */
    private fun setUpVault(context: Context) {
        val vault = context.engram.vault
        runCatching {
            if (vault.state.value == VaultState.UNINITIALIZED) vault.create()
            if (vault.state.value == VaultState.LOCKED) vault.unlock()
            Log.i(TAG, "SETUP_TEST_VAULT: state=${vault.state.value}")
        }.onFailure { Log.w(TAG, "SETUP_TEST_VAULT failed", it) }
    }

    /** Store one event due [inMin] minutes from now, so a reminder for it can be posted and tapped. */
    private fun addEvent(context: Context, title: String, person: String, inMin: Long) {
        val app = context.engram
        val session = app.vault.session ?: run { Log.w(TAG, "ADD_TEST_EVENT: memory is locked"); return }
        synchronized(session.store.lock) {
            if (app.vault.session !== session) return
            val at = session.store.now() + inMin * 60_000L
            val r = session.store.capture(
                NewCapture(CaptureSource.MANUAL, ItemKind.EVENT, text = title, title = title, createdAt = session.store.now(), dueAt = at, people = listOf(person)),
            )
            when (r) {
                is CaptureResult.Stored -> Log.i(TAG, "ADD_TEST_EVENT: stored ${r.itemId} due in $inMin min")
                else -> Log.w(TAG, "ADD_TEST_EVENT: not stored ($r)")
            }
        }
    }

    companion object {
        const val RUN_NUDGES = "io.github.namanwtf.engram.debug.action.RUN_NUDGES"
        const val SETUP_TEST_VAULT = "io.github.namanwtf.engram.debug.action.SETUP_TEST_VAULT"
        const val ADD_TEST_EVENT = "io.github.namanwtf.engram.debug.action.ADD_TEST_EVENT"
        const val PREP_AND_RUN = "io.github.namanwtf.engram.debug.action.PREP_AND_RUN"
        /** Kept for callers of the old name. */
        const val ACTION = RUN_NUDGES
        private const val TAG = "NudgeDebug"
    }
}
