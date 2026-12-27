package io.github.namanwtf.engram.nudge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Debug builds only. Runs one nudge pass on demand, so a joint round-trip test can make a real reminder appear on the phone and then
 * exercise the hand-off to Atom. Never present in a release build (it lives in the debug source set). The memory must be unlocked; when
 * it is locked the pass is a no-op.
 *
 * Trigger it with: `adb shell am broadcast -a io.github.namanwtf.engram.debug.action.RUN_NUDGES io.github.namanwtf.engram.debug`.
 */
class NudgeDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val app = context.applicationContext
        val pending = goAsync() // keep the broadcast alive while the pass runs off the main thread
        Thread({ try { NudgeRunner.runOnce(app) } finally { pending.finish() } }, "engram-nudge-debug").apply { isDaemon = true }.start()
    }

    companion object {
        const val ACTION = "io.github.namanwtf.engram.debug.action.RUN_NUDGES"
    }
}
