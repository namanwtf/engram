package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * The one place a calendar event becomes a Cosmos Link signal (spec/cosmos-link-v1-memory.md section 2.4). Both the Link surface
 * (`memory.upcoming`) and the nudge worker (`agent.prepare`/`agent.act`) describe the same occurrence, so they build it the same way here:
 * the same id (via [Signals]), the same fields, the same caps. v1 serves `event` signals.
 *
 * Pure and Android-free — the item (and its stored [Extra], read by the caller) in, the signal out. A sensitive-class item is never turned
 * into a signal (2.6); the caller filters those before it gets here. What Engram sends is deliberately thin: the title, start, people names,
 * source and — the enrichment added here — the end time and all-day flag. A **place is never sent over the Link** (2.4, D142): calls and
 * places stay on the phone. Engram keeps the place only for its own on-device nudges, so it is not a field here at all.
 */
object EventSignal {
    /** Signal caps (spec 2.4). */
    const val MAX_TITLE = 120
    const val MAX_NAME = 60
    const val MAX_PEOPLE = 10

    /**
     * What the caller read from an item's source `booking` facts beyond the scalar core: when it ends, and whether it is all-day (2.4,
     * lines 136–137). These are the only enrichments Engram sends. It never carries a place or a route: those stay on the phone (D142).
     */
    data class Extra(val endAt: Long? = null, val allDay: Boolean = false)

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
    ) {
        fun json(): JsonObject = buildJsonObject {
            put("id", id); put("kind", kind); put("title", title); put("at", at)
            endAt?.let { put("endAt", it) }
            if (allDay) put("allDay", true)
            putJsonArray("people") { people.take(MAX_PEOPLE).forEach { add(buildJsonObject { put("name", it.take(MAX_NAME)) }) } }
            put("noteId", noteId); put("source", source)
        }
    }

    /**
     * Builds the `event` signal for one calendar/note item: its stable id (2.4), the person's own title, start, people names and source,
     * and — when the caller supplies [extra] read from the item's `booking` facts — the end time and all-day flag. Never a place (D142).
     */
    fun of(e: Item, extra: Extra? = null): Built {
        val at = e.dueAt ?: 0L
        val title = e.title.ifBlank { e.autoTitle }.take(MAX_TITLE)
        val source = if (e.source == CaptureSource.CALENDAR) "calendar" else "note"
        return Built(
            Signals.id(e.id, "event", Signals.dayOf(at)), "event", title, at, e.people, e.id, source,
            endAt = extra?.endAt?.takeIf { it > at },
            allDay = extra?.allDay ?: false,
        )
    }
}
