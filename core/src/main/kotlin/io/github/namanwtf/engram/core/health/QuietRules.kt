package io.github.namanwtf.engram.core.health

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil

/** How a watched source is doing, judged from its own history alone. */
enum class Rhythm {
    /** Too little history to know what is normal (under [QuietRules.MIN_HISTORY_DAYS] days, or under [QuietRules.MIN_CAPTURES] captures). */
    LEARNING,

    /** Nothing at all has come from it in the window that is read. */
    NOTHING_YET,

    /** Its silence now is like silences it had before at the same hours. */
    NORMAL,

    /** It has been silent much longer than usual, at hours when it normally is not. */
    QUIET,
}

/**
 * What [QuietRules.assess] found for one source. [perDay] is the median of captures per day over the last 14 days of its history (so a
 * source that keeps nothing on most days has 0); [chance] is how often, at the same hours on comparable days (weekday or weekend), it
 * kept something; null when there were too few such windows to say.
 */
data class SourceRhythm(
    val rhythm: Rhythm,
    val lastAt: Long?,
    val perDay: Double,
    val historyDays: Int,
    val captures: Int,
    val typicalGapMs: Long?,
    val silentMs: Long,
    val chance: Double?,
)

/**
 * The "unusually quiet" rule, pure and deterministic. A source is quiet when it has kept nothing for much longer than its normal gap
 * *and* comparable stretches of time before (the same hours, on days of the same kind: weekdays with weekdays, weekends with weekends)
 * almost always had something. A night or a weekend is therefore normal for a source that is always silent at night or at weekends.
 * When the silence is so long that too few comparable stretches fit in the history, a second rule applies: silent for more than twice
 * the longest gap it ever had (and at least two days).
 */
object QuietRules {
    const val DAY_MS = 86_400_000L
    /** How far back captures are read. */
    const val READ_DAYS = 56
    /** The history before the last capture that describes "normal". */
    const val HISTORY_DAYS = 28
    /** The rate shown ("about N a day") is the median over this many days. */
    const val RATE_DAYS = 14
    const val MIN_HISTORY_DAYS = 7
    const val MIN_CAPTURES = 10
    /** At least this many comparable windows before the same-hours rule speaks. */
    const val MIN_COMPARABLE = 4
    /** Comparable windows that had a capture, as a share, for the silence now to count as unusual. */
    const val USUAL_SHARE = 0.85
    /** The silence must be at least this many typical gaps long. */
    const val GAP_FACTOR = 3
    /** And never less than this, whatever the rate. */
    const val MIN_SILENCE_MS = 2 * 3_600_000L
    /** The long-silence rule: more than this many times the longest gap seen, and at least two days. */
    const val LONGEST_GAP_FACTOR = 2
    const val MIN_LONG_SILENCE_MS = 2 * DAY_MS

    /**
     * Judges one source. [times] are the capture times (epoch ms) read for it, in any order; [enabledAt] is when it was switched on (no
     * history counts from before that); [now] and [zone] say what "the same hours" and "a weekend" are.
     */
    fun assess(times: List<Long>, enabledAt: Long, now: Long, zone: ZoneId): SourceRhythm {
        val all = times.filter { it in enabledAt..now }.sorted()
        if (all.isEmpty()) {
            val since = maxOf(enabledAt, now - READ_DAYS * DAY_MS)
            return SourceRhythm(Rhythm.NOTHING_YET, null, 0.0, ((now - since) / DAY_MS).toInt(), 0, null, now - since, null)
        }
        val last = all.last()
        val silent = now - last
        val start = maxOf(enabledAt, last - HISTORY_DAYS * DAY_MS)
        val hist = all.filter { it >= start }
        val historyDays = ((last - start) / DAY_MS).toInt()
        val perDay = medianPerDay(hist, last, minOf(RATE_DAYS, maxOf(historyDays, 1)))
        val gaps = hist.zipWithNext { a, b -> b - a }.filter { it > 0 }
        val typicalGap = if (gaps.isEmpty()) null else median(gaps.map { it.toDouble() }).toLong()
        fun result(r: Rhythm, chance: Double?) = SourceRhythm(r, last, perDay, historyDays, hist.size, typicalGap, silent, chance)
        if (historyDays < MIN_HISTORY_DAYS || hist.size < MIN_CAPTURES) return result(Rhythm.LEARNING, null)

        // the same stretch of time, shifted back by whole days, entirely inside the history and on days of the same kind at both ends
        var comparable = 0
        var hit = 0
        val firstShift = maxOf(1, ceil(silent.toDouble() / DAY_MS).toInt())
        for (d in firstShift..HISTORY_DAYS) {
            val from = last - d * DAY_MS
            val to = now - d * DAY_MS
            if (from < start || to > last) continue
            if (weekend(from, zone) != weekend(last, zone) || weekend(to, zone) != weekend(now, zone)) continue
            comparable++
            if (anyIn(hist, from, to)) hit++
        }
        val chance = if (comparable >= MIN_COMPARABLE) hit.toDouble() / comparable else null
        val longEnough = silent >= maxOf(MIN_SILENCE_MS, GAP_FACTOR * (typicalGap ?: 0L))
        if (chance != null) return result(if (longEnough && chance >= USUAL_SHARE) Rhythm.QUIET else Rhythm.NORMAL, chance)
        val longest = gaps.maxOrNull() ?: 0L
        val farTooLong = silent >= maxOf(MIN_LONG_SILENCE_MS, LONGEST_GAP_FACTOR * longest)
        return result(if (farTooLong) Rhythm.QUIET else Rhythm.NORMAL, null)
    }

    /** Saturday and Sunday. (Countries with another weekend are not told apart yet.) */
    fun weekend(t: Long, zone: ZoneId): Boolean =
        Instant.ofEpochMilli(t).atZone(zone).dayOfWeek.let { it == DayOfWeek.SATURDAY || it == DayOfWeek.SUNDAY }

    /** The median count over [days] spans of 24 hours that end at [end]. */
    fun medianPerDay(sorted: List<Long>, end: Long, days: Int): Double {
        if (days <= 0) return 0.0
        val counts = (0 until days).map { i ->
            val to = end - i * DAY_MS
            val from = to - DAY_MS
            sorted.count { it > from && it <= to }.toDouble()
        }
        return median(counts)
    }

    /** Whether a time falls in (from, to]: the shifted window starts just after its own "last capture", as the silence now does. */
    private fun anyIn(sorted: List<Long>, from: Long, to: Long): Boolean {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (sorted[mid] <= from) lo = mid + 1 else hi = mid }
        return lo < sorted.size && sorted[lo] <= to
    }

    private fun median(xs: List<Double>): Double {
        if (xs.isEmpty()) return 0.0
        val s = xs.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }
}
