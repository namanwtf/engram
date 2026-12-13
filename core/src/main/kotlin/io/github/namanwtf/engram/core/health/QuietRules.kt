package io.github.namanwtf.engram.core.health

import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId

/** How a watched source is doing, judged from its own history alone. */
enum class Rhythm {
    /** Too little history to know what is normal (under [QuietRules.MIN_HISTORY_DAYS] days, or under [QuietRules.MIN_CAPTURES] captures). */
    LEARNING,

    /** Nothing at all has come from it yet, and it has not been on for longer than the window that is read. */
    NOTHING_YET,

    /** It was on before the window that is read and nothing came from it in all that time: stopped long ago, or never used. */
    SILENT_LONG,

    /** Its silence now is like silences it had before at the same hours. */
    NORMAL,

    /** It has been silent much longer than usual, at hours when it almost always kept something. */
    QUIET,
}

/**
 * What [QuietRules.assess] found for one source. [perDay] is the median of captures per day over the last 14 days of its history (so a
 * source that keeps nothing on most days has 0). [expected] is how many bursts it had, on average, in the comparable stretches of time
 * before (the same hours on days of the same kind); null when there were too few such stretches to say. [comparable] is how many there
 * were, [emptyShare] the share of them that had nothing.
 */
data class SourceRhythm(
    val rhythm: Rhythm,
    val lastAt: Long?,
    val perDay: Double,
    val historyDays: Int,
    val captures: Int,
    val typicalGapMs: Long?,
    val silentMs: Long,
    val expected: Double? = null,
    val comparable: Int = 0,
    val emptyShare: Double? = null,
)

/**
 * The "unusually quiet" rule, pure and deterministic, built so that a healthy source is almost never called quiet (a false alarm costs
 * the person's trust; a real stop is caught a little later instead).
 *
 * Captures less than [BURST_GAP_MS] apart count as one burst (a chat that posts five notifications in a minute is one event). The
 * silence now runs from the last capture to now. The same stretch of wall-clock time is looked at on each of the [HISTORY_DAYS] days
 * before, when it fits inside the history and both of its ends fall on days of the same kind as now (weekday or weekend): a night is
 * compared with nights, a Sunday with Sundays. With at least [MIN_COMPARABLE] such stretches, the source is quiet when
 *  * the silence is at least [MIN_SILENCE_MS] and [GAP_FACTOR] typical gaps long,
 *  * those stretches held on average at least [MIN_EXPECTED] bursts, so that a source behaving as it did would have stayed silent
 *    this long with a chance under 1 % (Poisson: e^-4.6), and
 *  * at most one in ten of them was empty (a source that is often silent at these hours is not judged by its average).
 * A simulation of healthy sources (steady, slow, bursty, screenshot-like) checked every two hours gives under 1 % false alarms
 * (QuietRulesTest). When the silence is so long that too few comparable stretches fit, a second rule applies: silent for more than
 * twice the longest gap it ever had, and at least two days.
 */
object QuietRules {
    const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L
    /** How far back captures are read. */
    const val READ_DAYS = 56
    /** The history before the last capture that describes "normal". */
    const val HISTORY_DAYS = 42
    /** The rate shown ("about N a day") is the median over this many days. */
    const val RATE_DAYS = 14
    const val MIN_HISTORY_DAYS = 7
    const val MIN_CAPTURES = 10
    /** Captures closer than this are one burst. */
    const val BURST_GAP_MS = 10 * 60_000L
    /** At least this many comparable stretches before the expected-count rule speaks. */
    const val MIN_COMPARABLE = 8
    /** The bursts expected in the silence for it to count as unusual: e^-4.6 is a 1 % chance of none. */
    const val MIN_EXPECTED = 4.6
    /** At most this share of the comparable stretches may have been empty. */
    const val MAX_EMPTY_SHARE = 0.1
    /** The silence must be at least this many typical gaps long. */
    const val GAP_FACTOR = 3
    /** And never less than this, whatever the rate. */
    const val MIN_SILENCE_MS = 6 * HOUR_MS
    /** The long-silence rule: more than this many times the longest gap seen, and at least two days. */
    const val LONGEST_GAP_FACTOR = 2
    const val MIN_LONG_SILENCE_MS = 2 * DAY_MS

    /**
     * Judges one source. [times] are the capture times (epoch ms) read for it, in any order; [enabledAt] is when it was switched on (no
     * history counts from before that); [now] and [zone] say what "the same hours" and "a weekend" are. [seenAt] is the latest capture
     * the app noted for it, which stays when items are forgotten: a forget is not a silence.
     */
    fun assess(times: List<Long>, enabledAt: Long, now: Long, zone: ZoneId, seenAt: Long? = null): SourceRhythm {
        val readFrom = now - READ_DAYS * DAY_MS
        val all = times.filter { it in maxOf(enabledAt, readFrom)..now }.sorted()
        val seen = seenAt?.takeIf { it in maxOf(enabledAt, readFrom)..now }
        if (all.isEmpty() && seen == null) {
            val since = maxOf(enabledAt, readFrom)
            val rhythm = if (enabledAt < readFrom) Rhythm.SILENT_LONG else Rhythm.NOTHING_YET
            return SourceRhythm(rhythm, null, 0.0, ((now - since) / DAY_MS).toInt(), 0, null, now - since)
        }
        val last = maxOf(all.lastOrNull() ?: Long.MIN_VALUE, seen ?: Long.MIN_VALUE)
        val silent = now - last
        val start = maxOf(enabledAt, last - HISTORY_DAYS * DAY_MS)
        val hist = all.filter { it >= start }
        val historyDays = ((last - start) / DAY_MS).toInt()
        val perDay = medianPerDay(hist, last, minOf(RATE_DAYS, maxOf(historyDays, 1)))
        val bursts = hist.filterIndexed { i, t -> i == 0 || t - hist[i - 1] > BURST_GAP_MS }
        val gaps = bursts.zipWithNext { a, b -> b - a }
        val typicalGap = if (gaps.isEmpty()) null else median(gaps.map { it.toDouble() }).toLong()
        fun result(r: Rhythm, expected: Double? = null, comparable: Int = 0, empty: Double? = null) =
            SourceRhythm(r, last, perDay, historyDays, hist.size, typicalGap, silent, expected, comparable, empty)
        if (historyDays < MIN_HISTORY_DAYS || hist.size < MIN_CAPTURES) return result(Rhythm.LEARNING)

        // the same wall-clock stretch on earlier days (a calendar day back, so a change of clock time does not shift it), entirely
        // inside the history and with both ends on days of the same kind as now
        val lastZ = Instant.ofEpochMilli(last).atZone(zone)
        val nowZ = Instant.ofEpochMilli(now).atZone(zone)
        val counts = ArrayList<Int>()
        for (d in 1..HISTORY_DAYS) {
            val from = lastZ.minusDays(d.toLong()).toInstant().toEpochMilli()
            val to = nowZ.minusDays(d.toLong()).toInstant().toEpochMilli()
            if (from < start || to > last) continue
            if (weekend(from, zone) != weekend(last, zone) || weekend(to, zone) != weekend(now, zone)) continue
            counts += countIn(bursts, from, to)
        }
        if (counts.size >= MIN_COMPARABLE) {
            val expected = counts.average()
            val empty = counts.count { it == 0 }.toDouble() / counts.size
            val longEnough = silent >= maxOf(MIN_SILENCE_MS, GAP_FACTOR * (typicalGap ?: 0L))
            val quiet = longEnough && expected >= MIN_EXPECTED && empty <= MAX_EMPTY_SHARE
            return result(if (quiet) Rhythm.QUIET else Rhythm.NORMAL, expected, counts.size, empty)
        }
        val longest = gaps.maxOrNull() ?: 0L
        val farTooLong = silent >= maxOf(MIN_LONG_SILENCE_MS, LONGEST_GAP_FACTOR * longest)
        return result(if (farTooLong) Rhythm.QUIET else Rhythm.NORMAL, comparable = counts.size)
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

    /** How many times fall in (from, to]: the shifted stretch starts just after its own "last capture", as the silence now does. */
    private fun countIn(sorted: List<Long>, from: Long, to: Long): Int = upper(sorted, to) - upper(sorted, from)

    /** The number of elements <= [t]. */
    private fun upper(sorted: List<Long>, t: Long): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (sorted[mid] <= t) lo = mid + 1 else hi = mid }
        return lo
    }

    private fun median(xs: List<Double>): Double {
        if (xs.isEmpty()) return 0.0
        val s = xs.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
    }
}
