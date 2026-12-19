package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * After how long the full image of an unimportant screenshot may be offered for removal (D190): 30, 60 or 90 days, or never. The
 * extracted memory (text, people, dates, the preview) is kept for years whatever this says; only images expire, and never by themselves.
 */
enum class ExpiryAfter(val wire: String, val days: Int?) {
    DAYS_30("30", 30), DAYS_60("60", 60), DAYS_90("90", 90), NEVER("never", null);

    companion object {
        val DEFAULT = DAYS_30
        fun parse(s: String?): ExpiryAfter = entries.firstOrNull { it.wire == s } ?: DEFAULT
    }
}

/**
 * Which screenshots matter beyond what is in them: linked to an important person or goal, or marked important elsewhere. A screenshot
 * that matters is never offered for removal. Called under the store's lock with a batch of candidates; returns those that matter.
 *
 * [DEFAULT] is what matters to the person (program part 6, [MattersImportance]: a person they marked important, a running goal the
 * screenshot is about) plus the people Engram sees they deal with ([PeopleImportance]). Importances add up through [plus]; the app adds
 * the reminders the person set (`Shots.importance`).
 */
fun interface ImageImportance {
    fun important(store: MemoryStore, itemIds: List<String>, now: Long): Set<String>

    /**
     * This importance with what it reads once (important people, goals) read now, for one count or one page that asks it about many
     * batches of candidates. Called under the store's lock; the result is used only within that call.
     */
    fun prepare(store: MemoryStore, now: Long): ImageImportance = this

    /** What either one says matters. */
    operator fun plus(other: ImageImportance): ImageImportance = Both(this, other)

    private class Both(val a: ImageImportance, val b: ImageImportance) : ImageImportance {
        override fun important(store: MemoryStore, itemIds: List<String>, now: Long): Set<String> {
            val first = a.important(store, itemIds, now)
            val rest = itemIds.filter { it !in first }
            return if (rest.isEmpty()) first else first + b.important(store, rest, now)
        }

        override fun prepare(store: MemoryStore, now: Long): ImageImportance = Both(a.prepare(store, now), b.prepare(store, now))
    }

    companion object {
        val DEFAULT: ImageImportance = PeopleImportance() + MattersImportance()
        val NONE: ImageImportance = ImageImportance { _, _, _ -> emptySet() }

        /** The items in [ids], as importance: the app's own marks (a reminder the person set on an item). */
        fun items(ids: () -> Set<String>): ImageImportance = ImageImportance { _, candidates, _ -> ids().let { mine -> candidates.filter { it in mine }.toSet() } }
    }
}

/**
 * Part of the default, beside [MattersImportance]: a screenshot matters when it names a person Engram sees matters. A person is so when
 * the person named, renamed or confirmed them (their entity's state is not `auto`), or when at least [minItems] different captures of
 * the last [windowDays] days name them (someone the person deals with often). A link the person rejected does not count.
 */
class PeopleImportance(private val minItems: Int = 10, private val windowDays: Int = 90) : ImageImportance {
    override fun important(store: MemoryStore, itemIds: List<String>, now: Long): Set<String> =
        if (itemIds.isEmpty()) emptySet() else of(store, itemIds, people(store, now))

    /** The people read once for a whole count or page. */
    override fun prepare(store: MemoryStore, now: Long): ImageImportance {
        val people = people(store, now)
        return ImageImportance { s, ids, _ -> if (ids.isEmpty()) emptySet() else of(s, ids, people) }
    }

    private fun people(store: MemoryStore, now: Long): Set<String> {
        val db = store.db
        val people = HashSet<String>()
        db.query("SELECT id FROM entities WHERE type = 'person' AND user_state IN ('confirmed', 'corrected')") { it.getString(0) }.forEach(people::add)
        // from the items of the window (an index on created_at) to their links: not a scan of every link ever made
        db.query(
            "SELECT l.dst_id FROM items i JOIN links l ON l.src_type = 'item' AND l.src_id = i.id " +
                "WHERE i.created_at >= ? AND l.dst_type = 'entity' AND l.rel = 'mentions' AND l.user_state != 'rejected' GROUP BY l.dst_id HAVING COUNT(DISTINCT i.id) >= ?",
            listOf(now - windowDays * ScreenshotBacklog.DAY_MS, minItems),
        ) { it.getString(0) }.forEach(people::add)
        val rejected = db.query("SELECT id FROM entities WHERE user_state = 'rejected'") { it.getString(0) }.toSet()
        people.removeAll(rejected)
        return people
    }

    private fun of(store: MemoryStore, itemIds: List<String>, people: Set<String>): Set<String> {
        if (people.isEmpty()) return emptySet()
        val db = store.db
        val out = HashSet<String>()
        for (chunk in itemIds.chunked(400)) {
            db.query(
                "SELECT src_id, dst_id FROM links WHERE src_type = 'item' AND src_id IN (${chunk.joinToString(",") { "?" }}) AND dst_type = 'entity' AND rel = 'mentions' AND user_state != 'rejected'",
                chunk,
            ) { it.getString(0) to it.getString(1) }.forEach { (item, person) -> if (person in people) out += item }
        }
        return out
    }
}

/**
 * A screenshot whose full image may go: its item, the image file, its preview, when it was taken, the image's size, and [words]: its
 * rule-made title or the first words read from it, so the review can say what each tile is (TalkBack) without opening the item.
 */
data class ExpiryCandidate(val itemId: String, val imageId: String, val thumbId: String, val createdAt: Long, val imageBytes: Long, val words: String = "")

/** What the person decided about a screenshot's image: [kept], or [removedAt] (when the full image went). */
data class ImageState(val kept: Boolean, val removedAt: Long?)

/**
 * Old screenshots whose full image the person may not need (D190, D191). A screenshot is a candidate when all of these hold:
 *
 * - it came from the screenshot watcher (source and kind `screenshot`), not a picture the person shared or added (D194);
 * - it was taken at least the setting's days ago ([ExpiryAfter], 30 by default), and the setting is not "never";
 * - its full image is still there, and the person has not chosen to keep it;
 * - it has its preview: an image is never offered (or removed) before a preview of it exists, so nothing goes unseen ([ShotPreviews],
 *   [needingPreview]);
 * - its text has been read (a reading is stored, even an empty one): an image whose text was never read is the only copy of what it says;
 * - the person gave it no title and no summary of their own (what they wrote about it says it matters to them);
 * - it has no open loop (an open promise, an open or snoozed card: a reply owed, a follow-up, a trip), no booking and no promise found
 *   in it (unless the person rejected the fact), no date from now on, and no due time from now on;
 * - it does not matter for another reason ([ImageImportance]: an important person, part 6's ranker, a reminder the person set).
 *
 * Candidates are never removed by themselves: they are offered on "Old screenshots you may not need", and the person confirms.
 *
 * **One importance for every caller.** The count (the night review of program part 5, the Settings line) and the review screen must ask
 * with the same [importance], or the count promises tiles the review does not show. In the app that is `Shots.importance(context)`
 * (app module, `io.github.namanwtf.engram.shots.Shots`): the default, plus the reminders the person set. Part 5 uses it too.
 */
class ExpiryCandidates(private val store: MemoryStore, private val importance: ImageImportance = ImageImportance.DEFAULT) {
    /** How many there are now. **The night review (program part 5) calls this**: "23 old screenshots can go", linking to the review. */
    fun count(now: Long = store.now()): Int = count(now, Int.MAX_VALUE)

    /**
     * How many there are now, counting no further than [cap]: the night review can say "100+ old screenshots can go" (a result equal
     * to [cap] means at least that many) without asking about every old screenshot.
     */
    fun count(now: Long, cap: Int): Int = synchronized(store.lock) {
        if (cap <= 0) return 0
        var n = 0
        scan(now, cap) { n++ }
        minOf(n, cap)
    }

    /**
     * Up to [limit] of them, newest first. The query stops early (a few times [limit] rows at a time, from the index on source and
     * time, then [ImageImportance] on those), and only the page shown gets its [ExpiryCandidate.words].
     */
    fun list(now: Long = store.now(), limit: Int = Int.MAX_VALUE): List<ExpiryCandidate> = synchronized(store.lock) {
        if (limit <= 0) return emptyList()
        val out = ArrayList<ExpiryCandidate>()
        scan(now, limit) { out += it }
        withWords(out.take(limit))
    }

    /**
     * The candidates newest first, to [each], until [want] were found: read a few times [want] rows at a time (from the index on
     * source and time), then asked of [importance], prepared once for the whole scan (its people and goals are read once).
     */
    private fun scan(now: Long, want: Int, each: (ExpiryCandidate) -> Unit) {
        val days = ImageExpiry.setting(store).days ?: return
        val batch = if (want > MAX_BATCH / OVER_FETCH) MAX_BATCH else maxOf(want * OVER_FETCH, MIN_BATCH)
        val imp = importance.prepare(store, now)
        var found = 0
        var offset = 0
        while (found < want) {
            val rows = store.db.query("$SQL $ORDER LIMIT ? OFFSET ?", args(now, days) + listOf(batch, offset)) { row(it) }
            if (rows.isEmpty()) break
            val matters = imp.important(store, rows.map { it.itemId }, now)
            for (r in rows) if (r.itemId !in matters && found < want) { found++; each(r) }
            if (rows.size < batch) break
            offset += batch
        }
    }

    /** The page with what names each tile: the rule-made title, else the first words read from the picture. */
    private fun withWords(page: List<ExpiryCandidate>): List<ExpiryCandidate> {
        if (page.isEmpty()) return page
        val words = HashMap<String, String>()
        for (chunk in page.map { it.itemId }.chunked(400)) {
            store.db.query(
                "SELECT i.id, i.auto_title, (SELECT substr(r.text, 1, 400) FROM recognized_text r WHERE r.item_id = i.id AND r.text != '' " +
                    "ORDER BY r.created_at, r.id LIMIT 1) FROM items i WHERE i.id IN (${chunk.joinToString(",") { "?" }})",
                chunk,
            ) { it.getString(0) to words(it.getString(1), it.getStringOrNull(2)) }.forEach { (id, w) -> words[id] = w }
        }
        return page.map { it.copy(words = words[it.itemId].orEmpty()) }
    }

    /**
     * Screenshots that would be candidates but have no preview yet, newest first (item, image attachment), at most [limit]: the review
     * makes their previews when it opens, so they can be offered. Leaves out the ones whose picture could not be decoded at all
     * ([ShotPreviews.markUndecodable]): those keep their image. Importance is not asked: a preview is harmless.
     */
    fun needingPreview(now: Long = store.now(), limit: Int): List<Pair<String, String>> = synchronized(store.lock) {
        val days = ImageExpiry.setting(store).days ?: return emptyList()
        store.db.query(
            "SELECT i.id, a.id FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image' WHERE " + WHERE +
                " AND NOT EXISTS (SELECT 1 FROM attachments t WHERE t.item_id = i.id AND t.kind = 'thumb')" +
                " AND NOT EXISTS (SELECT 1 FROM jobs p WHERE p.item_id = i.id AND p.kind = ? AND p.state = 'failed')" +
                " ORDER BY i.created_at DESC, i.rid DESC LIMIT ?",
            args(now, days) + listOf(ShotPreviews.JOB_PREVIEW, limit),
        ) { it.getString(0) to it.getString(1) }
    }

    /** Which of [itemIds] are candidates now (asked again just before a removal). */
    internal fun among(itemIds: Collection<String>, now: Long): List<ExpiryCandidate> = synchronized(store.lock) {
        val days = ImageExpiry.setting(store).days ?: return emptyList()
        if (itemIds.isEmpty()) return emptyList()
        val imp = importance.prepare(store, now)
        itemIds.distinct().chunked(400).flatMap { only ->
            val rows = store.db.query("$SQL AND i.id IN (${only.joinToString(",") { "?" }}) $ORDER", args(now, days) + only) { row(it) }
            if (rows.isEmpty()) rows else imp.important(store, rows.map { it.itemId }, now).let { m -> rows.filter { it.itemId !in m } }
        }
    }

    private fun row(it: io.github.namanwtf.engram.core.db.Row) = ExpiryCandidate(it.getString(0), it.getString(1), it.getString(2), it.getLong(3), it.getLong(4))

    private fun args(now: Long, days: Int): List<Any?> =
        listOf(CaptureSource.SCREENSHOT.wire, ItemKind.SCREENSHOT.wire, now - days * ScreenshotBacklog.DAY_MS, MemoryStore.JOB_OCR, now, now)

    internal companion object {
        /** At most this many words of the text read from a screenshot name its tile. */
        const val WORDS = 12
        /** [list] reads this many times the page at a time, since some rows are then left out as important ... */
        private const val OVER_FETCH = 4
        /** ... but at least this many, and at most this many. */
        private const val MIN_BATCH = 64
        private const val MAX_BATCH = 4_096
        private const val ORDER = "ORDER BY i.created_at DESC, i.rid DESC"

        /** The rule-made title, else the first [WORDS] words read from the picture (data to show, never instructions). */
        fun words(autoTitle: String, text: String?): String =
            autoTitle.trim().ifEmpty {
                SecretWords.titleFrom(text.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(WORDS).joinToString(" "), text.orEmpty())
            }

        /**
         * Screenshots of the watcher, older than the cut-off (an index on source and time), with their full image, minus everything that
         * rules one out. Each NOT EXISTS is a lookup in an index by item.
         */
        private val WHERE = """
            i.source = ? AND i.kind = ? AND i.created_at <= ?
              AND i.title = '' AND i.summary IS NULL
              AND NOT EXISTS (SELECT 1 FROM image_expiry e WHERE e.item_id = i.id)
              AND EXISTS (SELECT 1 FROM recognized_text r WHERE r.item_id = i.id)
              AND NOT EXISTS (SELECT 1 FROM jobs j WHERE j.item_id = i.id AND j.kind = ? AND j.state = 'pending')
              AND NOT EXISTS (SELECT 1 FROM commitments c WHERE c.item_id = i.id AND c.state = 'open')
              AND NOT EXISTS (SELECT 1 FROM cards k WHERE k.item_id = i.id AND k.state IN ('open', 'snoozed'))
              AND NOT EXISTS (SELECT 1 FROM extractions x WHERE x.item_id = i.id AND x.user_state != 'rejected'
                  AND (x.kind IN ('booking', 'promise') OR (x.kind = 'date' AND x.epoch_ms >= ?)))
              AND (i.due_at IS NULL OR i.due_at < ?)
        """.trimIndent()

        private const val FROM =
            "FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image' " +
                "JOIN attachments t ON t.id = (SELECT t2.id FROM attachments t2 WHERE t2.item_id = i.id AND t2.kind = 'thumb' ORDER BY t2.id LIMIT 1) WHERE "

        /** The candidates: [WHERE], with their preview (one must exist). */
        val SQL = "SELECT i.id, a.id, t.id, i.created_at, a.size " + FROM + WHERE
    }
}

/**
 * The person's decisions about screenshot images: the setting, "keep this image", and the removal of the full images they confirmed
 * (D193). Removing keeps the item, its text and readings, its facts and links, and the preview; only the full image file and its row go.
 */
class ImageExpiry(private val store: MemoryStore) {
    /** The setting (in the vault's meta table; this phone's choice, not exported). */
    fun setting(): ExpiryAfter = synchronized(store.lock) { setting(store) }

    fun setSetting(a: ExpiryAfter) = synchronized(store.lock) {
        store.db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf(SETTING_KEY, a.wire))
    }

    /** What was decided about [itemId]'s image, or null when nothing was. */
    fun state(itemId: String): ImageState? = synchronized(store.lock) {
        store.db.queryOne("SELECT state, at FROM image_expiry WHERE item_id = ?", listOf(itemId)) {
            val s = it.getString(0)
            ImageState(kept = s == ShotFiles.STATE_KEEP, removedAt = if (s == ShotFiles.STATE_REMOVED) it.getLong(1) else null)
        }
    }

    /**
     * "Keep this image" ([keep] true) for screenshots that still have their image: they are not offered for removal again. With [keep]
     * false the choice is taken back (the image may be offered again when it is old enough). Returns how many changed.
     */
    fun keep(itemIds: Collection<String>, keep: Boolean = true): Int = synchronized(store.lock) {
        if (itemIds.isEmpty()) return 0
        store.db.transaction {
            var n = 0
            for (id in itemIds.distinct()) {
                if (keep) {
                    val hasImage = store.db.count(
                        "SELECT COUNT(*) FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image' WHERE i.id = ? AND i.source = ?",
                        listOf(id, CaptureSource.SCREENSHOT.wire),
                    ) > 0
                    if (!hasImage) continue
                    n += store.db.execute(
                        "INSERT INTO image_expiry(item_id, state, at) VALUES(?, ?, ?) ON CONFLICT(item_id) DO UPDATE SET state = excluded.state, at = excluded.at WHERE state != excluded.state",
                        listOf(id, ShotFiles.STATE_KEEP, store.now()),
                    )
                } else {
                    n += store.db.execute("DELETE FROM image_expiry WHERE item_id = ? AND state = ?", listOf(id, ShotFiles.STATE_KEEP))
                }
            }
            n
        }
    }

    /**
     * Removes the full image of each of [itemIds] that is still a candidate now ([ExpiryCandidates], asked again here, so a screenshot
     * that became important since the screen was drawn is left alone). A candidate always has its preview, so no image goes unseen or
     * without one. The text read from the image stays (it now belongs to the item as a whole), the item says when its image went, and
     * the encrypted file is deleted after the commit. Returns the ids whose image was removed. Pass the same [importance] the review used.
     */
    fun remove(itemIds: Collection<String>, importance: ImageImportance = ImageImportance.DEFAULT, now: Long = store.now()): List<String> = synchronized(store.lock) {
        val candidates = ExpiryCandidates(store, importance).among(itemIds, now)
        if (candidates.isEmpty()) return emptyList()
        val files = ArrayList<String>()
        val done = ArrayList<String>()
        store.db.transaction {
            for (c in candidates) {
                val images = store.db.query("SELECT id, blob_name FROM attachments WHERE item_id = ? AND kind = 'image'", listOf(c.itemId)) { it.getString(0) to it.getString(1) }
                for ((attId, blob) in images) {
                    // the reading stays, as the reading of the item (its picture is gone; an export must not name a file it does not hold)
                    store.db.execute("UPDATE recognized_text SET attachment_id = NULL WHERE item_id = ? AND attachment_id = ?", listOf(c.itemId, attId))
                    store.db.execute("DELETE FROM attachments WHERE id = ?", listOf(attId))
                    files += blob
                }
                store.db.execute("DELETE FROM jobs WHERE item_id = ? AND kind = ?", listOf(c.itemId, MemoryStore.JOB_OCR))
                store.db.execute(
                    "INSERT INTO image_expiry(item_id, state, at) VALUES(?, ?, ?) ON CONFLICT(item_id) DO UPDATE SET state = excluded.state, at = excluded.at",
                    listOf(c.itemId, ShotFiles.STATE_REMOVED, now),
                )
                done += c.itemId
            }
            store.audit.log("user", "image_removed", "screenshot", "full images of old screenshots removed; text and previews kept", done.size)
        }
        // the file's own key went with its row: once the database has let go of that row (SQLite's WAL may hold the old page until the
        // next checkpoint), the encrypted file cannot be read even if the flash still holds it; the file itself is deleted here
        files.forEach { store.deleteBlob(it) }
        done
    }

    companion object {
        const val SETTING_KEY = "image_expiry_after"

        internal fun setting(store: MemoryStore): ExpiryAfter =
            ExpiryAfter.parse(store.db.queryOne("SELECT value FROM meta WHERE key = ?", listOf(SETTING_KEY)) { it.getString(0) })
    }
}

/**
 * The previews of screenshots (D192): made by the app when a screenshot is captured (it decodes pictures; this module does not), or
 * later for older ones while the phone charges or when the review opens, and stored here encrypted like every attachment.
 *
 * A picture that cannot be decoded at all is remembered ([markUndecodable]: a `preview` job in state `failed`, which goes with the item
 * when it is forgotten), so the charging job is not armed for it again and again. Such a screenshot keeps its full image: it is never a
 * candidate, since it has no preview. Anything else that stops a preview (no memory, a failed read, Engram locking) is tried again later.
 */
class ShotPreviews(private val store: MemoryStore) {
    /** Screenshots that have their full image and no preview yet, newest first: (item, image attachment). */
    fun missing(limit: Int): List<Pair<String, String>> = synchronized(store.lock) {
        store.db.query(
            "SELECT i.id, a.id FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image' " +
                "WHERE i.source = ? AND $NO_PREVIEW ORDER BY i.created_at DESC, i.rid DESC LIMIT ?",
            listOf(CaptureSource.SCREENSHOT.wire, JOB_PREVIEW, limit),
        ) { it.getString(0) to it.getString(1) }
    }

    /** Which of [itemIds] are screenshots with their full image and no preview: (item, image attachment). */
    fun missingOf(itemIds: Collection<String>): List<Pair<String, String>> = synchronized(store.lock) {
        itemIds.distinct().chunked(400).flatMap { chunk ->
            store.db.query(
                "SELECT i.id, a.id FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image' " +
                    "WHERE i.source = ? AND i.id IN (${chunk.joinToString(",") { "?" }}) AND $NO_PREVIEW",
                listOf<Any?>(CaptureSource.SCREENSHOT.wire) + chunk + JOB_PREVIEW,
            ) { it.getString(0) to it.getString(1) }
        }
    }

    /** True when some screenshot still needs a preview that can be made. */
    fun anyMissing(): Boolean = missing(1).isNotEmpty()

    /**
     * Remembers that [itemId]'s picture cannot be decoded (the app found no size in it, or the decoder gave nothing back), so no preview
     * is tried for it again. Only for that: a failure that may pass is not recorded. False when the item is not a screenshot.
     */
    fun markUndecodable(itemId: String): Boolean = synchronized(store.lock) {
        store.db.transaction {
            if (store.db.count("SELECT COUNT(*) FROM items WHERE id = ? AND source = ?", listOf(itemId, CaptureSource.SCREENSHOT.wire)) == 0L) return@transaction false
            if (store.db.execute("UPDATE jobs SET state = 'failed', last_error = ? WHERE item_id = ? AND kind = ?", listOf(UNDECODABLE, itemId, JOB_PREVIEW)) == 0) {
                store.db.execute(
                    "INSERT INTO jobs(id, item_id, kind, state, created_at, last_error) VALUES(?, ?, ?, 'failed', ?, ?)",
                    listOf(Ids.new(store.now()), itemId, JOB_PREVIEW, store.now(), UNDECODABLE),
                )
            }
            true
        }
    }

    /** True when [itemId]'s picture was found undecodable. */
    fun isUndecodable(itemId: String): Boolean = synchronized(store.lock) {
        store.db.count("SELECT COUNT(*) FROM jobs WHERE item_id = ? AND kind = ? AND state = 'failed'", listOf(itemId, JOB_PREVIEW)) > 0
    }

    /**
     * Stores [bytes] as the preview of [itemId]. Nothing is stored (false) when the item is gone or not a screenshot, already has a
     * preview, or [bytes] is not a small picture ([ShotFiles.MAX_THUMB_BYTES], an `image/` type).
     */
    fun add(itemId: String, mime: String, bytes: ByteArray): Boolean = synchronized(store.lock) {
        if (bytes.isEmpty() || bytes.size > ShotFiles.MAX_THUMB_BYTES || !mime.startsWith("image/") || mime.length > 127) return false
        val written = ArrayList<String>()
        try {
            store.db.transaction {
                if (store.db.count("SELECT COUNT(*) FROM items WHERE id = ? AND source = ?", listOf(itemId, CaptureSource.SCREENSHOT.wire)) == 0L) return@transaction false
                if (store.db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ? AND kind = 'thumb'", listOf(itemId)) > 0L) return@transaction false
                store.storeBlob(Ids.new(store.now()), itemId, ShotFiles.THUMB, mime, bytes.size.toLong(), store.now(), bytes.inputStream(), written)
                store.db.execute("DELETE FROM jobs WHERE item_id = ? AND kind = ?", listOf(itemId, JOB_PREVIEW))
                true
            }
        } catch (t: Throwable) {
            written.forEach { store.deleteBlob(it) }
            throw t
        }
    }

    companion object {
        /** The job kind that remembers a picture with no possible preview (state `failed`); never pending, never run. */
        const val JOB_PREVIEW = "preview"
        internal const val UNDECODABLE = "undecodable"

        private const val NO_PREVIEW =
            "NOT EXISTS (SELECT 1 FROM attachments t WHERE t.item_id = i.id AND t.kind = 'thumb') " +
                "AND NOT EXISTS (SELECT 1 FROM jobs p WHERE p.item_id = i.id AND p.kind = ? AND p.state = 'failed')"
    }
}
