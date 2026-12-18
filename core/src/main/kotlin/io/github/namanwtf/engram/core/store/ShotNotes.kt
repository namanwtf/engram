package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Sensitivity

/**
 * A note or a voice note written for one screenshot, from the quiet notification after it (D320). The note is first kept as an item of
 * its own, the usual way (its own switch, sensitivity, audit). It then joins its screenshot's item, now when that screenshot is already
 * kept, or when the screenshot is kept later (its envelope was filed after the note's, see [waitFor]). Joining moves the words and the
 * sound onto the screenshot and removes the note's own item and everything derived from it. When it cannot join (the screenshot was
 * forgotten, its source is off, or it already holds something that would be overwritten) the note simply stays on its own: what the
 * person wrote is never dropped.
 *
 * A wait is one `meta` row, `shot_wait:<hash of the screenshot's key>:<note id>`, whose value is the note's id: no content, forgotten
 * with the note ([Forgetter]) and never exported (after a restore the note stays on its own).
 */
internal class ShotNotes(private val store: MemoryStore) {
    private val db get() = store.db

    /**
     * After the note [noteId] for the screenshot keyed [shotKey] was stored: joins it to that screenshot when it is kept (returns the
     * screenshot's id and the id of the "update" its event log got), or notes the wait when it may still come (null). Runs under the
     * store's lock; the caller catches any failure, which leaves the note on its own.
     */
    fun afterNote(noteId: String, shotKey: String): Pair<String, String>? {
        val shot = shotWithKey(shotKey)
        return when {
            shot != null -> join(noteId, shot)?.let { shot to it }
            // forgotten, or its source off: it will never be kept, the note stays as it is
            store.tombstoned(CaptureSource.SCREENSHOT, shotKey) || !store.consents.isEnabled(CaptureSource.SCREENSHOT.wire) -> null
            else -> { waitFor(noteId, shotKey); null }
        }
    }

    /** After the screenshot [shotId] keyed [shotKey] was stored as a new item: the notes that were waiting for it join it, oldest first. */
    fun afterShot(shotId: String, shotKey: String) {
        val prefix = waitPrefix(shotKey)
        val waiting = db.query("SELECT value FROM meta WHERE key LIKE ? ESCAPE '!' ORDER BY key", listOf(escape(prefix) + "%")) { it.getString(0) }
        if (waiting.isEmpty()) return
        db.execute("DELETE FROM meta WHERE key LIKE ? ESCAPE '!'", listOf(escape(prefix) + "%"))
        for (n in waiting) runCatching { join(n, shotId) } // one that cannot join stays on its own
    }

    /**
     * The note was kept before its screenshot: the screenshot's envelope is filed later (it failed once and waits for the next drain).
     * Its row is what [afterShot] looks for.
     */
    private fun waitFor(noteId: String, shotKey: String) {
        db.execute("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", listOf(waitPrefix(shotKey) + noteId, noteId))
    }

    private fun shotWithKey(key: String): String? =
        db.queryOne("SELECT id FROM items WHERE source = ? AND source_key = ?", listOf(CaptureSource.SCREENSHOT.wire, key)) { it.getString(0) }

    /** Why [noteId] cannot join [shotId] (it stays on its own), or null when it can. */
    private fun blocked(noteId: String, shotId: String): String? {
        if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(noteId)) == 0L) return "gone"
        if (db.count("SELECT COUNT(*) FROM items WHERE id = ? AND source = ?", listOf(shotId, CaptureSource.SCREENSHOT.wire)) == 0L) return "gone"
        // a picture or a file of its own: a capture of its own, not words about this screenshot
        if (db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ? AND kind != 'audio'", listOf(noteId)) > 0) return "files"
        val voice = db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ? AND kind = 'audio'", listOf(noteId)) > 0
        val shotVoice = db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ? AND kind = 'audio'", listOf(shotId)) > 0 ||
            db.count("SELECT COUNT(*) FROM jobs WHERE item_id = ? AND kind = 'transcribe' AND state = 'pending'", listOf(shotId)) > 0
        val (shotTitle, shotText) = db.queryOne("SELECT title, text FROM items WHERE id = ?", listOf(shotId)) { it.getString(0) to it.getString(1) } ?: return "gone"
        val noteTitle = db.queryOne("SELECT title FROM items WHERE id = ?", listOf(noteId)) { it.getString(0) }.orEmpty()
        if (changedOnItsOwn(noteId)) return "changed"
        return when {
            // one recording per screenshot, and its transcript becomes the screenshot's text: only onto a screenshot with no words yet
            voice && (shotVoice || shotText.isNotBlank()) -> "voice"
            voice && noteTitle.isNotBlank() && shotTitle.isNotBlank() -> "title"
            // typed words next to a recording would stop its transcript from being kept, or be replaced by a later one
            !voice && shotVoice -> "voice"
            else -> null
        }
    }

    /**
     * The person did something with the note while it waited for its screenshot: a to-do of it ticked, written, corrected or confirmed,
     * a fact or link judged, a reminder, a "Not important" or "More like this" tap, a work or personal mark, a mark on one of its open
     * loops. Moving all of that is not worth the risk: such a note stays on its own. (A note joining at once has none of these.)
     */
    private fun changedOnItsOwn(noteId: String): Boolean {
        val one = listOf(noteId)
        return db.count("SELECT COUNT(*) FROM commitments WHERE item_id = ? AND (user_state != 'auto' OR state != 'open')", one) > 0 ||
            db.count("SELECT COUNT(*) FROM extractions WHERE item_id = ? AND user_state != 'auto'", one) > 0 ||
            db.count("SELECT COUNT(*) FROM links WHERE item_id = ? AND user_state != 'auto'", one) > 0 ||
            db.count("SELECT COUNT(*) FROM feedback WHERE item_id = ?", one) > 0 ||
            db.count("SELECT COUNT(*) FROM matters WHERE kind = 'label' AND target = ?", listOf("item:$noteId")) > 0 ||
            db.count("SELECT COUNT(*) FROM meta WHERE key LIKE ? OR key LIKE ?", listOf("loop:%:$noteId", "loop:%:$noteId:%")) > 0 ||
            runCatching { store.hasReminder(noteId) }.getOrDefault(true)
    }

    /**
     * Moves the note's words, recording and transcript onto the screenshot, adds an "update" to the screenshot's event log (the note's
     * source and consent), then removes the note's own item through [Forgetter] (quiet: nothing was forgotten). One transaction: either
     * the note has joined, or it is still there on its own. Returns the id of the screenshot's "update", or null when it did not join.
     */
    private fun join(noteId: String, shotId: String): String? {
        if (blocked(noteId, shotId) != null) return null
        val eventId = Ids.new(store.now())
        db.transaction {
            data class Row(val title: String, val text: String, val sens: Sensitivity, val source: String)
            val note = db.queryOne("SELECT title, text, sensitivity, source FROM items WHERE id = ?", listOf(noteId)) {
                Row(it.getString(0), it.getString(1), Sensitivity.parse(it.getString(2)), it.getString(3))
            } ?: error("gone meanwhile")
            val shot = db.queryOne("SELECT title, text, sensitivity, source FROM items WHERE id = ?", listOf(shotId)) {
                Row(it.getString(0), it.getString(1), Sensitivity.parse(it.getString(2)), it.getString(3))
            } ?: error("gone meanwhile")
            val voice = db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ? AND kind = 'audio'", listOf(noteId)) > 0
            val title = shot.title.ifBlank { note.title }
            // a typed note under what is there already; the words of a typed note's own title (none from the pill) go first
            val words = if (voice) note.text else listOf(if (shot.title.isBlank()) "" else note.title, note.text).filter { it.isNotBlank() }.joinToString("\n")
            val text = listOf(shot.text, words).filter { it.isNotBlank() }.joinToString("\n\n").take(MemoryStore.MAX_TEXT_CHARS)
            val sens = Sensitivity.max(shot.sens, note.sens)
            db.execute("UPDATE items SET title = ?, text = ?, sensitivity = ?, updated_at = ? WHERE id = ?", listOf(title, text, sens.wire, store.now(), shotId))
            if (voice) {
                db.execute("UPDATE attachments SET item_id = ? WHERE item_id = ? AND kind = 'audio'", listOf(shotId, noteId))
                db.execute("UPDATE transcripts SET item_id = ? WHERE item_id = ?", listOf(shotId, noteId))
                db.execute("UPDATE jobs SET item_id = ? WHERE item_id = ? AND kind = 'transcribe'", listOf(shotId, noteId))
            }
            val copied = db.execute(
                "INSERT INTO events(id, ts, source, kind, sensitivity, consent, app, item_id) SELECT ?, ts, source, 'update', ?, consent, app, ? FROM events WHERE item_id = ? AND kind = 'capture' ORDER BY seq LIMIT 1",
                listOf(eventId, sens.wire, shotId, noteId),
            )
            check(copied == 1) { "the note has no capture event" }
            store.forgetter.forgetItems(listOf(noteId), why = JOINED, actor = "engram", tombstone = false, compactNow = false, quiet = true)
            store.reclassify(shotId)
            store.analyze(shotId)
            store.audit.log("engram", JOINED, sens.wire, note.source, 1)
        }
        runCatching { store.cards.refreshForItem(shotId) }
        return eventId
    }

    companion object {
        /** The audit action of a note joining its screenshot. */
        const val JOINED = AuditAction.JOIN_SCREENSHOT
        private const val WAIT = "shot_wait:"

        fun waitPrefix(shotKey: String) = WAIT + MemoryStore.keyHash(shotKey) + ":"

        /** The `meta` rows of every wait (for a full forget). */
        const val WAIT_LIKE = "shot_wait:%"

        private fun escape(s: String) = s.replace("!", "!!").replace("%", "!%").replace("_", "!_")
    }
}
