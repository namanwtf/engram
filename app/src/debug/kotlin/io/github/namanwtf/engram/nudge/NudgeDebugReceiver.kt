package io.github.namanwtf.engram.nudge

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
 * - `RUN_NUDGES`     — one nudge pass now, so a posted reminder appears. No-op while the memory is locked.
 * - `SETUP_TEST_VAULT` — open a memory for the test: create it if there is none, then unlock. It NEVER destroys an existing memory, so it
 *                        cannot wipe real data; for a clean slate, clear the app's data or use a fresh emulator.
 * - `ADD_TEST_EVENT` — store one calendar-style event (a manual capture, so no source consent is needed) due `in_min` minutes from now
 *                      (default 120), with `title` (default "Dinner with Asha") and a `person` (default "Asha"). Needs the memory unlocked.
 *
 * Trigger, e.g.:
 *   adb shell am broadcast -a io.github.namanwtf.engram.debug.action.SETUP_TEST_VAULT io.github.namanwtf.engram.debug
 *   adb shell am broadcast -a io.github.namanwtf.engram.debug.action.ADD_TEST_EVENT --es title "Dinner with Asha" --es person Asha --el in_min 120 io.github.namanwtf.engram.debug
 *   adb shell am broadcast -a io.github.namanwtf.engram.debug.action.RUN_NUDGES io.github.namanwtf.engram.debug
 */
class NudgeDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val work: () -> Unit = when (intent.action) {
            RUN_NUDGES -> { { NudgeRunner.runOnce(app) } }
            SETUP_TEST_VAULT -> { { setUpVault(context) } }
            ADD_TEST_EVENT -> {
                val title = intent.getStringExtra("title")?.ifBlank { null } ?: "Dinner with Asha"
                val person = intent.getStringExtra("person")?.ifBlank { null } ?: "Asha"
                val inMin = intent.getLongExtra("in_min", 120L)
                ({ addEvent(context, title, person, inMin) })
            }
            else -> return
        }
        val pending = goAsync() // keep the broadcast alive while the work runs off the main thread
        Thread({ try { work() } finally { pending.finish() } }, "engram-nudge-debug").apply { isDaemon = true }.start()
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
        /** Kept for callers of the old name. */
        const val ACTION = RUN_NUDGES
        private const val TAG = "NudgeDebug"
    }
}
