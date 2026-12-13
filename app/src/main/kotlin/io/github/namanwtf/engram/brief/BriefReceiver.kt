package io.github.namanwtf.engram.brief

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.namanwtf.engram.core.brief.BriefFire
import io.github.namanwtf.engram.core.brief.BriefKind
import java.time.ZoneId

/**
 * Not exported. Engram's own alarm says a brief is due; Android says the time, the time zone or Engram itself changed (the alarms are
 * armed again). A due brief is put together by [BriefFire] from the sealed digest, the calendar and the backup's preferences only:
 * this receiver never opens the memory (D163), and a test reads this file to keep it so.
 */
class BriefReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            BriefAlarms.ACTION_DUE -> {
                val kind = BriefKind.parse(intent.getStringExtra(BriefAlarms.EXTRA_KIND)) ?: return
                runCatching { fire(context, kind) }
                runCatching { BriefAlarms.arm(context) } // the next one
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED -> runCatching { BriefAlarms.arm(context) }
        }
    }

    companion object {
        /** Posts [kind] if it is due now. Only interfaces go in: the digest, the live facts, the ledger, the poster, the words. */
        fun fire(context: Context, kind: BriefKind, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): BriefFire.Outcome {
            val prefs = BriefPrefs(context)
            val fire = BriefFire(BriefDigests.of(context), BriefLive(context), prefs, BriefNotifier(context), ResourceBriefPhrases(context.resources))
            return fire.fire(kind, prefs.settings, now, zone)
        }
    }
}
