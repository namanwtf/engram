package io.github.namanwtf.engram.ui.memory

import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.DateAttrs
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.link.LinkDisplay
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.OriginRules
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.common.firstLink
import io.github.namanwtf.engram.ui.state.ItemDetail

/** What a row of a note's facts is about (D428). Its key, in words, is the screen's; the order is [NoteFacts]'. */
enum class FactKey {
    BOOKING, WHEN, DUE, WHO, WHERE, SITE, AMOUNT, ORG, TOPIC, TODO, FROM, SAVED,
    /** A call's (D431): which way it went, its number, how long it was. */
    WHICH_WAY, NUMBER, HOW_LONG,
    /** A stay's (D431): the place, how many stays were kept there, how close the fixes were. */
    PLACE, VISITS, ACCURACY,
}

/** One value of a fact, as stored: the screen puts it in words. */
sealed interface FactValue {
    /** Words found in the note, or a name it is linked to, as kept. */
    data class Words(val text: String) : FactValue
    /** A time; [dayOnly]: a day with no time said ("Friday"). */
    data class Moment(val ms: Long, val dayOnly: Boolean = false) : FactValue
    /** How it came in, and from which app when Engram knows its name. */
    data class Source(val source: CaptureSource, val app: String?) : FactValue
    /** How many (open to-dos). */
    data class Count(val n: Int) : FactValue
    /** Who a call was with: its name, else its number, else what the network said (D431). */
    data class Caller(val call: CallDetails) : FactValue
    /** Which way a call went. */
    data class CallKind(val type: CallType) : FactValue
    /** How long, in seconds. */
    data class Duration(val seconds: Long) : FactValue
    /** From a time to a time (a stay). */
    data class Span(val from: Long, val to: Long) : FactValue
    /** Where a stay was: its place's name, else the closest named place and how far, else not named. */
    data class StayPlace(val stay: StayDetails) : FactValue
    /** How many stays were kept at the place, this one included. */
    data class Visits(val n: Int) : FactValue
    /** Within about this many metres. */
    data class Distance(val m: Double) : FactValue
}

/**
 * One row: [key], its [values] (at most a few), and how many more there are ([more]). [kind]: for a booking, its type (flight, train,
 * hotel...), which names the row.
 */
data class NoteFact(val key: FactKey, val values: List<FactValue>, val more: Int = 0, val kind: String? = null, val alert: Boolean = false)

/**
 * A note's facts, the scannable top of the Note screen (D428): who, when, where, amounts, a booking, its topic, where it came from and
 * when it was kept, as rows of a table, from what Engram already holds for the note (its fields, what was found in it, what it is
 * linked to, its way back). Nothing is invented and nothing is written: a fact the person removed ([UserState.REJECTED]) never shows,
 * a topic is only a project it is linked to, and a sensitive note shows only how it came in and when ([FactKey.FROM], [FactKey.SAVED]).
 * The note's type picks what comes first. A call or a stay (D431) has its own rows instead, from what was kept of it: who, which way
 * (a missed call marked), when and how long; or the place, when, how long, how many stays were kept there (not for a sensitive
 * stay: it says nothing of other notes) and how close the fixes were.
 */
object NoteFacts {
    /** At most this many values in one row; the rest is a count. */
    const val MAX_VALUES = 3

    fun of(d: ItemDetail): List<NoteFact> {
        val item = d.item
        if (LocalOnly.isLocalOnly(item)) return local(d)
        val base = listOf(
            NoteFact(FactKey.FROM, listOf(FactValue.Source(item.source, d.originApp?.trim()?.takeIf { it.isNotEmpty() }))),
            NoteFact(FactKey.SAVED, listOf(FactValue.Moment(item.createdAt))),
        )
        if (item.sensitivity == Sensitivity.SENSITIVE) return base
        val found = d.extractions.filter { it.userState != UserState.REJECTED }
        val links = d.links.filter { it.link.userState != UserState.REJECTED && !it.targetName.isNullOrBlank() }
        fun names(type: EntityType, kind: String, vararg first: String?): List<String> =
            (first.toList() + links.filter { it.targetType == type }.map { it.targetName } + found.filter { it.kind == kind }.map { it.value })
                .mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
                .distinctBy { it.lowercase() }
        fun words(key: FactKey, all: List<String>, kind: String? = null): NoteFact? =
            if (all.isEmpty()) null else NoteFact(key, all.take(MAX_VALUES).map { FactValue.Words(it) }, (all.size - MAX_VALUES).coerceAtLeast(0), kind)

        val rows = HashMap<FactKey, NoteFact>()
        fun put(f: NoteFact?) { if (f != null) rows[f.key] = f }

        found.firstOrNull { it.kind == "booking" }?.let { b ->
            val ref = b.attrs[BookingAttrs.REF]?.trim()?.takeIf { it.isNotEmpty() }
            put(NoteFact(FactKey.BOOKING, listOf(FactValue.Words(ref ?: b.value.trim())), kind = b.attrs[BookingAttrs.TYPE]))
        }
        val dates = found.filter { it.kind == "date" && it.epochMs != null }
            .map { FactValue.Moment(it.epochMs!!, dayOnly = it.attrs[DateAttrs.PRECISION] == "day") }
            .distinctBy { it.ms }.sortedBy { it.ms }
        if (dates.isNotEmpty()) put(NoteFact(FactKey.WHEN, dates.take(MAX_VALUES - 1), (dates.size - (MAX_VALUES - 1)).coerceAtLeast(0)))
        item.dueAt?.let { put(NoteFact(FactKey.DUE, listOf(FactValue.Moment(it)))) }
        // who wrote it, when someone else did, first
        val sender = item.sender?.takeIf { item.direction == Direction.INCOMING }
        put(words(FactKey.WHO, names(EntityType.PERSON, "person", sender)))
        put(words(FactKey.WHERE, names(EntityType.PLACE, "place")))
        site(d)?.let { put(NoteFact(FactKey.SITE, listOf(FactValue.Words(it)))) }
        put(words(FactKey.AMOUNT, found.filter { it.kind == "amount" }.map { it.value.trim() }.filter { it.isNotEmpty() }.distinct()))
        put(words(FactKey.ORG, names(EntityType.ORG, "org")))
        put(words(FactKey.TOPIC, links.filter { it.targetType == EntityType.PROJECT }.mapNotNull { it.targetName?.trim() }.distinctBy { it.lowercase() }))
        val open = d.commitments.count { it.state == "open" && it.userState != UserState.REJECTED }
        if (open > 0) put(NoteFact(FactKey.TODO, listOf(FactValue.Count(open))))

        val ordered = order(item.type).mapNotNull { rows[it] }
        // the table stays short: the rows that say most first, and where it came from and when it was kept always
        val extra = ordered.filter { it.key != FactKey.FROM && it.key != FactKey.SAVED }.take(MAX_ROWS - base.size)
        return order(item.type).mapNotNull { k -> extra.firstOrNull { it.key == k } ?: base.firstOrNull { it.key == k } }
    }

    /** A call's or a stay's rows (D431); none for one without what was kept of it. */
    private fun local(d: ItemDetail): List<NoteFact> {
        val item = d.item
        item.call?.let { c ->
            return listOfNotNull(
                NoteFact(FactKey.WHO, listOf(FactValue.Caller(c))),
                NoteFact(FactKey.WHICH_WAY, listOf(FactValue.CallKind(c.type)), alert = c.type.missed),
                NoteFact(FactKey.WHEN, listOf(FactValue.Moment(c.startedAt))),
                if (c.type.missed) null else NoteFact(FactKey.HOW_LONG, listOf(FactValue.Duration(c.durationS))),
                if (c.name != null && c.number.isNotBlank()) NoteFact(FactKey.NUMBER, listOf(FactValue.Words(c.number))) else null,
            )
        }
        item.stay?.let { st ->
            val visits = d.visits?.takeIf { it > 0 && st.placeName != null && item.sensitivity != Sensitivity.SENSITIVE }
            return listOfNotNull(
                NoteFact(FactKey.PLACE, listOf(FactValue.StayPlace(st))),
                NoteFact(FactKey.WHEN, listOf(FactValue.Span(st.arrivedAt, st.leftAt))),
                NoteFact(FactKey.HOW_LONG, listOf(FactValue.Duration(st.durationMs / 1000))),
                visits?.let { NoteFact(FactKey.VISITS, listOf(FactValue.Visits(it))) },
                NoteFact(FactKey.ACCURACY, listOf(FactValue.Distance(st.accuracyM))),
            )
        }
        return emptyList()
    }

    /** True when [facts] say more than how the note came in and when: only then is the table shown (else the two are a line of pills). */
    fun worthATable(facts: List<NoteFact>): Boolean = facts.any { it.key != FactKey.FROM && it.key != FactKey.SAVED }

    /** At most this many rows. */
    const val MAX_ROWS = 6

    /**
     * The order of the rows for a note of [type]: what that kind of note is about comes first (a message: who; an event: when; a link:
     * the site), then the rest in one order, ending with where it came from and when it was kept. A screenshot or a photo starts with
     * where it came from: the app it was taken in is what it is about.
     */
    fun order(type: NoteType): List<FactKey> {
        val lead = when (type) {
            NoteType.MESSAGE -> listOf(FactKey.WHO)
            NoteType.EVENT -> listOf(FactKey.WHEN, FactKey.WHERE)
            NoteType.LINK -> listOf(FactKey.SITE)
            NoteType.SCREENSHOT, NoteType.PHOTO, NoteType.VIDEO -> listOf(FactKey.FROM, FactKey.SAVED)
            NoteType.DOCUMENT -> listOf(FactKey.AMOUNT, FactKey.WHEN)
            else -> emptyList()
        }
        return lead + DEFAULT.filter { it !in lead }
    }

    private val DEFAULT = listOf(
        FactKey.BOOKING, FactKey.WHEN, FactKey.DUE, FactKey.WHO, FactKey.WHERE, FactKey.SITE, FactKey.AMOUNT, FactKey.ORG, FactKey.TOPIC,
        FactKey.TODO, FactKey.FROM, FactKey.SAVED,
        // a call's and a stay's own (D431): never with the others, in the order [local] gives them
        FactKey.WHICH_WAY, FactKey.NUMBER, FactKey.HOW_LONG, FactKey.PLACE, FactKey.VISITS, FactKey.ACCURACY,
    )

    private val AMOUNT = Regex("""([A-Z]{3}) ([0-9]+(?:\.[0-9]{1,2})?)""")

    /**
     * An amount as the rules keep it ("INR 1200.50") in the phone's way of writing money ("₹1,200.50"; a whole amount without its
     * paise: "₹32,000"). Anything else is shown as kept.
     */
    fun amountText(value: String, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val m = AMOUNT.matchEntire(value.trim()) ?: return value.trim()
        val currency = runCatching { java.util.Currency.getInstance(m.groupValues[1]) }.getOrNull() ?: return value.trim()
        val n = m.groupValues[2].toBigDecimal()
        val f = java.text.NumberFormat.getCurrencyInstance(locale).apply {
            this.currency = currency
            val whole = n.stripTrailingZeros().scale() <= 0
            minimumFractionDigits = if (whole) 0 else 2
            maximumFractionDigits = if (whole) 0 else 2
        }
        return f.format(n)
    }

    /** The site a link note is from: its way back's web address, else the first address in it; only for a link or a web way back. */
    private fun site(d: ItemDetail): String? {
        val o = d.origin
        val url = when {
            o?.kind == OriginKind.WEB -> o.url
            d.item.type == NoteType.LINK -> d.item.firstLink()
            else -> null
        } ?: return null
        return hostOf(url)
    }

    /** The host of a web address to show ("zomato.com"), without "www."; null for an address that is not one Engram opens (D426). */
    fun hostOf(url: String?): String? {
        if (!OriginRules.isWeb(url)) return null
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: return null
        return LinkDisplay.safeLabel(host, fallback = host, maxChars = 60)
    }
}
