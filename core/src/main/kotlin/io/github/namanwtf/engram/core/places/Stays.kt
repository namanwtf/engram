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
 * Turns location fixes into stays (D141): a stay is at least [StayConfig.minStayMs] within [StayConfig.radiusM] of its centre. Pure and
 * deterministic, so it is tested on the JVM with made-up fixes. It is run over every fix still buffered (the fixes since the start of
 * the stay that is still open): [Result.stays] are the stays that ended, [Result.keep] the fixes that must stay in the buffer (the open
 * stay, and a fix away that may still turn out to be noise). Everything else is dropped by the caller, so no fix outlives its stay.
 */
class StayDetector(private val c: StayConfig = StayConfig.PRECISE) {
    data class Result(val stays: List<DetectedStay>, val keep: List<Fix>)

    private class Cluster(first: Fix) {
        val fixes = arrayListOf(first)
        var wLat = 0.0; var wLon = 0.0; var w = 0.0
        init { add(first, into = false) }

        fun add(f: Fix, into: Boolean = true) {
            if (into) fixes += f
            val weight = 1.0 / maxOf(f.accuracyM, 5.0).pow(2)
            wLat += f.lat * weight; wLon += f.lon * weight; w += weight
        }

        val lat get() = wLat / w
        val lon get() = wLon / w
        val first get() = fixes.first()
        val last get() = fixes.last()
        fun distanceTo(f: Fix) = Geo.distanceM(lat, lon, f.lat, f.lon)
    }

    /**
     * [fixes] in any order (sorted here). [now]: a fix away older than the noise window with nothing after it is a departure. [flush]: the
     * source is being switched off or paused, so the open stay ends at its last fix and nothing is kept.
     */
    fun run(fixes: List<Fix>, now: Long, flush: Boolean = false): Result {
        val out = ArrayList<DetectedStay>()
        var cur: Cluster? = null
        var away: Fix? = null // a fix away from the open stay that may still be noise
        for (f in fixes.filter { it.accuracyM.isFinite() && it.accuracyM >= 0 && it.accuracyM <= c.maxAccuracyM && Geo.valid(it.lat, it.lon) }.sortedBy { it.t }) {
            val cl = cur
            if (cl == null) { cur = Cluster(f); continue }
            if (f.t - cl.first.t > c.maxStayMs) { close(cl, null, out); cur = Cluster(f); away = null; continue }
            val d = cl.distanceTo(f)
            val inside = d <= c.radiusM
            // an inaccurate fix whose circle still reaches the stay says nothing new (an accuracy jump): it neither joins nor ends it
            val jump = !inside && f.accuracyM > c.radiusM && d - f.accuracyM <= c.radiusM
            val pending = away
            when {
                jump -> Unit
                inside && pending != null && f.t - pending.t <= c.noiseWindowMs && cl.distanceTo(pending) <= c.noiseMaxM -> { away = null; cl.add(f) } // the fix away was noise
                inside && pending != null -> { close(cl, pending, out); cur = Cluster(pending); away = null; if (cur.distanceTo(f) <= c.radiusM) cur.add(f) else { close(cur, f, out); cur = Cluster(f) } }
                inside -> cl.add(f)
                pending != null -> {
                    // two fixes away in a row: the person left at the first one
                    close(cl, pending, out)
                    val next = Cluster(pending)
                    away = null
                    if (next.distanceTo(f) <= c.radiusM) { next.add(f); cur = next } else { close(next, f, out); cur = Cluster(f) }
                }
                d <= c.noiseMaxM -> away = f
                else -> { close(cl, f, out); cur = Cluster(f) }
            }
        }
        val open = cur ?: return Result(out, emptyList())
        val pending = away
        if (flush) {
            if (pending != null) { close(open, pending, out); close(Cluster(pending), null, out) } else close(open, null, out)
            return Result(out, emptyList())
        }
        if (pending != null && now - pending.t > c.noiseWindowMs) {
            close(open, pending, out)
            return Result(out, listOf(pending))
        }
        return Result(out, open.fixes + listOfNotNull(pending))
    }

    /** Ends [cl]; [next] is the first fix of where the person went (null: the stay ends at its last fix). Keeps it if long enough. */
    private fun close(cl: Cluster, next: Fix?, out: MutableList<DetectedStay>) {
        val last = cl.last.t
        val left = if (next == null) last else {
            val travel = (Geo.distanceM(cl.lat, cl.lon, next.lat, next.lon) / c.travelSpeedMps * 1000).toLong() + c.travelSlackMs
            (next.t - travel).coerceIn(last, minOf(last + c.maxSilentExtendMs, next.t))
        }
        val arrived = cl.first.t
        val end = minOf(left, arrived + c.maxStayMs)
        if (end - arrived < c.minStayMs) return
        out += DetectedStay(cl.lat, cl.lon, cl.fixes.map { it.accuracyM }.average(), arrived, end, cl.fixes.size)
    }
}
