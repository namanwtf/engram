package io.github.namanwtf.engram.core.places

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** Distances on the earth, and the rounding a stored centre gets. */
object Geo {
    private const val EARTH_M = 6_371_008.8

    /** Great-circle distance in metres (haversine). */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2)
        val dp = p2 - p1; val dl = Math.toRadians(lon2 - lon1)
        val h = sin(dp / 2).pow(2) + cos(p1) * cos(p2) * sin(dl / 2).pow(2)
        return 2 * EARTH_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /**
     * A stored centre is rounded to 4 decimals of a degree (about 11 m north-south): enough to match a named place of 100 m and more,
     * and no finer than a stay needs.
     */
    fun round(v: Double): Double = (v * 10_000).roundToLong() / 10_000.0

    fun valid(lat: Double, lon: Double): Boolean = !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0
}

/** One location fix as Android gave it: when, where, and how accurate (metres, 68% radius). Held only until its stay is closed. */
data class Fix(val t: Long, val lat: Double, val lon: Double, val accuracyM: Double)

/** A stay found in a run of fixes: the centre of its fixes (not rounded yet), their mean accuracy, arrival, departure. */
data class DetectedStay(val lat: Double, val lon: Double, val accuracyM: Double, val arrivedAt: Long, val leftAt: Long, val fixes: Int) {
    val durationMs: Long get() = leftAt - arrivedAt
}

/**
 * How stays are told apart (D141). The defaults are for precise location; [COARSE] for the approximate location Android gives when the
 * person allowed only that (about 2 km on Android 12 and newer).
 */
data class StayConfig(
    /** A fix this close to the centre of the stay so far belongs to it. */
    val radiusM: Double = 120.0,
    /** Shorter than this is a stop, not a stay (traffic, a red light, a petrol pump). */
    val minStayMs: Long = 10 * MINUTE,
    /** A fix less accurate than this says nothing about where the person is: it is dropped. */
    val maxAccuracyM: Double = 250.0,
    /** A single fix away that is followed within this time by one back inside is noise (a jump of the fix), not a departure. */
    val noiseWindowMs: Long = 10 * MINUTE,
    /** ... when it is at most this far away. A fix further away than this is a departure whatever follows. */
    val noiseMaxM: Double = 1_000.0,
    /**
     * Engram asks Android for a fix only after a move of some distance (D141), so a silence means "did not move". When the first fix
     * away comes after a silence, the person is taken to have left in time to get there at [travelSpeedMps], with [travelSlackMs] to
     * spare, but never more than [maxSilentExtendMs] after the last fix inside (the phone may have been off).
     */
    val travelSpeedMps: Double = 8.3,
    val travelSlackMs: Long = 5 * MINUTE,
    val maxSilentExtendMs: Long = 12 * HOUR,
    /** No stay is longer than this; a longer one is closed and a new one begins (keeps the time queries bounded). */
    val maxStayMs: Long = MAX_STAY_MS,
) {
    companion object {
        const val MINUTE = 60_000L
        const val HOUR = 3_600_000L
        const val MAX_STAY_MS = 7 * 24 * HOUR
        val PRECISE = StayConfig()
        val COARSE = StayConfig(radiusM = 1_500.0, minStayMs = 20 * MINUTE, maxAccuracyM = 5_000.0, noiseMaxM = 5_000.0)
    }
}

/**
 * The stay that is still open, as a summary (D141): its first and last time, the weighted sums of its centre, and its accuracy. No fix
 * is kept in it, so however long the stay and however often Android sends a fix, it takes the same few numbers.
 */
data class OpenStay(val firstT: Long, val lastT: Long, val wLat: Double, val wLon: Double, val w: Double, val accSum: Double, val n: Int) {
    val lat: Double get() = wLat / w
    val lon: Double get() = wLon / w
    val accuracyM: Double get() = accSum / n

    fun add(f: Fix): OpenStay {
        val weight = weightOf(f)
        return OpenStay(firstT, maxOf(lastT, f.t), wLat + f.lat * weight, wLon + f.lon * weight, w + weight, accSum + f.accuracyM, n + 1)
    }

    fun distanceTo(f: Fix) = Geo.distanceM(lat, lon, f.lat, f.lon)

    companion object {
        fun of(f: Fix): OpenStay { val weight = weightOf(f); return OpenStay(f.t, f.t, f.lat * weight, f.lon * weight, weight, f.accuracyM, 1) }
        private fun weightOf(f: Fix) = 1.0 / maxOf(f.accuracyM, 5.0).pow(2)
    }
}

/**
 * What the detector carries from one run to the next, kept in the encrypted memory between runs: the open stay, a fix away from it
 * that may still be noise, and [floor], before which no fix counts (a deleted hour must not come back from a fix that arrives late).
 */
data class DetectorState(val open: OpenStay? = null, val away: Fix? = null, val floor: Long? = null) {
    /** The newest time already taken in: an older fix that arrives later is ignored. */
    val seenUntil: Long? get() = listOfNotNull(open?.lastT, away?.t).maxOrNull()

    fun encode(): String = listOf(
        open?.let { listOf(it.firstT, it.lastT, it.wLat, it.wLon, it.w, it.accSum, it.n).joinToString(",") } ?: "",
        away?.let { listOf(it.t, it.lat, it.lon, it.accuracyM).joinToString(",") } ?: "",
        floor?.toString() ?: "",
    ).joinToString("|")

    companion object {
        fun decode(s: String?): DetectorState {
            if (s.isNullOrBlank()) return DetectorState()
            val p = s.split('|')
            if (p.size != 3) return DetectorState()
            val o = p[0].takeIf { it.isNotEmpty() }?.split(',')?.let { f ->
                runCatching { OpenStay(f[0].toLong(), f[1].toLong(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), f[5].toDouble(), f[6].toInt()) }.getOrNull()
                    ?.takeIf { it.w > 0 && it.n > 0 && it.lastT >= it.firstT && Geo.valid(it.lat, it.lon) }
            }
            val a = p[1].takeIf { it.isNotEmpty() }?.split(',')?.let { f -> runCatching { Fix(f[0].toLong(), f[1].toDouble(), f[2].toDouble(), f[3].toDouble()) }.getOrNull() }
            return DetectorState(o, a, p[2].toLongOrNull())
        }
    }
}

/**
 * Turns location fixes into stays (D141): a stay is at least [StayConfig.minStayMs] within [StayConfig.radiusM] of its centre. Pure and
 * deterministic, so it is tested on the JVM with made-up fixes. A run takes the state of the last run and the fixes that came since:
 * [Result.stays] are the stays that ended, [Result.state] what the next run needs (a summary of the open stay and at most one fix
 * away). The caller deletes every fix it gave, so no fix outlives the run that read it.
 */
class StayDetector(private val c: StayConfig = StayConfig.PRECISE) {
    data class Result(val stays: List<DetectedStay>, val state: DetectorState)

    /** One run with no earlier state (tests, and the first run). */
    fun run(fixes: List<Fix>, now: Long, flush: Boolean = false): Result = run(DetectorState(), fixes, now, flush)

    /**
     * [fixes] in any order (sorted here); fixes not newer than what [state] already took in, or before its floor, are ignored. [now]: a
     * fix away older than the noise window with nothing after it is a departure. [flush]: the source is being switched off or paused,
     * so the open stay ends at its last fix and nothing is carried on (but the floor).
     */
    fun run(state: DetectorState, fixes: List<Fix>, now: Long, flush: Boolean = false): Result {
        val out = ArrayList<DetectedStay>()
        var cur: OpenStay? = state.open
        var away: Fix? = state.away
        val seen = state.seenUntil ?: Long.MIN_VALUE
        val floor = state.floor ?: Long.MIN_VALUE
        val usable = fixes.filter { it.t > seen && it.t >= floor && it.accuracyM.isFinite() && it.accuracyM >= 0 && it.accuracyM <= c.maxAccuracyM && Geo.valid(it.lat, it.lon) }
        for (f in usable.sortedBy { it.t }) {
            val cl = cur
            if (cl == null) { cur = OpenStay.of(f); continue }
            if (f.t - cl.firstT > c.maxStayMs) { close(cl, null, out); cur = OpenStay.of(f); away = null; continue }
            val d = cl.distanceTo(f)
            val inside = d <= c.radiusM
            // an inaccurate fix whose circle still reaches the stay says nothing new (an accuracy jump): it neither joins nor ends it
            val jump = !inside && f.accuracyM > c.radiusM && d - f.accuracyM <= c.radiusM
            val pending = away
            when {
                jump -> Unit
                inside && pending != null && f.t - pending.t <= c.noiseWindowMs && cl.distanceTo(pending) <= c.noiseMaxM -> { away = null; cur = cl.add(f) } // the fix away was noise
                inside && pending != null -> {
                    close(cl, pending, out); away = null
                    val next = OpenStay.of(pending)
                    cur = if (next.distanceTo(f) <= c.radiusM) next.add(f) else { close(next, f, out); OpenStay.of(f) }
                }
                inside -> cur = cl.add(f)
                pending != null -> {
                    // two fixes away in a row: the person left at the first one
                    close(cl, pending, out); away = null
                    val next = OpenStay.of(pending)
                    cur = if (next.distanceTo(f) <= c.radiusM) next.add(f) else { close(next, f, out); OpenStay.of(f) }
                }
                d <= c.noiseMaxM -> away = f
                else -> { close(cl, f, out); cur = OpenStay.of(f) }
            }
        }
        val open = cur ?: return Result(out, DetectorState(floor = state.floor))
        val pending = away
        if (flush) {
            if (pending != null) { close(open, pending, out); close(OpenStay.of(pending), null, out) } else close(open, null, out)
            return Result(out, DetectorState(floor = state.floor))
        }
        if (pending != null && now - pending.t > c.noiseWindowMs) {
            close(open, pending, out)
            return Result(out, DetectorState(OpenStay.of(pending), null, state.floor))
        }
        return Result(out, DetectorState(open, pending, state.floor))
    }

    /**
     * "Delete this hour or day" ([from] to [to]; the caller never passes a [to] after now) as it touches the stay still open (D144). The
     * part of an open stay before [from] ends at [from] (returned, when long enough to be a stay); the part inside the range goes; the
     * part after [to], when the stay had fixes after it, stays open from [to] with the same centre and weights (the summary does not
     * say which fixes were where, so its centre is kept as it was). A fix away inside the range goes, and no fix before [to] is taken
     * in later.
     */
    fun cut(state: DetectorState, from: Long, to: Long): Pair<DetectedStay?, DetectorState> {
        val floor = maxOf(state.floor ?: Long.MIN_VALUE, to)
        val open = state.open
        val awayAfter = state.away?.takeIf { it.t >= to }
        if (open == null) return null to DetectorState(null, state.away?.takeIf { it.t !in from until to }, floor)
        if (open.firstT >= to) return null to DetectorState(open, awayAfter, floor) // began after the range: untouched
        // what goes on after the range: the same stay, from the end of the range to its last fix
        val after = if (open.lastT > to) open.copy(firstT = to) else null
        val before = if (open.firstT < from) {
            // began before: that part ends where the range begins (no later than a silence can stretch it)
            val end = minOf(from, open.lastT + c.maxSilentExtendMs, open.firstT + c.maxStayMs)
            if (end - open.firstT >= c.minStayMs) DetectedStay(open.lat, open.lon, open.accuracyM, open.firstT, end, open.n) else null
        } else null
        return before to DetectorState(after, awayAfter, floor)
    }

    /** Ends [cl]; [next] is the first fix of where the person went (null: the stay ends at its last fix). Keeps it if long enough. */
    private fun close(cl: OpenStay, next: Fix?, out: MutableList<DetectedStay>) {
        val last = cl.lastT
        val left = if (next == null) last else {
            val travel = (Geo.distanceM(cl.lat, cl.lon, next.lat, next.lon) / c.travelSpeedMps * 1000).toLong() + c.travelSlackMs
            (next.t - travel).coerceIn(last, minOf(last + c.maxSilentExtendMs, next.t))
        }
        val arrived = cl.firstT
        val end = minOf(left, arrived + c.maxStayMs)
        if (end - arrived < c.minStayMs) return
        out += DetectedStay(cl.lat, cl.lon, cl.accuracyM, arrived, end, cl.n)
    }
}
