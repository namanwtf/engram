package io.github.namanwtf.engram.core.brief

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The person's brief settings (D160). Times are minutes after midnight, local time. Kept in plain preferences: two switches, two
 * times and the mode, nothing from the memory.
 */
data class BriefSettings(
    val morningOn: Boolean = true,
    val morningMinutes: Int = BriefSchedule.MORNING_DEFAULT,
    val nightOn: Boolean = true,
    val nightMinutes: Int = BriefSchedule.NIGHT_DEFAULT,
    val mode: BriefMode = BriefMode.LINES,
) {
    fun on(kind: BriefKind) = if (kind == BriefKind.MORNING) morningOn else nightOn
    fun minutes(kind: BriefKind) = BriefSchedule.clamp(kind, if (kind == BriefKind.MORNING) morningMinutes else nightMinutes)
    val anyOn: Boolean get() = morningOn || nightOn
}

/** One brief of one date: when it is due ([at]) and the last moment it may still be posted ([deadline], exclusive). */
data class BriefSlot(val kind: BriefKind, val date: LocalDate, val at: Long, val deadline: Long)

/**
 * When the briefs fire, as pure functions (D160): an inexact alarm in a 15-minute window; posted only between the slot's time and its
 * deadline (12:00 for the morning, 03:00 the next day for the night) and only once per date.
 */
object BriefSchedule {
    const val WINDOW_MS = 15 * 60_000L
    /** An alarm a little before its time (a clock moved by the network) still counts as on time. */
    const val EARLY_MS = 60_000L
    const val MORNING_DEFAULT = 7 * 60 + 30
    const val NIGHT_DEFAULT = 21 * 60 + 30
    val MORNING_RANGE = 4 * 60..11 * 60 + 30
    val NIGHT_RANGE = 17 * 60..23 * 60 + 45
    private val MORNING_DEADLINE: LocalTime = LocalTime.NOON
    private val NIGHT_DEADLINE: LocalTime = LocalTime.of(3, 0)

    fun range(kind: BriefKind) = if (kind == BriefKind.MORNING) MORNING_RANGE else NIGHT_RANGE

    /** A time the picker gave, moved into the allowed range. */
    fun clamp(kind: BriefKind, minutes: Int): Int = minutes.coerceIn(range(kind))

    /**
     * The slot of [kind] on [date] at [minutes]. A time the clocks skip that day (a spring-forward gap) moves to the first time that
     * exists after it; a time that happens twice (fall back) is the earlier one.
     */
    fun slot(kind: BriefKind, date: LocalDate, minutes: Int, zone: ZoneId): BriefSlot {
        val m = clamp(kind, minutes)
        val at = ZonedDateTime.of(date, LocalTime.of(m / 60, m % 60), zone).toInstant().toEpochMilli()
        val deadline = when (kind) {
            BriefKind.MORNING -> ZonedDateTime.of(date, MORNING_DEADLINE, zone)
            BriefKind.NIGHT -> ZonedDateTime.of(date.plusDays(1), NIGHT_DEADLINE, zone)
        }.toInstant().toEpochMilli()
        return BriefSlot(kind, date, at, maxOf(deadline, at + WINDOW_MS))
    }

    /**
     * The next slot to arm an alarm for: the first date whose deadline is still ahead and that has not been dealt with ([lastHandled]: posted, refused or failed).
     * Its alarm goes at its time, or now when that has passed but the deadline has not (a phone that was off at 07:30 and starts at
     * 08:00). Null when the brief is off.
     */
    fun next(kind: BriefKind, s: BriefSettings, now: Long, zone: ZoneId, lastHandled: LocalDate?): BriefSlot? {
        if (!s.on(kind)) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val last = sane(lastHandled, today)
        var d = today.minusDays(1)
        while (true) {
            val slot = slot(kind, d, s.minutes(kind), zone)
            if (slot.deadline > now && (last == null || d.isAfter(last))) return slot
            d = d.plusDays(1)
        }
    }

    /**
     * With nothing handled yet (a new memory, or one whose brief settings were cleared), a slot whose time had already passed when the
     * brief was first armed ([firstArmedAt]) is not posted late on the spot: its date, returned here, counts as handled and the next one
     * is armed. A slot that came due after that first arming is left to its alarm, however late that is, within the usual deadline.
     */
    fun passedAtFirstArm(kind: BriefKind, s: BriefSettings, now: Long, zone: ZoneId, lastHandled: LocalDate?, firstArmedAt: Long): LocalDate? {
        if (lastHandled != null) return null
        val slot = next(kind, s, now, zone, null) ?: return null
        return slot.date.takeIf { slot.at <= now && slot.at <= firstArmedAt }
    }

    /** When to ask for the alarm of [slot]: its time, or right away when that has passed. */
    fun triggerAt(slot: BriefSlot, now: Long): Long = maxOf(slot.at, now)

    /**
     * The alarm went off at [now]: the slot to post, or null to post nothing (off, too early, past its deadline, or this date already had
     * its brief). At most one of each a day, never a late one.
     */
    fun due(kind: BriefKind, s: BriefSettings, now: Long, zone: ZoneId, lastHandled: LocalDate?): BriefSlot? {
        if (!s.on(kind)) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val last = sane(lastHandled, today)
        for (d in listOf(today.minusDays(1), today)) {
            val slot = slot(kind, d, s.minutes(kind), zone)
            if (now + EARLY_MS >= slot.at && now < slot.deadline && (last == null || d.isAfter(last))) return slot
        }
        return null
    }

    /** A last date in the future (the clock was moved back by more than a day) holds nothing back. */
    private fun sane(lastHandled: LocalDate?, today: LocalDate): LocalDate? = lastHandled?.takeIf { !it.isAfter(today.plusDays(1)) }

    /** The brief the person most likely wants on screen at [now]: the morning brief until 16:00, the night review after (D164). */
    fun current(now: Long, zone: ZoneId): Pair<BriefKind, LocalDate> {
        val t = Instant.ofEpochMilli(now).atZone(zone)
        return when {
            t.hour < 3 -> BriefKind.NIGHT to t.toLocalDate().minusDays(1) // still last night's review
            t.hour < 16 -> BriefKind.MORNING to t.toLocalDate()
            else -> BriefKind.NIGHT to t.toLocalDate()
        }
    }

    /**
     * The date and moment each next brief should be composed for, from [now] (for the digest, D161): the slot [next] would arm. Off
     * briefs are left out.
     */
    fun upcoming(s: BriefSettings, now: Long, zone: ZoneId, lastHandled: (BriefKind) -> LocalDate?): Map<BriefKind, BriefSlot> =
        BriefKind.entries.mapNotNull { k -> next(k, s, now, zone, lastHandled(k))?.let { k to it } }.toMap()
}
