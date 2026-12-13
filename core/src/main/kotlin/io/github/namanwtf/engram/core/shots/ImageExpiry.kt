package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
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
 * Program part 6 ("What matters to me", its ranker) plugs in here: pass its importance to [ExpiryCandidates] (and to [ImageExpiry.remove]),
 * or combine it with [DEFAULT] through [plus]. Until then [DEFAULT] is [PeopleImportance]; it knows no goals.
 */
fun interface ImageImportance {
    fun important(store: MemoryStore, itemIds: List<String>, now: Long): Set<String>

    /** What either one says matters. */
    operator fun plus(other: ImageImportance): ImageImportance = ImageImportance { s, ids, now -> important(s, ids, now) + other.important(s, ids, now) }

    companion object {
        val DEFAULT: ImageImportance = PeopleImportance()
        val NONE: ImageImportance = ImageImportance { _, _, _ -> emptySet() }

        /** The items in [ids], as importance: the app's own marks (a reminder the person set on an item). */
        fun items(ids: () -> Set<String>): ImageImportance = ImageImportance { _, candidates, _ -> ids().let { mine -> candidates.filter { it in mine }.toSet() } }
    }
}

/**
 * The simple default until part 6's ranker exists: a screenshot matters when it names an important person. A person is important when
 * the person named, renamed or confirmed them (their entity's state is not `auto`), or when at least [minItems] different captures of
 * the last [windowDays] days name them (someone the person deals with often). A link the person rejected does not count.
 */
class PeopleImportance(private val minItems: Int = 10, private val windowDays: Int = 90) : ImageImportance {
    override fun important(store: MemoryStore, itemIds: List<String>, now: Long): Set<String> {
        if (itemIds.isEmpty()) return emptySet()
        val db = store.db
        val people = HashSet<String>()
        db.query("SELECT id FROM entities WHERE type = 'person' AND user_state IN ('confirmed', 'corrected')") { it.getString(0) }.forEach(people::add)
        // from the items of the window (an index on created_at) to their links: not a scan of every link ever made
        db.query(
            "SELECT l.dst_id FROM items i JOIN links l ON l.src_type = 'item' AND l.src_id = i.id " +
                "WHERE i.created_at >= ? AND l.dst_type = 'entity' AND l.rel = 'mentions' AND l.user_state != 'rejected' GROUP BY l.dst_id HAVING COUNT(DISTINCT i.id) >= ?",
            listOf(now - windowDays * ScreenshotBacklog.DAY_MS, minItems),
        ) { it.getString(0) }.forEach(people::add)
        if (people.isEmpty()) return emptySet()
        val rejected = db.query("SELECT id FROM entities WHERE user_state = 'rejected'") { it.getString(0) }.toSet()
        people.removeAll(rejected)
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

/** A screenshot whose full image may go: its item, the image file, its preview (null until one is made) and when it was taken. */
data class ExpiryCandidate(val itemId: String, val imageId: String, val thumbId: String?, val createdAt: Long, val imageBytes: Long)

/** What the person decided about a screenshot's image: [kept], or [removedAt] (when the full image went). */
data class ImageState(val kept: Boolean, val removedAt: Long?)

/**
 * Old screenshots whose full image the person may not need (D190, D191). A screenshot is a candidate when all of these hold:
 *
 * - it came from the screenshot watcher (source and kind `screenshot`), not a picture the person shared or added (D194);
 * - it was taken at least the setting's days ago ([ExpiryAfter], 30 by default), and the setting is not "never";
 * - its full image is still there, and the person has not chosen to keep it;
 * - its text has been read (a reading is stored, even an empty one): an image whose text was never read is the only copy of what it says;
 * - it has no open loop (an open promise, an open or snoozed card: a reply owed, a follow-up, a trip), no booking and no promise found
 *   in it (unless the person rejected the fact), no date from now on, and no due time from now on;
 * - it does not matter for another reason ([ImageImportance]: an important person, part 6's ranker, a reminder the person set).
 *
 * Candidates are never removed by themselves: they are offered on "Old screenshots you may not need", and the person confirms.
 */
class ExpiryCandidates(private val store: MemoryStore, private val importance: ImageImportance = ImageImportance.DEFAULT) {
    /** How many there are now. **The night review (program part 5) calls this**: "23 old screenshots can go", linking to the review. */
    fun count(now: Long = store.now()): Int = synchronized(store.lock) { eligible(now, null).size }

    /** Up to [limit] of them, newest first. */
    fun list(now: Long = store.now(), limit: Int = Int.MAX_VALUE): List<ExpiryCandidate> = synchronized(store.lock) {
        val all = eligible(now, null)
        all.take(limit)
    }

    /** Which of [itemIds] are candidates now (asked again just before a removal). */
    internal fun among(itemIds: Collection<String>, now: Long): List<ExpiryCandidate> = synchronized(store.lock) {
        if (itemIds.isEmpty()) emptyList() else itemIds.distinct().chunked(400).flatMap { eligible(now, it) }
    }

    private fun eligible(now: Long, only: List<String>?): List<ExpiryCandidate> {
        val days = ImageExpiry.setting(store).days ?: return emptyList()
        val rows = store.db.query(SQL + (if (only != null) " AND i.id IN (${only.joinToString(",") { "?" }})" else "") + " ORDER BY i.created_at DESC, i.rid DESC",
            listOf<Any?>(CaptureSource.SCREENSHOT.wire, ItemKind.SCREENSHOT.wire, now - days * ScreenshotBacklog.DAY_MS, MemoryStore.JOB_OCR, now, now) + only.orEmpty(),
        ) { ExpiryCandidate(it.getString(0), it.getString(1), it.getStringOrNull(2), it.getLong(3), it.getLong(4)) }
        if (rows.isEmpty()) return rows
        val matters = importance.important(store, rows.map { it.itemId }, now)
        return rows.filter { it.itemId !in matters }
    }

    internal companion object {
        /**
         * Screenshots of the watcher, older than the cut-off (an index on source and time), with their full image and their preview, minus
         * everything that rules one out. Each NOT EXISTS is a lookup in an index by item.
         */
        val SQL = """
            SELECT i.id, a.id, (SELECT t.id FROM attachments t WHERE t.item_id = i.id AND t.kind = 'thumb' LIMIT 1), i.created_at, a.size
            FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image'
            WHERE i.source = ? AND i.kind = ? AND i.created_at <= ?
              AND NOT EXISTS (SELECT 1 FROM image_expiry e WHERE e.item_id = i.id)
              AND EXISTS (SELECT 1 FROM recognized_text r WHERE r.item_id = i.id)
              AND NOT EXISTS (SELECT 1 FROM jobs j WHERE j.item_id = i.id AND j.kind = ? AND j.state = 'pending')
              AND NOT EXISTS (SELECT 1 FROM commitments c WHERE c.item_id = i.id AND c.state = 'open')
              AND NOT EXISTS (SELECT 1 FROM cards k WHERE k.item_id = i.id AND k.state IN ('open', 'snoozed'))
              AND NOT EXISTS (SELECT 1 FROM extractions x WHERE x.item_id = i.id AND x.user_state != 'rejected'
                  AND (x.kind IN ('booking', 'promise') OR (x.kind = 'date' AND x.epoch_ms >= ?)))
              AND (i.due_at IS NULL OR i.due_at < ?)
        """.trimIndent()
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
     * that became important since the screen was drawn is left alone). Only images that have a preview are removed, unless the app could
     * not make one because the image cannot be decoded at all ([noPreviewPossible]). The text read from the image stays (it now belongs
     * to the item as a whole), the item says when its image went, and the encrypted file is deleted after the commit. Returns the ids
     * whose image was removed.
     */
    fun remove(itemIds: Collection<String>, importance: ImageImportance = ImageImportance.DEFAULT, noPreviewPossible: Set<String> = emptySet(), now: Long = store.now()): List<String> = synchronized(store.lock) {
        val candidates = ExpiryCandidates(store, importance).among(itemIds, now).filter { it.thumbId != null || it.itemId in noPreviewPossible }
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
        // the file key went with its row (secure delete): the encrypted file can no longer be read even before it is gone from the flash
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
 * later for older ones while the phone charges, and stored here encrypted like every attachment.
 */
class ShotPreviews(private val store: MemoryStore) {
    /** Screenshots that have their full image and no preview yet, newest first: (item, image attachment). */
    fun missing(limit: Int): List<Pair<String, String>> = synchronized(store.lock) {
        store.db.query(
            "SELECT i.id, a.id FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image' " +
                "WHERE i.source = ? AND NOT EXISTS (SELECT 1 FROM attachments t WHERE t.item_id = i.id AND t.kind = 'thumb') " +
                "ORDER BY i.created_at DESC, i.rid DESC LIMIT ?",
            listOf(CaptureSource.SCREENSHOT.wire, limit),
        ) { it.getString(0) to it.getString(1) }
    }

    /** Which of [itemIds] are screenshots with their full image and no preview: (item, image attachment). */
    fun missingOf(itemIds: Collection<String>): List<Pair<String, String>> = synchronized(store.lock) {
        itemIds.distinct().chunked(400).flatMap { chunk ->
            store.db.query(
                "SELECT i.id, a.id FROM items i JOIN attachments a ON a.item_id = i.id AND a.kind = 'image' " +
                    "WHERE i.source = ? AND i.id IN (${chunk.joinToString(",") { "?" }}) " +
                    "AND NOT EXISTS (SELECT 1 FROM attachments t WHERE t.item_id = i.id AND t.kind = 'thumb')",
                listOf<Any?>(CaptureSource.SCREENSHOT.wire) + chunk,
            ) { it.getString(0) to it.getString(1) }
        }
    }

    /** True when some screenshot still needs a preview. */
    fun anyMissing(): Boolean = missing(1).isNotEmpty()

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
                true
            }
        } catch (t: Throwable) {
            written.forEach { store.deleteBlob(it) }
            throw t
        }
    }
}
