package io.github.namanwtf.engram.core.day

import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.StayDetails
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One local day: from its first instant to the first instant of the next, in [zone]. Across a change of clock time a day is 23 or 25
 * hours long; a day whose midnight does not exist starts at the first time that does.
 */
data class DayWindow(val date: LocalDate, val zone: ZoneId) {
    val from: Long = date.atStartOfDay(zone).toInstant().toEpochMilli()
    /** Exclusive. */
    val to: Long = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()

    operator fun contains(t: Long): Boolean = t >= from && t < to

    companion object {
        fun of(t: Long, zone: ZoneId): DayWindow = DayWindow(Instant.ofEpochMilli(t).atZone(zone).toLocalDate(), zone)
    }
}

/** Someone in a day: from what was kept that day (people found in it, a meeting's attendees, the name on a call). */
data class DayPerson(
    /** The name, normalised ([io.github.namanwtf.engram.core.search.Text.normName]): what filters the day to this person. */
    val key: String,
    val name: String,
    /** The person in the people graph, when there is one (a name only on a call has none, D142). */
    val entityId: String?,
    /** How many entries of the day involve them. */
    val count: Int,
)

/** One line of the day's timeline, in time order ([start]); [key] is stable while the day does not change. */
sealed interface DayEntry {
    val start: Long
    val key: String
    /** The [DayPerson.key]s this entry involves. */
    val people: Set<String>

    /** A stay at a place (D141), cut to the day: "Home 00:00-09:10". [startsBefore]/[endsAfter]: it began the day before or goes on after. */
    data class Stay(
        val itemId: String, override val start: Long, val end: Long, val stay: StayDetails, val startsBefore: Boolean, val endsAfter: Boolean,
    ) : DayEntry {
        override val key get() = "s:$itemId"
        override val people: Set<String> get() = emptySet()
    }

    /** Time between stays: [moving] when it is short and lies between two stays, otherwise not known. Never a track. */
    data class Gap(override val start: Long, val end: Long, val moving: Boolean) : DayEntry {
        override val key get() = "g:$start"
        override val people: Set<String> get() = emptySet()
    }

    /**
     * A calendar event: a meeting, with its attendees as people. [allDay] events come first. [startsBefore]: it began on an earlier
     * day (said, as for a stay).
     */
    data class Meeting(
        val item: Item, override val start: Long, val end: Long, val allDay: Boolean, val location: String, val attendees: List<String>,
        override val people: Set<String>, val startsBefore: Boolean = false,
    ) : DayEntry {
        override val key get() = "m:${item.id}"
    }

    /** A call (D140): "Call with Asha, 4 min"; [CallDetails.missed] is shown as missed. */
    data class Call(val itemId: String, override val start: Long, val call: CallDetails, override val people: Set<String>) : DayEntry {
        override val key get() = "c:$itemId"
    }

    /** The notifications of one app in one hour: "WhatsApp: 12 messages, 3 people", opened to [items]. */
    data class Notifications(
        val app: String, val hour: Long, override val start: Long, val items: List<Item>, val senders: List<String>, override val people: Set<String>,
    ) : DayEntry {
        override val key get() = "n:$app:$hour"
        val count: Int get() = items.size
    }

    /** Anything else kept that day: a screenshot, a picture, a note, a voice note, something shared or saved. */
    data class Capture(val item: Item, override val people: Set<String>) : DayEntry {
        override val start: Long get() = item.createdAt
        override val key get() = "i:${item.id}"
    }

    /** A promise made that day ([made]) or due that day ([due]); [toName] is who it was made to, when known. */
    data class Promise(
        val commitment: Commitment, override val start: Long, val made: Boolean, val due: Boolean, val toName: String?, override val people: Set<String>,
    ) : DayEntry {
        override val key get() = "p:${commitment.id}"
        val mine: Boolean get() = commitment.direction == "mine"
    }

    /** A "Remind me" the person set (D104) that falls on this day. */
    data class Reminder(val item: Item, override val start: Long, override val people: Set<String>) : DayEntry {
        override val key get() = "r:${item.id}"
    }

    /** Something kept on another day that is due on this one (its due time, not a calendar event). */
    data class Due(val item: Item, override val start: Long, override val people: Set<String>) : DayEntry {
        override val key get() = "d:${item.id}"
    }
}

/**
 * What the header sentence says, as facts; [DayPhrases] turns them into words ("At Home and Work. Met Asha and Ravi. 3 calls.
 * 2 promises."), so another language has its own phrases.
 */
data class DaySummary(
    /** Named places of the day, longest first, at most [MAX_PLACES]. */
    val places: List<String>,
    /** Further named places beyond [places], and places with no name (counted once per spot). */
    val otherPlaces: Int,
    /** People met: a meeting's attendees and the people on answered calls, first seen first, at most [MAX_MET]. */
    val met: List<String>,
    val metMore: Int,
    val calls: Int,
    val missedCalls: Int,
    val promises: Int,
    /** Things kept that day (captures and notifications), said only when nothing else is. */
    val kept: Int,
) {
    val isEmpty: Boolean get() = places.isEmpty() && otherPlaces == 0 && met.isEmpty() && calls == 0 && promises == 0 && kept == 0

    fun sentence(p: DayPhrases = DayPhrases.English): String {
        if (isEmpty) return p.nothing()
        val parts = ArrayList<String>()
        if (places.isNotEmpty() || otherPlaces > 0) parts += p.places(places, otherPlaces)
        if (met.isNotEmpty()) parts += p.met(met, metMore)
        if (calls > 0) parts += p.calls(calls, missedCalls)
        if (promises > 0) parts += p.promises(promises)
        if (parts.isEmpty()) parts += p.kept(kept)
        return parts.joinToString(" ")
    }

    companion object {
        const val MAX_PLACES = 3
        const val MAX_MET = 3
    }
}

/** A day, assembled ([DayAssembler]): the timeline, the notes written about it, its people and the header sentence. */
data class Day(
    val window: DayWindow,
    /** The timeline, in time order; filtered to [person] when one is set. */
    val entries: List<DayEntry>,
    /** Notes typed on the Day page about this day (D152), oldest first. */
    val notes: List<Item>,
    /** Everyone in the day, most entries first (the chips). Not filtered. */
    val people: List<DayPerson>,
    /** Of the whole day, not filtered. */
    val summary: DaySummary,
    /** The [DayPerson.key] the timeline is filtered to, or null. */
    val person: String? = null,
) {
    val isEmpty: Boolean get() = entries.isEmpty() && notes.isEmpty()
}
