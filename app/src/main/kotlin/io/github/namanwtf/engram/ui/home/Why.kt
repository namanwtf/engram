package io.github.namanwtf.engram.ui.home

import android.content.res.Resources
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.matters.Reason
import io.github.namanwtf.engram.core.matters.ReasonKind
import io.github.namanwtf.engram.core.matters.Score
import io.github.namanwtf.engram.ui.common.Format
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Why a thing is on For you, in plain words (D170): its strongest reasons, at most [max] of them, on one line; null when it has none. */
object Why {
    fun line(resources: Resources, score: Score?, max: Int = 2): String? {
        val parts = score?.reasons.orEmpty().take(max).map { text(resources, it) }
        if (parts.isEmpty()) return null
        return parts.reduce { a, b -> resources.getString(R.string.why_join, a, b) }
    }

    fun text(resources: Resources, r: Reason): String = when (r.kind) {
        ReasonKind.FROM_PERSON -> resources.getString(R.string.why_from_person, r.subject.orEmpty())
        ReasonKind.ABOUT_PERSON -> resources.getString(R.string.why_about_person, r.subject.orEmpty())
        ReasonKind.GOAL -> resources.getString(R.string.why_goal, r.subject.orEmpty())
        ReasonKind.REPLY_OWED -> resources.getString(R.string.why_reply_owed, day(resources, r.at))
        ReasonKind.PROMISED -> resources.getString(R.string.why_promised, on(resources, r.at))
        ReasonKind.THEY_PROMISED -> r.subject?.let { resources.getString(R.string.why_they_promised, it, on(resources, r.at)) }
            ?: resources.getString(R.string.why_someone_promised, on(resources, r.at))
        ReasonKind.OVERDUE -> resources.getString(R.string.why_overdue, day(resources, r.at))
        ReasonKind.DUE -> resources.getString(R.string.why_due, day(resources, r.at))
        ReasonKind.COMING_UP -> resources.getString(R.string.why_coming_up, day(resources, r.at))
        ReasonKind.NEW_TODAY -> resources.getString(R.string.why_new_today)
        ReasonKind.MORE_LIKE_THIS -> resources.getString(R.string.why_more_like_this)
        ReasonKind.SHOWN_LESS -> resources.getString(R.string.why_shown_less)
    }

    /** "today", "yesterday", "tomorrow", a weekday within six days, else "12 Dec". */
    fun day(resources: Resources, at: Long?): String {
        if (at == null) return ""
        val today = LocalDate.now(Format.clock)
        val day = Instant.ofEpochMilli(at).atZone(Format.clock.zone).toLocalDate()
        val d = ChronoUnit.DAYS.between(today, day)
        return when {
            d == 0L -> resources.getString(R.string.why_today)
            d == -1L -> resources.getString(R.string.why_yesterday)
            d == 1L -> resources.getString(R.string.why_tomorrow)
            d in -6..6 -> DateTimeFormatter.ofPattern("EEEE", Locale.getDefault()).format(day)
            else -> DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()).format(day)
        }
    }

    /** "today", "yesterday", or "on Tuesday". */
    private fun on(resources: Resources, at: Long?): String {
        val d = day(resources, at)
        val today = LocalDate.now(Format.clock)
        val near = at != null && ChronoUnit.DAYS.between(today, Instant.ofEpochMilli(at).atZone(Format.clock.zone).toLocalDate()) in -1..0
        return if (near) d else resources.getString(R.string.why_on, d)
    }
}
