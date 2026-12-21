package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Origin
import io.github.namanwtf.engram.core.model.OriginHow
import io.github.namanwtf.engram.core.model.OriginKind
import io.github.namanwtf.engram.core.model.OriginRules

/**
 * Where each note's thing lives (schema 14, D426): one row per note at most, written at capture ([OriginRules.of]), from a screenshot's
 * read text when it is read ([fromScreen]), or afterwards for a note kept before ([backfill]); forgotten with its note, exported. Shown
 * on the Note screen only: never handed to another app or an AI (step 6 decides that). All under the store's lock.
 */
class Origins(private val store: MemoryStore) {
    private val db get() = store.db

    /** The origin of [itemId], or null (a note that lives in Engram, or one whose origin is not known). */
    fun of(itemId: String): Origin? = synchronized(store.lock) {
        db.queryOne("SELECT item_id, kind, url, app, location, label, at, how FROM origins WHERE item_id = ?", listOf(itemId)) { r ->
            val kind = OriginKind.parse(r.getString(1)) ?: return@queryOne null
            Origin(r.getString(0), kind, r.getStringOrNull(2), r.getStringOrNull(3), r.getStringOrNull(4), r.getStringOrNull(5), r.getLong(6), OriginHow.parse(r.getString(7)) ?: OriginHow.CAPTURE)
        }
    }

    /** Keeps [o] in place of any earlier origin of its note. False (nothing written) when it is not [OriginRules.valid]. */
    internal fun write(o: Origin): Boolean {
        if (!OriginRules.valid(o)) return false
        db.execute(
            "INSERT OR REPLACE INTO origins(item_id, kind, url, app, location, label, at, how) VALUES(?,?,?,?,?,?,?,?)",
            listOf(o.itemId, o.kind.wire, o.url, o.app, o.location, o.label, o.at, o.how.wire),
        )
        return true
    }

    /** At capture, inside its transaction. */
    internal fun atCapture(itemId: String, c: NewCapture) {
        OriginRules.of(itemId, c)?.let { write(it) }
    }

    /**
     * A screenshot's text was read: the address it shows, if any, becomes its way back ([OriginRules.screenAddress]), keeping the app its
     * file name gave. Only in place of an origin that has no address, or one read from the screen before; never in place of one a source
     * said. Inside the caller's transaction.
     */
    internal fun fromScreen(itemId: String) {
        val source = db.queryOne("SELECT source FROM items WHERE id = ?", listOf(itemId)) { it.getString(0) } ?: return
        if (source != CaptureSource.SCREENSHOT.wire) return
        val now = of(itemId)
        if (now != null && now.kind != OriginKind.APP && now.how != OriginHow.SCREEN && now.how != OriginHow.BACKFILL) return
        val read = db.query("SELECT text FROM recognized_text WHERE item_id = ? AND text != '' ORDER BY created_at", listOf(itemId)) { it.getString(0) }
        val url = read.firstNotNullOfOrNull { OriginRules.screenAddress(it) }
        val at = now?.at ?: db.queryOne("SELECT created_at FROM items WHERE id = ?", listOf(itemId)) { it.getLong(0) } ?: return
        if (url != null) write(Origin(itemId, OriginKind.WEB, url = url, app = now?.app, at = at, how = OriginHow.SCREEN))
        // read again, and it shows no address now: back to the app (as the capture said it) and the time
        else if (now != null && now.kind == OriginKind.WEB) write(Origin(itemId, OriginKind.APP, app = now.app, at = at, how = if (now.how == OriginHow.SCREEN) OriginHow.CAPTURE else now.how))
    }

    /**
     * Gives up to [limit] notes kept before origins existed (or restored from an older backup) the origin their own content allows, as
     * best it can (D426): a calendar event's id from its source key; the first web address in what was shared or sent; the address a
     * screenshot shows in its read text; else the app a notification came from, or none, and the time. A shared file's address was
     * never kept, so such a note gets the app and time only. Each note is one write; the app calls this after an unlock until it returns
     * 0 (and a restore of an older file runs it to the end). Returns how many were done.
     */
    fun backfill(limit: Int = BATCH): Int {
        val sources = OriginRules.sources.joinToString(",") { "'${it.wire}'" }
        val rows = synchronized(store.lock) {
            db.query(
                "SELECT id, kind, source, app, text, source_key, created_at FROM items i WHERE source IN ($sources) AND ${LocalOnly.SQL_SHAREABLE} " +
                    "AND NOT EXISTS (SELECT 1 FROM origins o WHERE o.item_id = i.id) ORDER BY created_at DESC LIMIT ?",
                listOf(limit),
            ) { Row(it.getString(0), it.getString(1), it.getString(2), it.getStringOrNull(3), it.getString(4), it.getStringOrNull(5), it.getLong(6)) }
        }
        var done = 0
        for (r in rows) synchronized(store.lock) {
            if (db.count("SELECT COUNT(*) FROM items i WHERE id = ? AND NOT EXISTS (SELECT 1 FROM origins o WHERE o.item_id = i.id)", listOf(r.id)) == 0L) return@synchronized
            // a guess that does not hold (a time of 0 from an odd old row) still ends with the app and a time, so no note is picked again
            if (write(guess(r)) || write(Origin(r.id, OriginKind.APP, at = r.at.coerceAtLeast(1), how = OriginHow.BACKFILL))) done++
        }
        return done
    }

    private class Row(val id: String, val kind: String, val source: String, val app: String?, val text: String, val sourceKey: String?, val at: Long)

    private fun guess(r: Row): Origin {
        val b = OriginHow.BACKFILL
        val app = if (r.source == CaptureSource.NOTIFICATION.wire) r.app?.takeIf { OriginRules.isAppName(it) } else null
        when (r.source) {
            CaptureSource.CALENDAR.wire -> {
                // "calendar:<calendar>:<event>:<start>" (CalendarMapping)
                val event = r.sourceKey?.split(':')?.getOrNull(2)
                if (OriginRules.isEventId(event)) return Origin(r.id, OriginKind.CALENDAR, location = event, at = r.at, how = b)
            }
            CaptureSource.SHARE.wire, CaptureSource.LINK.wire ->
                OriginRules.webAddress(r.text)?.let { return Origin(r.id, OriginKind.WEB, url = it, at = r.at, how = b) }
            CaptureSource.SCREENSHOT.wire -> {
                val read = db.query("SELECT text FROM recognized_text WHERE item_id = ? AND text != '' ORDER BY created_at", listOf(r.id)) { it.getString(0) }
                read.firstNotNullOfOrNull { OriginRules.screenAddress(it) }?.let { return Origin(r.id, OriginKind.WEB, url = it, at = r.at, how = b) }
            }
        }
        return Origin(r.id, OriginKind.APP, app = app, at = r.at, how = b)
    }

    companion object {
        /** How many notes one call of [backfill] gives an origin. */
        const val BATCH = 200
    }
}
