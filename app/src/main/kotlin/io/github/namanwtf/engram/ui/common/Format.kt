package io.github.namanwtf.engram.ui.common

import android.content.Context
import android.text.format.DateUtils
import io.github.namanwtf.engram.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Date and time text for the screens, in the phone's language and time zone. */
object Format {
    private fun zone(): ZoneId = ZoneId.systemDefault()

    fun day(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate()

    /** "Today", "Yesterday", or a long date such as "Mon, 12 Dec 2026". */
    fun dayHeading(context: Context, day: LocalDate): String {
        val today = LocalDate.now(zone())
        return when (day) {
            today -> context.getString(R.string.day_today)
            today.minusDays(1) -> context.getString(R.string.day_yesterday)
            today.plusDays(1) -> context.getString(R.string.day_tomorrow)
            else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).format(day).let { full ->
                if (day.year == today.year) DateTimeFormatter.ofPattern("EEE, d MMM", java.util.Locale.getDefault()).format(day) else full
            }
        }
    }

    fun time(ms: Long): String = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).format(Instant.ofEpochMilli(ms).atZone(zone()))

    /** "12 Dec 2026, 18:30" */
    fun dateTime(ms: Long): String = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).format(Instant.ofEpochMilli(ms).atZone(zone()))

    /** "Tomorrow, 09:00" or "Fri, 18 Dec, 09:00" for something coming up. */
    fun when_(context: Context, ms: Long): String = dayHeading(context, day(ms)) + ", " + time(ms)

    /** "2 hours ago", "3 days ago". */
    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String =
        DateUtils.getRelativeTimeSpanString(ms, now, DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString()

    fun percent(confidence: Float): String = "${(confidence * 100).toInt().coerceIn(0, 100)}%"
}
