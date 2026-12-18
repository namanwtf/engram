package io.github.namanwtf.engram.brief

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.namanwtf.engram.core.brief.BriefFire
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.extras.Extras
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * Not exported. Engram's own alarm says a brief is due; Android says the time, the time zone or Engram itself changed (the alarms are
 * armed again). A due brief is put together by [BriefFire] from the sealed digest, the calendar and the backup's preferences only:
 * this receiver never opens the memory (D163), and a test reads this file to keep it so.
 */
class BriefReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val kind = BriefKind.parse(intent.getStringExtra(BriefAlarms.EXTRA_KIND))
        if (action != BriefAlarms.ACTION_DUE && action !in REARM) return
        // the calendar read, the Keystore and the files are kept off the main thread; Android waits for finish()
        val pending = goAsync()
        val app = context.applicationContext
        worker.execute {
            try {
                if (action == BriefAlarms.ACTION_DUE && kind != null) runCatching { fire(app, kind) }
                runCatching { BriefAlarms.arm(app) } // the next one
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        /** Arms the briefs on the receiver's own thread, so an arm from the app and one after a fire never race each other. */
        fun armLater(context: Context) {
            val app = context.applicationContext
            worker.execute { runCatching { BriefAlarms.arm(app) } }
        }

        private val REARM = setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED)
        private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "engram-briefs").apply { isDaemon = true } }

        /**
         * Posts [kind] if it is due now. Nothing without a memory (deleted, or never made) or while the extra is off (D300): its
         * alarms are cancelled instead. Only interfaces go in: the digest, the live facts, the ledger, the poster, the words.
         */
        fun fire(context: Context, kind: BriefKind, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): BriefFire.Outcome {
            if (!BriefAlarms.memoryExists(context) || !Extras.briefsOn(context)) { BriefAlarms.cancel(context); return BriefFire.Outcome.NotDue }
            val prefs = BriefPrefs(context)
            val fire = BriefFire(BriefDigests.of(context), BriefLive(context), prefs, BriefNotifier(context), ResourceBriefPhrases(context.resources))
            return fire.fire(kind, prefs.settings, now, zone)
        }
    }
}
