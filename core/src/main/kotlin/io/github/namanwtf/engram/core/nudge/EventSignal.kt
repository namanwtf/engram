package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.SensitiveClass
import io.github.namanwtf.engram.core.store.FactRules
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The one place a calendar event becomes a Cosmos Link signal (spec/cosmos-link-v1-memory.md section 2.4). Both the Link surface
 * (`memory.upcoming`) and the nudge worker (`agent.prepare`/`agent.act`) describe the same occurrence, so they build it the same way here:
 * the same id (via [Signals]), the same fields, the same caps. v1 serves `event` signals; other kinds follow as Engram grows the data
 * behind them.
 *
 * Pure and Android-free — just the item (and its stored [Extra], read by the caller from the item's `booking` facts) in, the signal out.
 * A sensitive-class item is never turned into a signal (2.6); the caller filters those before it gets here (the store's upcoming scan does,
 * and the nudge worker reminds only about events it already planned). The `place` is filtered once more here, as a last guard, so no caller
 * can send a home or street address or a coordinate over the Link (2.4, D142): the phone keeps places for its own nudges, never shares them.
 */
object EventSignal {
    /** Signal caps (spec 2.4). */
    const val MAX_TITLE = 120
    const val MAX_NAME = 60
    const val MAX_PEOPLE = 10
    /** A place is a short city/venue/station (2.4). */
    const val MAX_PLACE = 120
    /** Each `details` string (2.4: "each ≤ 60"). */
    const val MAX_DETAIL = 60

    /** The travel `details` of an event (2.4), only the fields Engram actually holds. [mode] is one of flight|train|bus|hotel|other. */
    data class Details(
        val mode: String,
        val number: String? = null,
        val pnr: String? = null,
        val from: String? = null,
        val to: String? = null,
    )

    /**
     * What the caller read from an item's source `booking` facts, beyond the scalar core (2.4): when it ends, whether it is all-day, where
     * it is, and, for travel, how. The caller passes the raw stored values; [of] bounds, filters and drops them, so a blank, oversized or
     * address-like value is simply not sent.
     */
    data class Extra(
        val endAt: Long? = null,
        val allDay: Boolean = false,
        val place: String? = null,
        val details: Details? = null,
    )

    /** One event as a signal: the scalar fields (for sorting and the id) plus [json], the exact 2.4 wire object. */
    class Built(
        val id: String,
        val kind: String,
        val title: String,
        val at: Long,
        val people: List<String>,
        val noteId: String,
        val source: String,
        val endAt: Long? = null,
        val allDay: Boolean = false,
        val place: String? = null,
        val details: Details? = null,
    ) {
        fun json(): JsonObject = buildJsonObject {
            put("id", id); put("kind", kind); put("title", title); put("at", at)
            endAt?.let { put("endAt", it) }
            if (allDay) put("allDay", true)
            putJsonArray("people") { people.take(MAX_PEOPLE).forEach { add(buildJsonObject { put("name", it.take(MAX_NAME)) }) } }
            place?.let { put("place", it) }
            details?.let { d ->
                putJsonObject("details") {
                    put("mode", d.mode)
                    d.number?.let { put("number", it) }
                    d.pnr?.let { put("pnr", it) }
                    d.from?.let { put("from", it) }
                    d.to?.let { put("to", it) }
                }
            }
            put("noteId", noteId); put("source", source)
        }
    }

    /**
     * Builds the `event` signal for one calendar/note item: its stable id (2.4), the person's own title, start, people names and source,
     * and — when the caller supplies [extra] read from the item's `booking` facts — the end, all-day flag, a filtered place and travel details.
     */
    fun of(e: Item, extra: Extra? = null): Built {
        val at = e.dueAt ?: 0L
        val title = e.title.ifBlank { e.autoTitle }.take(MAX_TITLE)
        val source = if (e.source == CaptureSource.CALENDAR) "calendar" else "note"
        return Built(
            Signals.id(e.id, "event", Signals.dayOf(at)), "event", title, at, e.people, e.id, source,
            endAt = extra?.endAt?.takeIf { it > at },
            allDay = extra?.allDay ?: false,
            place = extra?.place?.let(::safePlace),
            details = extra?.details?.let(::safeDetails),
        )
    }

    /** A place is a city, venue or station only (2.4): a home or street address, a pincode, or a coordinate is dropped, never sent (D142). */
    private fun safePlace(raw: String): String? {
        val p = raw.trim().take(MAX_PLACE)
        if (p.isEmpty()) return null
        if (FactRules.sensitiveClass(p) == SensitiveClass.LOCATION) return null
        if (COORDINATES.containsMatchIn(p)) return null
        return p
    }

    /** A decimal "lat, long" pair (what a maps pin pastes as): never a place (2.4). */
    private val COORDINATES = Regex("""-?\d{1,3}\.\d{3,}\s*[,;]\s*-?\d{1,3}\.\d{3,}""")

    /** Travel details only (2.4 mode): a plain calendar event (`event`/`appointment`) carries none, so it is dropped. */
    private fun safeDetails(d: Details): Details? {
        val mode = when (d.mode.trim().lowercase()) {
            "flight" -> "flight"
            "train" -> "train"
            "bus" -> "bus"
            "hotel" -> "hotel"
            "cab" -> "other"
            else -> return null
        }
        fun f(s: String?) = s?.trim()?.take(MAX_DETAIL)?.ifEmpty { null }
        return Details(mode, number = f(d.number), pnr = f(d.pnr), from = f(d.from), to = f(d.to))
    }
}
