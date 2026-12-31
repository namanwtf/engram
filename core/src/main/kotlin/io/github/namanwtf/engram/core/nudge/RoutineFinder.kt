package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.Ids
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.sqrt

/**
 * Finds the routines `memory.patterns` serves (spec/cosmos-link-v1-memory.md 2.5 and 3.7), by plain counting, with no AI. Something the
 * person does again — a note of the same type and title, a session with the same task (a session is a note of type AI chat, so both are
 * [NoteOcc] grouped by type and title), or a to-do ticked off with the same words ([TodoOcc]) — at least [MIN_COUNT] times, at a steady
 * gap, is a routine. Calls and stays never reach here (D142), nor anything sensitive (2.6): the store leaves those out before it calls in.
 *
 * Pure and Android-free: occurrences in, routines out, with the device's [ZoneId] for the wall-clock fields of [UsualAt] so "every
 * Monday at 9" reads in the person's own time, not UTC. The same grouping always makes the same `r_` id, so a routine keeps its id between
 * calls. Detection is deliberately simple and local to Engram; the contract leaves the "how" to Engram ("plain counting"), so these bands
 * and thresholds are ours to tune and are pinned by the tests, not by the wire.
 */
object RoutineFinder {
    /** One time the person did a thing, by the id of the note, to-do or session the caller may read (session ids carry their `s_`). */
    data class Occurrence(val id: String, val at: Long)

    /** A note or session the person kept: its [id] (an item id), its [type] and [title] to group by, [isSession] to prefix a session id, and when. */
    data class NoteOcc(val id: String, val type: String, val title: String, val at: Long, val isSession: Boolean)

    /** A to-do the person ticked off: its [text] to group by, its `t_`-less [id], and when it was done. */
    data class TodoOcc(val text: String, val id: String, val at: Long)

    enum class Cadence(val wire: String) { DAILY("daily"), WEEKDAYS("weekdays"), WEEKLY("weekly"), MONTHLY("monthly"), YEARLY("yearly") }

    /** The wall-clock shape of a routine (2.5): the usual minute of the day, and, by cadence, the usual weekdays, day of the month, or month. */
    class UsualAt(val minuteOfDay: Int, val daysOfWeek: List<Int>?, val dayOfMonth: Int?, val month: Int?) {
        fun json(): JsonObject = buildJsonObject {
            put("minuteOfDay", minuteOfDay)
            daysOfWeek?.let { d -> putJsonArray("daysOfWeek") { d.forEach { add(JsonPrimitive(it)) } } }
            dayOfMonth?.let { put("dayOfMonth", it) }
            month?.let { put("month", it) }
        }
    }

    /** One routine, the 2.5 wire object via [json]. [regularity] (lower is steadier) orders them and is not sent. */
    class Routine(
        val id: String, val title: String, val cadence: Cadence, val usualAt: UsualAt,
        val lastAt: Long, val count: Int, val examples: List<Occurrence>, val regularity: Double,
    ) {
        fun json(): JsonObject = buildJsonObject {
            put("id", id); put("title", title); put("cadence", cadence.wire); put("usualAt", usualAt.json())
            put("lastAt", lastAt); put("count", count)
            putJsonArray("examples") { examples.forEach { e -> add(buildJsonObject { put("id", e.id); put("at", e.at) }) } }
        }
    }

    /** At least this many times, so there are at least two gaps to read a cadence from. */
    const val MIN_COUNT = 3
    const val MAX_ROUTINES = 50
    const val MAX_EXAMPLES = 3
    const val MAX_TITLE = 120
    /** A gap counts as "on cadence" when at least this fraction of gaps fall in its band: one skipped turn is tolerated, an irregular series is not. */
    private const val STEADY_FRACTION = 0.6

    /**
     * Every routine across [notes] and [todos], steadiest first, at most [MAX_ROUTINES]. Notes group by (type, title), to-dos by their
     * words; a group with fewer than [MIN_COUNT] distinct days, or no steady cadence, is dropped.
     */
    fun find(notes: List<NoteOcc>, todos: List<TodoOcc>, zone: ZoneId): List<Routine> {
        val out = ArrayList<Routine>()
        notes.groupBy { "note\u0000" + it.type + "\u0000" + norm(it.title) }.forEach { (key, occ) ->
            val newest = occ.maxByOrNull { it.at }!!
            routineOf(key, newest.title, occ.map { Occurrence(if (it.isSession) "s_" + it.id else it.id, it.at) }, zone)?.let { out += it }
        }
        todos.groupBy { "todo\u0000" + norm(it.text) }.forEach { (key, occ) ->
            val newest = occ.maxByOrNull { it.at }!!
            routineOf(key, newest.text, occ.map { Occurrence("t_" + it.id, it.at) }, zone)?.let { out += it }
        }
        return out.sortedWith(compareBy({ it.regularity }, { -it.count }, { -it.lastAt }, { it.id })).take(MAX_ROUTINES)
    }

    private fun routineOf(key: String, title: String, occurrences: List<Occurrence>, zone: ZoneId): Routine? {
        if (occurrences.size < MIN_COUNT) return null
        val occ = occurrences.sortedBy { it.at }
        val zoned = occ.map { Instant.ofEpochMilli(it.at).atZone(zone) }
        val dates = zoned.map { it.toLocalDate() }
        val distinct = dates.distinct().sorted()
        if (distinct.size < MIN_COUNT) return null
        val gaps = distinct.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }.filter { it > 0 }
        if (gaps.isEmpty()) return null
        val cadence = cadenceOf(distinct, gaps) ?: return null
        if (!steady(cadence, gaps)) return null
        val minutes = zoned.map { it.hour * 60 + it.minute }
        val usual = usualAt(cadence, distinct, minutes)
        return Routine(
            id = "r_" + Ids.stable26(key),
            title = title.trim().take(MAX_TITLE),
            cadence = cadence, usualAt = usual,
            lastAt = occ.last().at, count = occ.size,
            examples = occ.asReversed().take(MAX_EXAMPLES), // the newest first
            regularity = cov(gaps.map { it.toDouble() }),
        )
    }

    /** The cadence the median gap (in days) points to, or null when no band fits — then it is not a routine. */
    private fun cadenceOf(distinct: List<LocalDate>, gaps: List<Long>): Cadence? {
        val m = medianLong(gaps)
        return when {
            m <= 2L -> if (distinct.all { it.dayOfWeek.value in 1..5 }) Cadence.WEEKDAYS else Cadence.DAILY
            m in 5L..10L -> Cadence.WEEKLY
            m in 24L..38L -> Cadence.MONTHLY
            m in 330L..400L -> Cadence.YEARLY
            else -> null
        }
    }

    /** True when enough gaps fall in the cadence's band that the series reads as regular, not as a few scattered coincidences. */
    private fun steady(cadence: Cadence, gaps: List<Long>): Boolean {
        val band: (Long) -> Boolean = when (cadence) {
            Cadence.DAILY -> { g -> g <= 2L }
            Cadence.WEEKDAYS -> { g -> g in 1L..4L } // 1 within the week, 3 across a weekend, with a day of slack either side
            Cadence.WEEKLY -> { g -> g in 6L..9L }
            Cadence.MONTHLY -> { g -> g in 26L..35L }
            Cadence.YEARLY -> { g -> g in 330L..400L }
        }
        return gaps.count(band).toDouble() / gaps.size >= STEADY_FRACTION
    }

    private fun usualAt(cadence: Cadence, distinct: List<LocalDate>, minutes: List<Int>): UsualAt {
        val minuteOfDay = medianInt(minutes)
        val daysOfWeek = when (cadence) {
            Cadence.WEEKLY, Cadence.WEEKDAYS -> distinct.map { it.dayOfWeek.value }.distinct().sorted()
            else -> null
        }
        val dayOfMonth = if (cadence == Cadence.MONTHLY || cadence == Cadence.YEARLY) medianInt(distinct.map { it.dayOfMonth }) else null
        val month = if (cadence == Cadence.YEARLY) medianInt(distinct.map { it.monthValue }) else null
        return UsualAt(minuteOfDay, daysOfWeek, dayOfMonth, month)
    }

    /** Lower (space, case and repeated-space insensitive) for grouping; the shown title stays as the person wrote it. */
    private fun norm(s: String): String = s.trim().lowercase().replace(Regex("\\s+"), " ")

    private fun medianLong(xs: List<Long>): Long = xs.sorted()[xs.size / 2]
    private fun medianInt(xs: List<Int>): Int = xs.sorted()[xs.size / 2]

    /** Coefficient of variation of the gaps: standard deviation over the mean. Lower means steadier; the mean is never 0 here (gaps > 0). */
    private fun cov(xs: List<Double>): Double {
        val mean = xs.average()
        if (mean <= 0.0) return Double.MAX_VALUE
        val variance = xs.sumOf { (it - mean) * (it - mean) } / xs.size
        return sqrt(variance) / mean
    }
}
