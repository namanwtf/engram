package io.github.namanwtf.engram.core.retention

import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.core.store.MemoryStore
import java.time.Instant

/**
 * How long originals are kept, and how much they may take (D427, plan section 1). This build only uses [DEFAULT]: three months and
 * 2 GiB; the person's choice of three or six months and of the budget comes with the change that turns deletion on.
 */
data class RetentionPolicy(
    /** An original may go once its note is this many calendar months old (in the store's time zone). */
    val months: Int = 3,
    /** Past this many bytes of originals, the oldest unpinned ones go first ... */
    val budgetBytes: Long = 2L * 1024 * 1024 * 1024,
    /** ... down to this share of the budget, in percent, so the budget is not crossed again with the next screenshot. */
    val floorPercent: Int = 90,
) {
    init {
        require(months > 0) { "a window of at least a month" }
        require(budgetBytes > 0) { "a budget" }
        require(floorPercent in 1..100) { "a floor between 1 and 100 percent" }
    }

    /** Where the budget pass stops: [floorPercent] of [budgetBytes]. */
    val floorBytes: Long get() = budgetBytes * floorPercent / 100

    /** The newest creation time an original's note may have for the window to have passed at [now]. */
    fun cutoff(store: MemoryStore, now: Long): Long = Instant.ofEpochMilli(now).atZone(store.zone).minusMonths(months.toLong()).toInstant().toEpochMilli()

    companion object {
        val DEFAULT = RetentionPolicy()
    }
}

/**
 * The eight checks an original's note must pass before its originals may go (D427). Each is one SQL condition over the note (`i`, a
 * row of `items`), used both to plan ([Retention.plan], over every note at once) and to check one note again at the moment of the
 * delete ([Retention.failing]), so the two can never disagree. An original is an attachment that is not a preview (`thumb`); the
 * checks that are about originals hold for every original of the note, or the note keeps them all.
 *
 * [cutoff] and [now] are numbers Engram computed, written into the SQL as literals.
 */
enum class RetentionCheck {
    /** The note is active, not pinned, and the person did not keep its image ("Keep this image", D190). */
    ACTIVE_NOT_PINNED_NOT_KEPT {
        override fun sql(now: Long, cutoff: Long) =
            "(i.state = 'active' AND i.pinned = 0 AND NOT EXISTS (SELECT 1 FROM image_expiry e WHERE e.item_id = i.id AND e.state = '${ShotFiles.STATE_KEEP}'))"
    },

    /**
     * Done: every original was read and its reading is stored (a picture's text, even an empty one; a recording's transcript), and no
     * work waits on the note (no pending job of any kind: reading, transcribing, Atom's digest). A file Engram cannot read (a PDF, a
     * video) is never done, so it is never deleted.
     */
    DONE {
        override fun sql(now: Long, cutoff: Long) =
            "(NOT EXISTS (SELECT 1 FROM jobs j WHERE j.item_id = i.id AND j.state = 'pending') AND " +
                "NOT EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = i.id AND a.kind != '${ShotFiles.THUMB}' AND NOT (" +
                "(a.kind = '${ShotFiles.IMAGE}' AND EXISTS (SELECT 1 FROM recognized_text r WHERE r.item_id = i.id AND r.attachment_id = a.id)) OR " +
                "(a.kind = 'audio' AND EXISTS (SELECT 1 FROM transcripts t WHERE t.item_id = i.id AND t.attachment_id = a.id)))))"
    },

    /**
     * Not the only copy of the meaning: what each original says is in the note in words. A picture's own reading has words (a picture
     * with no text, a photo of a view, keeps its original); a recording's note has words (its transcript is its text).
     */
    MEANING_KEPT {
        override fun sql(now: Long, cutoff: Long) =
            "(NOT EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = i.id AND a.kind != '${ShotFiles.THUMB}' AND NOT (" +
                "(a.kind = '${ShotFiles.IMAGE}' AND EXISTS (SELECT 1 FROM recognized_text r WHERE r.item_id = i.id AND r.attachment_id = a.id AND $BLANK_R != '')) OR " +
                "(a.kind = 'audio' AND $BLANK_I != ''))))"
    },

    /**
     * Its preview is there: a note with a picture has a small preview of it ([ShotFiles.THUMB]: an image type, more than 0 and at most
     * [ShotFiles.MAX_THUMB_BYTES] bytes), so nothing goes unseen; at the moment of the delete its file must be there too. A
     * recording's preview is its transcript (checked by [DONE] and [MEANING_KEPT]).
     */
    PREVIEW {
        override fun sql(now: Long, cutoff: Long) =
            "(NOT EXISTS (SELECT 1 FROM attachments a WHERE a.item_id = i.id AND a.kind = '${ShotFiles.IMAGE}') OR " +
                "EXISTS (SELECT 1 FROM attachments t WHERE t.item_id = i.id AND t.kind = '${ShotFiles.THUMB}' AND t.mime LIKE 'image/%' " +
                "AND t.size > 0 AND t.size <= ${ShotFiles.MAX_THUMB_BYTES}))"
    },

    /** The way back is kept: the note has its link back to where the thing lives (an `origins` row, D426), committed. */
    LINK_BACK {
        override fun sql(now: Long, cutoff: Long) = "EXISTS (SELECT 1 FROM origins o WHERE o.item_id = i.id)"
    },

    /**
     * Checked: the note was understood from the words it holds now: Atom's digest of it (a digest made from other words is dropped when
     * the words change, D350), or the person's own summary (written only on the Note screen, or restored from their own backup). Never
     * a title: a title can come from outside at capture (a share's subject, a notification's title, a Cosmos Link caller), so it says
     * nothing about whether anyone read the note.
     */
    CHECKED {
        override fun sql(now: Long, cutoff: Long) =
            "(EXISTS (SELECT 1 FROM digests d WHERE d.item_id = i.id) OR (i.summary IS NOT NULL AND $BLANK_S != ''))"
    },

    /**
     * Nothing is still due: no open to-do, no open or snoozed card, no due time from now on, and no date found in it from now on (a
     * booking, an event, a deadline) that the person did not reject.
     */
    NOTHING_DUE {
        override fun sql(now: Long, cutoff: Long) =
            "(NOT EXISTS (SELECT 1 FROM commitments c WHERE c.item_id = i.id AND c.state = 'open') AND " +
                "NOT EXISTS (SELECT 1 FROM cards k WHERE k.item_id = i.id AND k.state IN ('open', 'snoozed')) AND " +
                "(i.due_at IS NULL OR i.due_at < $now) AND " +
                "NOT EXISTS (SELECT 1 FROM extractions x WHERE x.item_id = i.id AND x.user_state != 'rejected' AND x.epoch_ms >= $now))"
    },

    /** Old enough: kept at least the window ([RetentionPolicy.months]). The only check the storage budget may skip. */
    AGE {
        override fun sql(now: Long, cutoff: Long) = "(i.created_at <= $cutoff)"
    };

    /** This check as an SQL condition over `items i`. */
    abstract fun sql(now: Long, cutoff: Long): String

    companion object {
        /** Blank means only spaces, tabs and line breaks. */
        private const val WS = "' ' || char(9) || char(10) || char(13)"
        private const val BLANK_R = "trim(r.text, $WS)"
        private const val BLANK_I = "trim(i.text, $WS)"
        private const val BLANK_S = "trim(i.summary, $WS)"
        /** Every check but the age: what the budget pass asks. */
        val BUT_AGE: List<RetentionCheck> = entries.filter { it != AGE }
    }
}

/** One note whose originals would go: the bytes they take, how many there are, and whether only the budget picked it (not the window). */
data class RetentionCandidate(val itemId: String, val createdAt: Long, val bytes: Long, val originals: Int, val byBudget: Boolean)

/**
 * What a run would do (or did). [candidates]: the notes whose originals go, oldest first. [heldBytes]: what every original Engram holds
 * takes now. [budgetUnmet]: past the budget, but too few originals may go to come back under it, so the budget took none.
 */
data class RetentionReport(
    val candidates: List<RetentionCandidate>,
    val heldBytes: Long,
    val budgetUnmet: Boolean,
    val dryRun: Boolean,
) {
    val bytes: Long get() = candidates.sumOf { it.bytes }
    val originals: Int get() = candidates.sumOf { it.originals }

    companion object {
        val EMPTY = RetentionReport(emptyList(), 0L, budgetUnmet = false, dryRun = true)
    }
}

/**
 * The retention of originals (D427, plan section 1): an original (a picture, a recording) is kept until its note is done and checked,
 * then for a window, then it may go; the note and a small preview stay. Past a storage budget the oldest unpinned originals go first.
 *
 * **In this build nothing is deleted.** [run] is the one path that would delete, and it refuses anything but a dry run: it plans,
 * checks every note again at the point where the delete would happen, and reports what would go. Settings shows that report.
 *
 * The delete it is built for has two steps, so a crash between them leaves nothing half-done: in one transaction, each file's name is
 * written to a journal (in the vault's `meta`, never exported) and its attachment row (with its wrapped key) is deleted; after the
 * commit the files are deleted and their journal lines cleared. [sweep], at each unlock, finishes what a crash left: a journalled file
 * whose row is gone is an orphan to delete; one whose row came back (the transaction rolled back) is only cleared from the journal.
 */
class Retention(private val store: MemoryStore) {
    private val db get() = store.db

    /**
     * The notes whose originals would go at [now] under [policy], oldest first. First every note that passes all eight checks (the
     * window); then, if what is left is still past the budget, the oldest notes that pass every check but the age, until what is left
     * is at most the floor ([RetentionPolicy.floorBytes]). If those are too few to reach the floor, the budget takes none of them.
     * Under the store's lock; reads only.
     */
    fun plan(now: Long = store.now(), policy: RetentionPolicy = RetentionPolicy.DEFAULT): RetentionReport = synchronized(store.lock) {
        val cutoff = policy.cutoff(store, now)
        val held = heldBytes()
        val window = select(RetentionCheck.entries, now, cutoff, byBudget = false).filter { previewFilePresent(it.itemId) }
        val budget = budgetPass(held - window.sumOf { it.bytes }, policy, now, cutoff, exclude = window.map { it.itemId }.toSet())
        RetentionReport((window + budget.first).sortedWith(ORDER), held, budget.second, dryRun = true)
    }

    /**
     * The one path that deletes originals, and in this build only as a dry run ([dryRun] false is refused): under the store's lock and in
     * one transaction, every note of [report] is checked again, all eight checks (the age not for one the budget picked), and only those
     * that still pass are counted. If the budget's notes that still pass no longer reach the floor, none of them is. Returns what would
     * go now. Nothing is written.
     */
    fun run(report: RetentionReport, now: Long = store.now(), policy: RetentionPolicy = RetentionPolicy.DEFAULT, dryRun: Boolean = true): RetentionReport {
        require(dryRun) { "deleting originals is not turned on in this build (D427)" }
        require(report.candidates.map { it.itemId }.toSet().size == report.candidates.size) { "a note twice in one run" }
        val journal = ArrayList<String>()
        val result = synchronized(store.lock) {
            db.transaction {
                val cutoff = policy.cutoff(store, now)
                val held = heldBytes()
                val window = report.candidates.filter { !it.byBudget && failing(it.itemId, now, policy).isEmpty() }.map { fresh(it) }
                var budget = report.candidates.filter { it.byBudget && failing(it.itemId, now, policy, skipAge = true).isEmpty() }.map { fresh(it) }
                val left = held - window.sumOf { it.bytes }
                // the budget's notes go only all together and only while still needed: those that still pass must reach the floor
                val unmet = report.candidates.any { it.byBudget } && left > policy.budgetBytes && left - budget.sumOf { it.bytes } > policy.floorBytes
                if (unmet || left <= policy.budgetBytes) budget = emptyList()
                val go = (window + budget).sortedWith(ORDER)
                // the first step of a delete (not reached while [dryRun] is required): the journal and the rows, in this transaction
                if (!dryRun) journal += deleteRows(go)
                RetentionReport(go, held, report.budgetUnmet || unmet, dryRun)
            }
        }
        // the second step, after the commit: the files, then their journal lines
        if (!dryRun) finish(journal)
        return result
    }

    /** What would go now: [plan], then [run] as a dry run. On demand only (Settings asks when it shows the line). */
    fun dryRun(now: Long = store.now(), policy: RetentionPolicy = RetentionPolicy.DEFAULT): RetentionReport = synchronized(store.lock) {
        run(plan(now, policy), now, policy, dryRun = true)
    }

    /**
     * Which checks [itemId] fails now, asked one note at a time with the same conditions the plan uses ([RetentionCheck]); with
     * [skipAge] the age is not asked (the budget). Also fails [RetentionCheck.PREVIEW] when the preview's file is missing, and every
     * check when the note is gone or holds no original. Under the store's lock.
     */
    fun failing(itemId: String, now: Long = store.now(), policy: RetentionPolicy = RetentionPolicy.DEFAULT, skipAge: Boolean = false): Set<RetentionCheck> =
        synchronized(store.lock) {
            val cutoff = policy.cutoff(store, now)
            val asked = if (skipAge) RetentionCheck.BUT_AGE else RetentionCheck.entries
            val cols = asked.joinToString(", ") { "CASE WHEN ${it.sql(now, cutoff)} THEN 1 ELSE 0 END" }
            val pass = db.queryOne("SELECT $cols FROM items i WHERE i.id = ? AND $HAS_ORIGINAL", listOf(itemId)) { r ->
                asked.indices.map { r.getLong(it) == 1L }
            } ?: return@synchronized asked.toSet()
            val out = asked.filterIndexed { n, _ -> !pass[n] }.toMutableSet()
            if (RetentionCheck.PREVIEW in asked && !previewFilePresent(itemId)) out += RetentionCheck.PREVIEW
            out
        }

    /**
     * Finishes a delete a crash interrupted (the second step): each journalled file whose attachment row is gone is deleted, and each
     * journal line is cleared. Only as a dry run in this build ([dryRun] false is refused): nothing is deleted or cleared, and it
     * returns the files it would delete.
     */
    fun sweep(dryRun: Boolean = true): List<String> = synchronized(store.lock) {
        require(dryRun) { "finishing a delete is not turned on in this build (D427)" }
        val lines = db.query("SELECT key, value FROM meta WHERE key LIKE ?", listOf("$JOURNAL%")) { it.getString(0) to it.getString(1) }
        val orphans = lines.filter { (_, blob) -> db.queryOne("SELECT 1 FROM attachments WHERE blob_name = ?", listOf(blob)) { true } == null }.map { it.second }
        if (!dryRun) {
            orphans.forEach { store.deleteBlob(it) }
            lines.forEach { (key, _) -> db.execute("DELETE FROM meta WHERE key = ?", listOf(key)) }
        }
        orphans
    }

    // ---- the plan -----------------------------------------------------------------------------------------------------------------

    /** What every original Engram holds takes now, in bytes (previews not counted). */
    private fun heldBytes(): Long =
        db.queryOne("SELECT COALESCE(SUM(size), 0) FROM attachments WHERE kind != '${ShotFiles.THUMB}'", emptyList()) { it.getLong(0) } ?: 0L

    /** The notes with originals that pass [checks], oldest first, with what their originals take. */
    private fun select(checks: List<RetentionCheck>, now: Long, cutoff: Long, byBudget: Boolean, exclude: Set<String> = emptySet()): List<RetentionCandidate> {
        val where = checks.joinToString(" AND ") { it.sql(now, cutoff) }
        return db.query(
            "SELECT i.id, i.created_at, (SELECT COALESCE(SUM(a.size), 0) FROM attachments a WHERE a.item_id = i.id AND a.kind != '${ShotFiles.THUMB}'), " +
                "(SELECT COUNT(*) FROM attachments a WHERE a.item_id = i.id AND a.kind != '${ShotFiles.THUMB}') " +
                "FROM items i WHERE $HAS_ORIGINAL AND $where ORDER BY i.created_at, i.rid",
            emptyList(),
        ) { RetentionCandidate(it.getString(0), it.getLong(1), it.getLong(2), it.getLong(3).toInt(), byBudget) }.filter { it.itemId !in exclude }
    }

    /**
     * The budget: with [left] bytes of originals left after the window, past [RetentionPolicy.budgetBytes], the oldest notes that pass
     * every check but the age, until at most [RetentionPolicy.floorBytes] are left. Returns them and whether the budget stayed unmet
     * (then it returns none: deleting some would not bring the memory back under it).
     */
    private fun budgetPass(left: Long, policy: RetentionPolicy, now: Long, cutoff: Long, exclude: Set<String>): Pair<List<RetentionCandidate>, Boolean> {
        if (left <= policy.budgetBytes) return emptyList<RetentionCandidate>() to false
        val out = ArrayList<RetentionCandidate>()
        var still = left
        for (c in select(RetentionCheck.BUT_AGE, now, cutoff, byBudget = true, exclude = exclude)) {
            if (still <= policy.floorBytes) break
            if (!previewFilePresent(c.itemId)) continue
            out += c
            still -= c.bytes
        }
        return if (still <= policy.floorBytes) out to false else emptyList<RetentionCandidate>() to true
    }

    /** [c] with what its originals take now (they cannot grow, but a run checks what it would delete, not what it planned). */
    private fun fresh(c: RetentionCandidate): RetentionCandidate =
        db.queryOne(
            "SELECT COALESCE(SUM(size), 0), COUNT(*) FROM attachments WHERE item_id = ? AND kind != '${ShotFiles.THUMB}'", listOf(c.itemId),
        ) { c.copy(bytes = it.getLong(0), originals = it.getLong(1).toInt()) } ?: c

    /** A note with a picture has its preview's file (the row is checked by [RetentionCheck.PREVIEW]). */
    private fun previewFilePresent(itemId: String): Boolean {
        val hasImage = db.queryOne("SELECT 1 FROM attachments WHERE item_id = ? AND kind = '${ShotFiles.IMAGE}' LIMIT 1", listOf(itemId)) { true } != null
        if (!hasImage) return true
        val thumbs = db.query("SELECT blob_name FROM attachments WHERE item_id = ? AND kind = '${ShotFiles.THUMB}'", listOf(itemId)) { it.getString(0) }
        return thumbs.any { store.blobExists(it) }
    }

    // ---- the delete (two steps; not reached in this build) -----------------------------------------------------------------------

    /**
     * The first step, inside the run's transaction: for each original of [go], its file's name into the journal, its readings kept as
     * the note's (their picture is gone), its row and wrapped key deleted, and its pending work dropped. Returns the journalled names.
     */
    private fun deleteRows(go: List<RetentionCandidate>): List<String> {
        val names = ArrayList<String>()
        for (c in go) {
            val originals = db.query("SELECT id, blob_name FROM attachments WHERE item_id = ? AND kind != '${ShotFiles.THUMB}'", listOf(c.itemId)) { it.getString(0) to it.getString(1) }
            for ((att, blob) in originals) {
                db.execute("INSERT OR REPLACE INTO meta(key, value) VALUES(?, ?)", listOf("$JOURNAL$blob", blob))
                db.execute("UPDATE recognized_text SET attachment_id = NULL WHERE item_id = ? AND attachment_id = ?", listOf(c.itemId, att))
                db.execute("DELETE FROM attachments WHERE id = ?", listOf(att))
                names += blob
            }
        }
        store.audit.log("engram", "originals_removed", "retention", "originals of checked notes past their window or the budget; notes and previews kept", go.size)
        return names
    }

    /** The second step, after the commit: the files, then their journal lines. */
    private fun finish(names: List<String>) = synchronized(store.lock) {
        for (n in names) {
            store.deleteBlob(n)
            db.execute("DELETE FROM meta WHERE key = ?", listOf("$JOURNAL$n"))
        }
    }

    companion object {
        /** The journal of the two-step delete: `retention_pending:<file>` in `meta`. */
        const val JOURNAL = "retention_pending:"
        /** A note holds at least one original (an attachment that is not a preview); one with none has nothing to delete. */
        private const val HAS_ORIGINAL = "EXISTS (SELECT 1 FROM attachments a0 WHERE a0.item_id = i.id AND a0.kind != '${ShotFiles.THUMB}')"
        private val ORDER = compareBy<RetentionCandidate>({ it.createdAt }, { it.itemId })
    }
}
