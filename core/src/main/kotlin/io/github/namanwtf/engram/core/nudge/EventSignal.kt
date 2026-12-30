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
 * the same id (via [Signals]), the same fields, the same caps. v1 serves `event` signals; other kinds follow as Engram grows the data
 * behind them.
 *
 * Pure and Android-free — just the item in, the signal out. A sensitive-class item is never turned into a signal (2.6); the caller filters
 * those before it gets here (the store's upcoming scan does, and the nudge worker reminds only about events it already planned).
 */
object EventSignal {
    /** Signal caps (spec 2.4). */
    const val MAX_TITLE = 120
    const val MAX_NAME = 60
    const val MAX_PEOPLE = 10

    /** One event as a signal: the scalar fields (for sorting and the id) plus [json], the exact 2.4 wire object. */
    class Built(
        val id: String,
        val kind: String,
        val title: String,
        val at: Long,
        val people: List<String>,
        val noteId: String,
        val source: String,
    ) {
        fun json(): JsonObject = buildJsonObject {
            put("id", id); put("kind", kind); put("title", title); put("at", at)
            putJsonArray("people") { people.take(MAX_PEOPLE).forEach { add(buildJsonObject { put("name", it.take(MAX_NAME)) }) } }
            put("noteId", noteId); put("source", source)
        }
    }

    /** Builds the `event` signal for one calendar/note item: its stable id (2.4), the person's own title, start, people names, and source. */
    fun of(e: Item): Built {
        val at = e.dueAt ?: 0L
        val title = e.title.ifBlank { e.autoTitle }.take(MAX_TITLE)
        val source = if (e.source == CaptureSource.CALENDAR) "calendar" else "note"
        return Built(Signals.id(e.id, "event", Signals.dayOf(at)), "event", title, at, e.people, e.id, source)
    }
}
