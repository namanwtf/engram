package io.github.namanwtf.engram.core.extract

import java.time.ZoneOffset
import java.util.Locale

/**
 * Fixed UTC offsets for the time zone abbreviations that follow a clock time ("5pm PST", "15:00 UTC+5:30"). An
 * abbreviation is a fixed offset, so the result does not depend on the time zone database or on daylight saving rules.
 * [ambiguous] marks abbreviations that name different zones in different countries (CST, BST, IST).
 */
internal object Zones {
    class Zone(val offset: ZoneOffset, val ambiguous: Boolean)

    private fun h(hours: Int, minutes: Int = 0): ZoneOffset = ZoneOffset.ofHoursMinutes(hours, if (hours < 0) -minutes else minutes)

    private val ABBREVIATIONS: Map<String, Zone> = mapOf(
        "utc" to Zone(ZoneOffset.UTC, false), "gmt" to Zone(ZoneOffset.UTC, false),
        "pst" to Zone(h(-8), false), "pdt" to Zone(h(-7), false),
        "mst" to Zone(h(-7), false), "mdt" to Zone(h(-6), false),
        "cst" to Zone(h(-6), true), "cdt" to Zone(h(-5), false),
        "est" to Zone(h(-5), false), "edt" to Zone(h(-4), false),
        "bst" to Zone(h(1), true), "cet" to Zone(h(1), false), "cest" to Zone(h(2), false),
        "eet" to Zone(h(2), false), "eest" to Zone(h(3), false), "msk" to Zone(h(3), false),
        "ist" to Zone(h(5, 30), true), "pkt" to Zone(h(5), false),
        "sgt" to Zone(h(8), false), "hkt" to Zone(h(8), false), "wib" to Zone(h(7), false),
        "jst" to Zone(h(9), false), "kst" to Zone(h(9), false),
        "aest" to Zone(h(10), false), "aedt" to Zone(h(11), false),
        "nzst" to Zone(h(12), false), "nzdt" to Zone(h(13), false), "sast" to Zone(h(2), false),
    )

    /** "PST", "utc", "GMT+5:30", "UTC-08", "UTC+0530"; null when [text] is none of those. */
    fun parse(text: String): Zone? {
        val t = text.trim().lowercase(Locale.ROOT)
        ABBREVIATIONS[t]?.let { return it }
        if (!(t.startsWith("utc") || t.startsWith("gmt"))) return null
        val rest = t.substring(3).trim().replace('−', '-')
        if (rest.isEmpty()) return Zone(ZoneOffset.UTC, false)
        val sign = if (rest[0] == '-') -1 else if (rest[0] == '+') 1 else return null
        val digits = rest.substring(1).replace(":", "")
        if (digits.isEmpty() || !digits.all { it in '0'..'9' } || digits.length > 4) return null
        val hh: Int
        val mm: Int
        if (digits.length <= 2) { hh = digits.toInt(); mm = 0 } else { hh = digits.substring(0, digits.length - 2).toInt(); mm = digits.takeLast(2).toInt() }
        if (hh > 14 || mm > 59) return null
        return Zone(ZoneOffset.ofHoursMinutes(sign * hh, sign * mm), false)
    }
}
