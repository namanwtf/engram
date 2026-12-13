package io.github.namanwtf.engram.brief

import android.content.Context
import androidx.core.content.edit
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefLedger
import io.github.namanwtf.engram.core.brief.BriefMode
import io.github.namanwtf.engram.core.brief.BriefSchedule
import io.github.namanwtf.engram.core.brief.BriefSettings
import java.time.LocalDate

/**
 * The briefs' plain preferences (D160, D166): two switches, two times, the mode, the date each brief was last posted, and the notes of
 * what was posted while locked, which the next unlock writes to the activity log. Nothing from the memory: dates, times and counts.
 */
class BriefPrefs(context: Context) : BriefLedger {
    private val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    var settings: BriefSettings
        get() = BriefSettings(
            morningOn = p.getBoolean("morning_on", true),
            morningMinutes = BriefSchedule.clamp(BriefKind.MORNING, p.getInt("morning_min", BriefSchedule.MORNING_DEFAULT)),
            nightOn = p.getBoolean("night_on", true),
            nightMinutes = BriefSchedule.clamp(BriefKind.NIGHT, p.getInt("night_min", BriefSchedule.NIGHT_DEFAULT)),
            mode = BriefMode.parse(p.getString("mode", null)),
        )
        set(s) = p.edit {
            putBoolean("morning_on", s.morningOn); putInt("morning_min", BriefSchedule.clamp(BriefKind.MORNING, s.morningMinutes))
            putBoolean("night_on", s.nightOn); putInt("night_min", BriefSchedule.clamp(BriefKind.NIGHT, s.nightMinutes))
            putString("mode", s.mode.wire)
        }

    override fun lastPosted(kind: BriefKind): LocalDate? = p.getString("posted_${kind.wire}", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    override fun posted(kind: BriefKind, date: LocalDate, at: Long, counts: Map<String, Int>) {
        val note = AuditNote(kind, date, at, counts.values.sum()).encode()
        p.edit {
            putString("posted_${kind.wire}", date.toString())
            putString("audit", (pendingNotes() + note).takeLast(MAX_NOTES).joinToString("\n"))
        }
    }

    /** What was posted and not yet written to the activity log. */
    fun pendingAudit(): List<AuditNote> = pendingNotes().mapNotNull(AuditNote::decode)

    fun clearAudit() = p.edit { remove("audit") }

    private fun pendingNotes(): List<String> = p.getString("audit", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    fun clear() = p.edit { clear() }

    /** One posted brief: its kind, its date, when, and how many things it counted. Never a word of what it said. */
    data class AuditNote(val kind: BriefKind, val date: LocalDate, val at: Long, val count: Int) {
        fun encode() = "${kind.wire},$date,$at,$count"

        companion object {
            fun decode(s: String): AuditNote? = runCatching {
                val (k, d, a, c) = s.split(',')
                AuditNote(BriefKind.parse(k) ?: return null, LocalDate.parse(d), a.toLong(), c.toInt())
            }.getOrNull()
        }
    }

    companion object {
        const val FILE = "engram_briefs"
        private const val MAX_NOTES = 30
    }
}
