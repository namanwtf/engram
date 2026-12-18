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
 * The briefs' plain preferences (D160, D166): two switches, two times, the mode, the date each brief was last dealt with, and the notes of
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

    /**
     * What the person chose for the two briefs, or null when they never saved a choice: the switches are written only when the person
     * saves the settings ([settings]'s setter), so an install that kept the defaults has neither key. Read once by the extras (D302).
     */
    fun personChoice(): Pair<Boolean, Boolean>? =
        if (!p.contains("morning_on") && !p.contains("night_on")) null else p.getBoolean("morning_on", true) to p.getBoolean("night_on", true)

    override fun lastHandled(kind: BriefKind): LocalDate? = p.getString("handled_${kind.wire}", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    override fun posted(kind: BriefKind, date: LocalDate, at: Long, counts: Map<String, Int>) {
        val note = AuditNote(kind, date, at, counts.values.sum()).encode()
        p.edit {
            putString("handled_${kind.wire}", date.toString())
            putString("audit", (pendingNotes() + note).takeLast(MAX_NOTES).joinToString("\n"))
        }
    }

    /** Refused or failed: the date is dealt with, so the next alarm is for the next date; nothing goes to the activity log. */
    override fun handled(kind: BriefKind, date: LocalDate) = p.edit { putString("handled_${kind.wire}", date.toString()) }

    /**
     * When a brief was first armed with nothing handled yet (a new memory, or one whose settings were cleared): kept like the handled
     * dates, through switching and retiming, and gone only with [clear].
     */
    fun firstArmedAt(kind: BriefKind): Long? = p.getLong("first_armed_${kind.wire}", -1L).takeIf { it >= 0 }

    fun firstArmed(kind: BriefKind, at: Long) = p.edit { putLong("first_armed_${kind.wire}", at) }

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
