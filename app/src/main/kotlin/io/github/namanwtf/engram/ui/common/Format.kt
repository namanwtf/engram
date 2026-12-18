package io.github.namanwtf.engram.ui.common

import android.content.res.Resources
import android.text.format.DateUtils
import io.github.namanwtf.engram.R
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Date and time text for the screens, in the phone's language and time zone. */
object Format {
    /** The phone's clock and time zone. The screenshot tests set a fixed one, so "Today" and the dates in the pictures never move. */
    @Volatile var clock: Clock = Clock.systemDefaultZone()

    private fun zone(): ZoneId = clock.zone

    fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate()

    /** "Today", "Yesterday", or a long date such as "Mon, 12 Dec 2026". */
    fun dayHeading(resources: Resources, day: LocalDate): String {
        val today = LocalDate.now(clock)
        return when (day) {
            today -> resources.getString(R.string.day_today)
            today.minusDays(1) -> resources.getString(R.string.day_yesterday)
            today.plusDays(1) -> resources.getString(R.string.day_tomorrow)
            else -> if (day.year == today.year) DateTimeFormatter.ofPattern("EEE, d MMM", java.util.Locale.getDefault()).format(day)
            else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(day)
        }
    }

    fun time(ms: Long): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(Instant.ofEpochMilli(ms).atZone(zone()))

    /** "12 Dec 2026, 18:30" */
    fun dateTime(ms: Long): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(ms).atZone(zone()))

    /** "Tomorrow, 09:00" or "Fri, 18 Dec, 09:00" for something coming up. */
    fun when_(resources: Resources, ms: Long): String = dayHeading(resources, day(ms)) + ", " + time(ms)

    /** "12 Dec 2026" */
    fun date(ms: Long): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(Instant.ofEpochMilli(ms).atZone(zone()))

    /** When a to-do is due, as on Home: "Fri, 18 Dec, 09:00", or "Fri, 18 Dec" for a due that names a day only (D315), never "00:00". */
    fun due(resources: Resources, ms: Long, dayOnly: Boolean): String = if (dayOnly) dayHeading(resources, day(ms)) else when_(resources, ms)

    /**
     * When a to-do is due, in full: "12 Dec 2026, 18:30", or "12 Dec 2026" for a due that names a day only (D315), in the phone's
     * language as [dayHeading] is.
     */
    fun dueFull(ms: Long, dayOnly: Boolean): String {
        val day = DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.getDefault()).format(Instant.ofEpochMilli(ms).atZone(zone()))
        return if (dayOnly) day else day + ", " + time(ms)
    }

    /** "2 hours ago", "3 days ago". */
    fun ago(ms: Long, now: Long = clock.millis()): String =
        DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

    fun percent(confidence: Float): String = "${(confidence * 100).toInt().coerceIn(0, 100)}%"
}

/** The letter shown for a name: its first character as a whole (a code point, so a letter outside the basic plane or an emoji is not cut in half). */
fun initialOf(name: String): String {
    val t = name.trim()
    if (t.isEmpty()) return "?"
    val first = String(Character.toChars(t.codePointAt(0)))
    return first.uppercase()
}

/** Which unit a size is shown in. */
enum class SizeUnit { BYTES, KB, MB }

fun sizeUnit(bytes: Long): SizeUnit = when {
    bytes >= 1_048_576 -> SizeUnit.MB
    bytes >= 1024 -> SizeUnit.KB
    else -> SizeUnit.BYTES
}
