package io.github.namanwtf.engram.extras

import android.content.Context
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.brief.BriefAlarms
import io.github.namanwtf.engram.brief.BriefPrefs
import io.github.namanwtf.engram.brief.Briefs
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * Decides the extras once for a memory (D302), at its first opening by a version that has them, before anything is shown: what the
 * person used keeps working, the rest is off. A new memory has used nothing, so both are off. Each decision is a row of the activity
 * log (no content: which extra, on or off, and why). Nothing is deleted.
 */
object ExtrasMigration {
    data class Decision(val briefs: Boolean, val matters: Boolean)

    /** The rule, on its own for the tests: [briefChoice] what the person saved for the briefs (null: never saved), the rows of What matters. */
    fun decide(briefChoice: Pair<Boolean, Boolean>?, mattersRows: Long, feedbackRows: Long) =
        Decision(Extras.fromBriefChoice(briefChoice), Extras.fromMattersUse(mattersRows, feedbackRows))

    /** Runs at each opening; does its work only the first time. Then tells the store whether What matters counts. */
    fun run(context: Context, store: MemoryStore) {
        val prefs = AppPrefs(context)
        if (!prefs.extrasDecided) {
            val (rows, taps) = synchronized(store.lock) { store.db.count("SELECT COUNT(*) FROM matters") to store.db.count("SELECT COUNT(*) FROM feedback") }
            val choice = BriefPrefs(context).personChoice()
            val d = decide(choice, rows, taps)
            prefs.extraBriefs = d.briefs
            prefs.extraMatters = d.matters
            if (!d.briefs) { runCatching { BriefAlarms.cancel(context) }; runCatching { Briefs.cancelShown(context) } }
            runCatching {
                synchronized(store.lock) {
                    store.audit.log("engram", AUDIT_ACTION, "none", detail("briefs", d.briefs, used = d.briefs))
                    store.audit.log("engram", AUDIT_ACTION, "none", detail("matters", d.matters, used = d.matters))
                }
            }
            prefs.extrasDecided = true
        }
        store.matters.enabled = prefs.extraMatters
    }

    /** The activity log's action for an extra switched (by the person, or once here). */
    const val AUDIT_ACTION = "extra_set"

    /** "briefs=on", "matters=off;was=unused": which extra, on or off, and for this decision whether it was in use before. */
    fun detail(extra: String, on: Boolean, used: Boolean? = null): String =
        "$extra=" + (if (on) "on" else "off") + when (used) { null -> ""; true -> ";was=used"; false -> ";was=unused" }
}
