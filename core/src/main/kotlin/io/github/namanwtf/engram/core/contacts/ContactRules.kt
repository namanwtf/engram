package io.github.namanwtf.engram.core.contacts

import java.time.LocalDate
import java.time.YearMonth

/** A month/day (and an optional year) parsed from a contacts-app event date (D479). */
data class EventDate(val month: Int, val day: Int, val year: Int?)

/**
 * The pure rules behind the contacts reader (D479): reading a contacts-app event date, working out when a birthday or anniversary next
 * falls, and normalising a name for matching. No Android here, so it is all unit-tested. The actual reads live in the app's
 * `ContactsResolver`; this layer decides what the reads mean, so the app and the tests agree.
 */
object ContactRules {

    /**
     * A contacts-app event date as [EventDate], or null when it is not one Engram understands. The contacts app writes either
     * `yyyy-MM-dd` (a full date) or `--MM-dd` (a birthday with no year); anything else degrades to null (no reminder) rather than a
     * guessed one. Out-of-range month or day is null.
     */
    fun parseEventDate(raw: String?): EventDate? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        if (s.startsWith("--")) {
            val parts = s.removePrefix("--").split("-")
            if (parts.size != 2) return null
            return valid(parts[0].toIntOrNull(), parts[1].toIntOrNull(), null)
        }
        val parts = s.split("-")
        if (parts.size == 3) {
            val y = parts[0].toIntOrNull()?.takeIf { it in 1..9999 }
            return valid(parts[1].toIntOrNull(), parts[2].toIntOrNull(), y)
        }
        return null
    }

    private fun valid(month: Int?, day: Int?, year: Int?): EventDate? =
        if (month != null && day != null && month in 1..12 && day in 1..31) EventDate(month, day, year) else null

    /**
     * The date a month/day next falls on, on or after [today]: this year if it has not passed, otherwise next year. A day past the
     * month's length in the target year (Feb 29 in a common year) is clamped to the last day of that month, so a leap-day birthday still
     * lands once a year rather than being skipped.
     */
    fun nextOccurrence(month: Int, day: Int, today: LocalDate): LocalDate {
        fun dateIn(year: Int): LocalDate {
            val lastDay = YearMonth.of(year, month).lengthOfMonth()
            return LocalDate.of(year, month, day.coerceIn(1, lastDay))
        }
        val thisYear = dateIn(today.year)
        return if (!thisYear.isBefore(today)) thisYear else dateIn(today.year + 1)
    }

    /**
     * The events whose next occurrence falls within `[today, today + horizonDays]`, each with that occurrence's date, soonest first
     * (ties broken by name so the order is stable). An event with a month or day out of range is dropped. The window is inclusive of the
     * horizon day so a reminder set for "N days out" still appears on that day.
     */
    fun upcoming(events: List<ContactEvent>, today: LocalDate, horizonDays: Long): List<UpcomingContactEvent> {
        val end = today.plusDays(horizonDays)
        return events.mapNotNull { e ->
            if (e.month !in 1..12 || e.day !in 1..31) return@mapNotNull null
            val occ = nextOccurrence(e.month, e.day, today)
            if (occ.isAfter(end)) null else UpcomingContactEvent(e, occ.year, occ.monthValue, occ.dayOfMonth)
        }.sortedWith(compareBy({ it.occurrenceYear }, { it.occurrenceMonth }, { it.occurrenceDay }, { it.event.name.lowercase() }))
    }

    /** A name cut to a stable form for matching: trimmed, inner runs of spaces collapsed, lower-cased. */
    fun normalizeName(name: String): String = name.trim().replace(Regex("\\s+"), " ").lowercase()
}
