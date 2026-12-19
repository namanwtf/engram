package io.github.namanwtf.engram.brief

import android.content.res.Resources
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.day.DayPhrases

/**
 * The night review's "your day in one line" from the app's strings, so it follows the phone's language. It was the Day page's header
 * sentence; the page is gone (D340) and the brief keeps the sentence.
 */
internal class ResourcePhrases(private val r: Resources) : DayPhrases {
    private fun list(xs: List<String>): String = when (xs.size) {
        0 -> ""
        1 -> xs[0]
        else -> r.getString(R.string.daypage_list_and, xs.dropLast(1).joinToString(r.getString(R.string.daypage_list_comma)), xs.last())
    }

    override fun places(named: List<String>, others: Int): String =
        if (named.isEmpty()) r.getQuantityString(R.plurals.daypage_places_count, others, others)
        else r.getString(R.string.daypage_at, list(if (others > 0) named + r.getQuantityString(R.plurals.daypage_other_places, others, others) else named))

    override fun met(names: List<String>, more: Int): String =
        r.getString(R.string.daypage_met, list(if (more > 0) names + r.getQuantityString(R.plurals.daypage_others, more, more) else names))

    override fun calls(n: Int, missed: Int): String =
        if (missed > 0) r.getQuantityString(R.plurals.daypage_calls_missed, n, n, missed) else r.getQuantityString(R.plurals.daypage_calls, n, n)

    override fun promises(n: Int): String = r.getQuantityString(R.plurals.daypage_promises, n, n)

    override fun kept(n: Int): String = r.getQuantityString(R.plurals.daypage_kept, n, n)

    override fun nothing(): String = r.getString(R.string.daypage_nothing)
}
