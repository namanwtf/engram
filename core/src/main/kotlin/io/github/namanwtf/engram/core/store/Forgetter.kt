package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.ai.AiAudit
import io.github.namanwtf.engram.core.ai.AiInFlight
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.health.HealthMarks
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.extract.EventAttrs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

data class ForgetReport(val items: Int, val files: Int)

/**
 * Forget cascades through the event log, items, attachments (rows, keys and files: a screenshot's preview too), text read from pictures
 * (OCR), what was decided about a screenshot's image, Atom's digest of it, extractions, graph links, commitments, cards, embeddings, full-text rows, queued
 * jobs, transcript records, pending confirmations, then the in-memory vector index. What older versions kept about an item or a person
 * for What matters and the open loops (the feedback taps, D173; the important people, goals and labels; the marks of open loops, a
 * snooze or "still open", D186) goes the same way: their engines are gone (D421), but their rows stay until forgotten, so they are wiped
 * here in plain SQL. After the transaction the files
 * are deleted, the full-text segments are merged and the database is vacuumed so no page keeps the old text (secure_delete is on for
 * the SQLCipher handle). The audit log records that a forget happened and how much, never what.
 */
class Forgetter(private val store: MemoryStore, @Suppress("unused") private val keys: VaultKeys, private val blobs: BlobStore) {
    private val db get() = store.db

    /**
     * Told the ids of items that were just forgotten, by any path (the person, a linked app, a source that dropped them), so what the
     * app keeps outside the memory about them goes too. Called after the forget is committed, under the store's lock.
     */
    @Volatile var onForgotten: ((List<String>) -> Unit)? = null

    /**
     * Told after every forget, by any path (items, a person, a source, everything; [everything] for the last), under the store's lock:
     * what is kept outside the memory and was made from it goes at once.
     */
    @Volatile var onAnyForget: ((everything: Boolean) -> Unit)? = null

    /**
     * Told the addresses of shared files (D426) that no note points at any more, after a forget is committed, under the store's lock: the
     * app gives back the lasting read grant it may hold for each, so access to a file does not outlive its note.
     */
    @Volatile var onFilesForgotten: ((List<String>) -> Unit)? = null

    fun forgetItem(id: String): ForgetReport = forgetItems(listOf(id))

    /**
     * Forgets everything a source brought in. For a source that reads on its own (notifications, the calendar) it is also switched
     * off and its per-app or per-calendar switches are removed, so the next read does not bring it all back and the names of the apps
     * and calendars go too. The keys of items that were forgotten one by one go as well: nothing of the source is left to remember them by.
     */
    fun forgetSource(source: CaptureSource): ForgetReport = synchronized(store.lock) {
        val ids = db.query("SELECT id FROM items WHERE source = ?", listOf(source.wire)) { it.getString(0) }
        val r = forgetItems(ids, "source:${source.wire}", tombstone = false, compactNow = false)
        // before the file is compacted, so the hashes and the app or calendar names leave no page behind either
        db.transaction {
            db.execute("DELETE FROM source_tombstones WHERE source = ?", listOf(source.wire))
            HealthMarks.forget(db, source.wire) // the times the health report kept for it
            forgetGoneAppLabels() // the work and personal labels of apps nothing is kept from any more, with their names
            if (source in SWITCHED_OFF_BY_FORGET) {
                store.consents.set(source.wire, false, "switched off when everything from it was forgotten")
                db.execute("DELETE FROM capture_consents WHERE source LIKE ?", listOf(source.wire + ":%"))
            }
            // the named places go with the stays; the call log is not read again before now, so the calls do not come back (D144)
            if (source == CaptureSource.PLACES) { db.execute("DELETE FROM places"); store.local.clearDetectorState() }
            if (source == CaptureSource.CALL_LOG) store.local.restartCallCursor()
            if (ids.isEmpty()) store.audit.log("user", "forget", "source:${source.wire}", "source:${source.wire}", 0) // asked, even if nothing was there
        }
        store.local.placesChanged()
        runCatching { onAnyForget?.invoke(false) }
        compact()
        r
    }

    /**
     * How many items were kept from [from] (included) until [until] (not included), by the time each was kept (`created_at`, epoch ms):
     * the number Forget by date says before it asks (D423). Only rows are counted; nothing is opened or read.
     */
    fun countKeptBetween(from: Long, until: Long): Int = synchronized(store.lock) {
        if (until <= from) 0 else db.count("SELECT COUNT(*) FROM items WHERE created_at >= ? AND created_at < ?", listOf(from, until)).toInt()
    }

    /**
     * Forgets every item kept from [from] (included) until [until] (not included), as [countKeptBetween] counts them (D423): each goes
     * through [forgetItems], as if forgotten on its own page, so everything made from it goes too, the rows older versions kept for it
     * among them (D421), a calendar instance leaves its tombstone so the calendar does not bring it back, and the file is compacted.
     * Only ids are read to choose them. A forget that finds nothing is still written in the audit log, as for a source.
     */
    fun forgetKeptBetween(from: Long, until: Long): ForgetReport = synchronized(store.lock) {
        val ids = if (until <= from) emptyList()
        else db.query("SELECT id FROM items WHERE created_at >= ? AND created_at < ? ORDER BY created_at", listOf(from, until)) { it.getString(0) }
        if (ids.isEmpty()) {
            store.audit.log("user", "forget", DATES, DATES, 0)
            return ForgetReport(0, 0)
        }
        forgetItems(ids, DATES)
    }

    /** How many items [forgetEntity] with `withItems` forgets: the number "Forget this person" says on its switch (D341). */
    fun countItemsOf(entityId: String): Int = synchronized(store.lock) { itemsOf(entityId).size }

    /** Every item that mentions [entityId], whatever its state and whatever the user said about the link. */
    private fun itemsOf(entityId: String): List<String> =
        (db.query("SELECT DISTINCT src_id FROM links WHERE dst_type = 'entity' AND dst_id = ? AND src_type = 'item'", listOf(entityId)) { it.getString(0) } +
            db.query("SELECT DISTINCT item_id FROM commitments WHERE entity_id = ?", listOf(entityId)) { it.getString(0) }).distinct()

    /**
     * Forgets a person (or organisation, or place). Always: the entity, its aliases, links and commitments, the cards about them, the
     * extracted facts that name them and their name in the full-text index. With [withItems] the items that mention them go too.
     * Without, the items stay, and the name stays in their text (Engram will recognise it again if it re-reads them; forget the items
     * to remove the name completely).
     */
    fun forgetEntity(entityId: String, withItems: Boolean = false): ForgetReport = synchronized(store.lock) {
        val row = db.query("SELECT name, norm FROM entities WHERE id = ?", listOf(entityId)) { it.getString(0) to it.getString(1) }.firstOrNull()
            ?: return ForgetReport(0, 0)
        val names = (listOf(row.second, Text.normName(row.first)) + store.graph.aliases(entityId)).filter { it.isNotEmpty() }.toSet()
        val items = itemsOf(entityId)
        if (withItems) {
            val r = forgetItems(items, "entity")
            db.transaction {
                // their name goes from their calls too, as without the items (D142: calls are not in the graph, so found by name)
                val calls = store.local.dropCallNames(names)
                forgetPromiseMarksOf(entityId)
                if (db.count("SELECT COUNT(*) FROM entities WHERE id = ?", listOf(entityId)) > 0) dropEntity(entityId)
                forgetPersonMatters(entityId, names) // important, labelled, and every tap about them
                for (itemId in calls) store.refreshFts(itemId)
            }
            runCatching { onAnyForget?.invoke(false) }
            compact() // the names taken off calls leave no page behind
            return r
        }
        db.transaction {
            db.execute("INSERT INTO forget_lock(id) VALUES(1)")
            for (itemId in items) {
                for ((id, value) in db.query("SELECT id, value FROM extractions WHERE item_id = ? AND kind IN ('person','org','place')", listOf(itemId)) { it.getString(0) to it.getString(1) })
                    if (Text.normName(value) in names) db.execute("DELETE FROM extractions WHERE id = ?", listOf(id))
                // a calendar event names its attendees in its source facts: the name goes from there too
                for ((id, attrs) in db.query("SELECT id, attrs FROM extractions WHERE item_id = ? AND extractor = ?", listOf(itemId, MemoryStore.SOURCE_CALENDAR)) { it.getString(0) to it.getString(1) }) {
                    val obj = runCatching { Json.parseToJsonElement(attrs).jsonObject }.getOrNull() ?: continue
                    val list = obj[EventAttrs.ATTENDEES]?.jsonPrimitive?.contentOrNull ?: continue
                    val kept = list.split("; ").filter { Text.normName(it) !in names }
                    if (kept.size == list.split("; ").size) continue
                    val next = JsonObject(if (kept.isEmpty()) obj - EventAttrs.ATTENDEES else obj + (EventAttrs.ATTENDEES to JsonPrimitive(kept.joinToString("; "))))
                    db.execute("UPDATE extractions SET attrs = ? WHERE id = ?", listOf(next.toString(), id))
                }
                val sender = db.query("SELECT sender FROM items WHERE id = ?", listOf(itemId)) { it.getStringOrNull(0) }.firstOrNull()
                if (sender != null && Text.normName(sender) in names) {
                    db.execute("UPDATE items SET sender = NULL WHERE id = ?", listOf(itemId))
                    db.execute("DELETE FROM cards WHERE kind = 'reply_owed' AND item_id = ?", listOf(itemId))
                }
            }
            // a call keeps the name the phone gave it, outside the people graph (D142): found by name, it goes too, the number stays
            val calls = store.local.dropCallNames(names)
            // a snooze or "still open" on a promise to or from them goes with the promise (D186)
            forgetPromiseMarksOf(entityId)
            for (cid in db.query("SELECT id FROM commitments WHERE entity_id = ?", listOf(entityId)) { it.getString(0) }) db.execute("DELETE FROM cards WHERE dedupe_key = ?", listOf("follow_up:$cid"))
            dropEntity(entityId)
            // what Atom made of their items may name them: it goes, and is made again from the text, as the rules' titles are (D350)
            for (itemId in items) db.execute("DELETE FROM digests WHERE item_id = ?", listOf(itemId))
            // important, labelled, and every tap about them
            forgetPersonMatters(entityId, names)
            for (itemId in items + calls) store.refreshFts(itemId)
            db.execute("DELETE FROM forget_lock")
            store.audit.log("user", "forget", "entity", "entity", 1)
        }
        runCatching { onAnyForget?.invoke(false) }
        compact()
        ForgetReport(0, 0)
    }

    private fun dropEntity(entityId: String) {
        db.execute("DELETE FROM links WHERE dst_type = 'entity' AND dst_id = ?", listOf(entityId))
        db.execute("DELETE FROM commitments WHERE entity_id = ?", listOf(entityId))
        db.execute("DELETE FROM entity_aliases WHERE entity_id = ?", listOf(entityId))
        db.execute("DELETE FROM entities WHERE id = ?", listOf(entityId))
    }

    fun forgetAll(): ForgetReport = synchronized(store.lock) {
        val ids = db.query("SELECT id FROM items") { it.getString(0) }
        val r = forgetItems(ids, "all", tombstone = false)
        db.transaction {
            db.execute("INSERT INTO forget_lock(id) VALUES(1)")
            for (t in listOf("links", "commitments", "entity_aliases", "entities", "extractions", "recognized_text", "cards", "jobs", "transcripts", "pending_confirmations", "events", "source_tombstones", "calls", "stays", "places", "image_expiry", "digests", "origins", "facts", "fact_rejections")) db.execute("DELETE FROM $t")
            HealthMarks.forget(db, null)
            db.execute("DELETE FROM meta WHERE key LIKE ?", listOf("$LOOP_MARK%")) // every mark of an open loop (D186)
            // the call log is not read again before now (the forgotten calls of the last days would come back), and no stay is open
            store.local.restartCallCursor()
            store.local.clearDetectorState()
            db.execute("DELETE FROM matters") // important people, goals, labels
            db.execute("DELETE FROM feedback") // and every tap
            db.execute("DELETE FROM forget_lock")
        }
        store.local.placesChanged()
        blobs.names().forEach { runCatching { blobs.delete(it) } }
        store.vectors.clear()
        runCatching { onAnyForget?.invoke(true) }
        compact()
        r
    }

    /**
     * Forgets [ids] and everything derived from them. [actor] is who asked (the person, or a source that no longer has the item).
     * With [tombstone], an item that came with a source key (a calendar instance) leaves the hash of that key behind so its source
     * does not bring it back. With [compactNow] = false the file is not rewritten now: compaction is noted as due and done at the next
     * forget the person asks for, or at an unlock while the phone is charging (see [compactIfNeeded]). [quiet]: a note that joined its
     * screenshot (D320), not a forget: no "forget" line in the audit (the join has its own), [onAnyForget] is not told, and the
     * health report's capture times and the AI audit rows are not touched (the words are still kept).
     */
    fun forgetItems(ids: List<String>, why: String = "item", actor: String = "user", tombstone: Boolean = true, compactNow: Boolean = true, quiet: Boolean = false): ForgetReport = synchronized(store.lock) {
        if (ids.isEmpty()) return ForgetReport(0, 0)
        val files = ArrayList<String>()
        // the shared files these notes came from (D426), whose read grant goes with the last note that points at them
        val sharedFiles = ArrayList<String>()
        val released = ArrayList<String>()
        db.transaction {
            db.execute("INSERT INTO forget_lock(id) VALUES(1)")
            val captured = ArrayList<HealthMarks.Captured>()
            for (id in ids) {
                db.query("SELECT source, app, created_at FROM items WHERE id = ?", listOf(id)) { HealthMarks.Captured(it.getString(0), it.getStringOrNull(1), it.getLong(2)) }.firstOrNull()?.let(captured::add)
                if (tombstone) {
                    db.query("SELECT source, source_key FROM items WHERE id = ? AND source_key IS NOT NULL", listOf(id)) { it.getString(0) to it.getString(1) }.firstOrNull()?.let { (src, key) ->
                        db.execute("INSERT OR IGNORE INTO source_tombstones(source, key_hash, created_at) VALUES(?,?,?)", listOf(src, MemoryStore.keyHash(key), store.now()))
                    }
                }
                db.query("SELECT blob_name FROM attachments WHERE item_id = ?", listOf(id)) { it.getString(0) }.let { files.addAll(it) }
                db.execute("DELETE FROM items_fts WHERE rowid = (SELECT rid FROM items WHERE id = ?)", listOf(id))
                db.execute("DELETE FROM events WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM attachments WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM extractions WHERE item_id = ?", listOf(id))
                // links out of or owned by this note, and links other notes made TO it (D453) so no backlink is left dangling
                db.execute("DELETE FROM links WHERE item_id = ? OR (src_type = 'item' AND src_id = ?) OR (dst_type = 'item' AND dst_id = ?)", listOf(id, id, id))
                db.execute("DELETE FROM commitments WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM embeddings WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM recognized_text WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM jobs WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM transcripts WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM image_expiry WHERE item_id = ?", listOf(id)) // a screenshot's kept or removed image (D193)
                db.execute("DELETE FROM digests WHERE item_id = ?", listOf(id)) // Atom's title and summary of it (D350)
                db.query("SELECT location FROM origins WHERE item_id = ? AND kind = 'file' AND location IS NOT NULL", listOf(id)) { it.getString(0) }.let { sharedFiles.addAll(it) }
                db.execute("DELETE FROM origins WHERE item_id = ?", listOf(id)) // where it came from (D426)
                db.execute("DELETE FROM facts WHERE note_id = ?", listOf(id)) // what was learned from it (D439)
                db.execute("DELETE FROM cards WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM calls WHERE item_id = ?", listOf(id))
                db.execute("DELETE FROM stays WHERE item_id = ?", listOf(id))
                // a request names the item either alone ("forget") or as the last part of "card|action|item"
                db.execute("DELETE FROM pending_confirmations WHERE payload = ? OR payload LIKE ? ESCAPE '!'", listOf(id, "%|" + id.replace("!", "!!").replace("%", "!%").replace("_", "!_")))
                db.execute("DELETE FROM meta WHERE key LIKE ? AND value = ?", listOf(ShotNotes.WAIT_LIKE, id)) // a note waiting for its screenshot (D320)
                db.execute("DELETE FROM items WHERE id = ?", listOf(id))
            }
            // "Not important" and "More like this" taps on them, and their own work or personal marks
            for (chunk in ids.chunked(400)) {
                val marks = chunk.joinToString(",") { "?" }
                db.execute("DELETE FROM feedback WHERE item_id IN ($marks)", chunk)
                db.execute("DELETE FROM matters WHERE kind = 'label' AND target IN ($marks)", chunk.map { "item:$it" })
            }
            sharedFiles.distinct().filterTo(released) { db.count("SELECT COUNT(*) FROM origins WHERE kind = 'file' AND location = ?", listOf(it)) == 0L }
            forgetGoneAppLabels() // once, after the items went: the labels of apps nothing is kept from any more (D173)
            store.graph.collectOrphans()
            // a snooze or "still open" on a loop of these memories (D186)
            for (id in ids) db.execute("DELETE FROM meta WHERE key LIKE ? OR key LIKE ?", listOf("$LOOP_MARK%:$id", "$LOOP_MARK%:$id:%"))
            // the health report's "latest capture seen" must not keep the time of what was just forgotten, nor read the forget as a silence
            if (!quiet) HealthMarks.forgotten(db, captured, store.now())
            // AI audit rows name the items they sent; ids are ULIDs (they carry the creation time), so they go with the item
            if (!quiet) AiAudit.scrub(store.audit, ids)
            // and a request about to hand one of them to Atom does not
            AiInFlight.forgotten(ids)
            db.execute("DELETE FROM forget_lock")
            if (!quiet) store.audit.log(actor, "forget", why, why, ids.size)
        }
        ids.forEach { store.vectors.remove(it) }
        files.forEach { runCatching { blobs.delete(it) } }
        runCatching { onForgotten?.invoke(ids) }
        if (released.isNotEmpty()) runCatching { onFilesForgotten?.invoke(released) }
        if (!quiet) runCatching { onAnyForget?.invoke(false) } // a note joining its screenshot (D320) forgot nothing
        if (compactNow) compact() else db.execute("INSERT INTO meta(key, value) VALUES('compact_due', '1') ON CONFLICT(key) DO UPDATE SET value = '1'")
        ForgetReport(ids.size, files.size)
    }

    // ---- what older versions kept for What matters and the open loops (D421: no engine reads it, a forget still wipes it) -----------

    /** Once per forget, after its items are deleted: an app label is about the app; with nothing kept from it, it says which apps were used. */
    private fun forgetGoneAppLabels() {
        db.execute("DELETE FROM matters WHERE kind = 'label' AND target LIKE 'app:%' AND substr(target, 5) NOT IN (SELECT DISTINCT app FROM items WHERE app IS NOT NULL)")
    }

    /** A person forgotten: off the important list and the labels, by their id and by every name of theirs, and every tap about them. */
    private fun forgetPersonMatters(entityId: String, names: Set<String>) {
        db.execute("DELETE FROM matters WHERE kind IN ('person', 'label') AND entity_id = ?", listOf(entityId))
        for (n in names) {
            db.execute("DELETE FROM matters WHERE (kind = 'person' AND target = ?) OR (kind = 'label' AND target = ?)", listOf(n, "person:$n"))
            db.execute("DELETE FROM feedback WHERE person = ?", listOf(n))
        }
    }

    /** The marks of the promises to and from a person, which go with the promises: before the promises themselves are deleted. */
    private fun forgetPromiseMarksOf(entityId: String) {
        for ((itemId, direction, what) in db.query("SELECT item_id, direction, what FROM commitments WHERE entity_id = ?", listOf(entityId)) { Triple(it.getString(0), it.getString(1), it.getString(2)) }) {
            db.execute("DELETE FROM meta WHERE key = ?", listOf(LOOP_MARK + promiseMarkId(itemId, direction, what)))
        }
    }

    /**
     * Merges full-text segments and rewrites the file so deleted text leaves no page behind. VACUUM needs free space (about the size of
     * the database); when it cannot run, a flag is kept and [compactIfNeeded] tries again at the next unlock.
     */
    private fun compact(): Boolean {
        val ok = try {
            db.execute("INSERT INTO items_fts(items_fts) VALUES('optimize')")
            db.execute("VACUUM")
            true
        } catch (_: Exception) { false }
        if (ok) db.execute("DELETE FROM meta WHERE key IN ('needs_compact', 'compact_due')")
        else db.execute("INSERT INTO meta(key, value) VALUES('needs_compact', '1') ON CONFLICT(key) DO UPDATE SET value = '1'")
        return ok
    }

    /** True while an earlier forget could not finish compacting (the user is told on the Privacy screen). */
    fun compactionPending(): Boolean = db.count("SELECT COUNT(*) FROM meta WHERE key = 'needs_compact'") > 0

    /** True while a forget that did not compact on purpose (a calendar sync that removed events) waits for compaction. */
    fun compactionDue(): Boolean = db.count("SELECT COUNT(*) FROM meta WHERE key = 'compact_due'") > 0

    /** Compacts when an earlier forget could not; with [includeDue] also when one only put it off. */
    fun compactIfNeeded(includeDue: Boolean = false): Boolean = synchronized(store.lock) {
        if (compactionPending() || (includeDue && compactionDue())) compact() else true
    }

    companion object {
        /** Sources that read on their own: forgetting everything from one also switches it off. */
        val SWITCHED_OFF_BY_FORGET = setOf(CaptureSource.NOTIFICATION, CaptureSource.CALENDAR, CaptureSource.CALL_LOG, CaptureSource.PLACES)

        /** The meta keys of the marks older versions put on open loops: `loop:` and the loop's id (D186). */
        internal const val LOOP_MARK = "loop:"

        /** What a forget by date is written as in the audit log (its `data_class` and detail): never the dates themselves. */
        const val DATES = "dates"

        /**
         * The id an older version gave the loop of a promise, as its mark is keyed: the side ("mine" or "theirs"), the memory, and the
         * first 8 bytes of the SHA-256 of the direction and the words, in hex. Kept exactly, so a mark on it is found to be forgotten.
         */
        internal fun promiseMarkId(itemId: String, direction: String, what: String): String {
            val side = if (direction == "mine") "mine" else "theirs"
            val hash = MessageDigest.getInstance("SHA-256").digest((direction + "\n" + what).toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }
            return "$side:$itemId:$hash"
        }
    }
}
