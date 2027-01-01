package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.Row
import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionKind
import io.github.namanwtf.engram.core.extract.Extractor
import io.github.namanwtf.engram.core.extract.PromiseAttrs
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.search.Text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * People, organisations, places and the links between them and the items that mention them. Every link keeps where it came from
 * (item, extraction, how) and how sure we are. A user's confirm, correct or reject sticks: it survives re-extraction.
 */
class Graph(private val db: SqlDb, private val now: () -> Long) {
    private val json = Json

    // ---- entities -------------------------------------------------------------------------------------------------------

    /** Finds or creates the entity for a name. Returns null when the user has rejected it as not-a-thing. */
    fun resolve(type: String, name: String): String? {
        val norm = Text.normName(name)
        if (norm.isEmpty()) return null
        db.queryOne("SELECT id, user_state FROM entities WHERE type = ? AND norm = ?", listOf(type, norm)) { it.getString(0) to it.getString(1) }?.let {
            return if (it.second == UserState.REJECTED.wire) null else it.first
        }
        db.queryOne(
            "SELECT e.id, e.user_state FROM entity_aliases a JOIN entities e ON e.id = a.entity_id WHERE e.type = ? AND a.alias_norm = ?",
            listOf(type, norm),
        ) { it.getString(0) to it.getString(1) }?.let { return if (it.second == UserState.REJECTED.wire) null else it.first }
        // a bare first name that exactly one known person starts with ("Asha" -> "Asha Sharma")
        if (type == "person" && !norm.contains(' ')) {
            val candidates = db.query("SELECT id FROM entities WHERE type = 'person' AND user_state != 'rejected' AND norm LIKE ?", listOf("$norm %")) { it.getString(0) }
            if (candidates.size == 1) return candidates[0]
        }
        val id = Ids.new(now())
        db.execute("INSERT INTO entities(id, type, name, norm, created_at) VALUES(?,?,?,?,?)", listOf(id, type, name.trim(), norm, now()))
        return id
    }

    /**
     * The entity a name already stands for, without making one: its own name, then an alias, then (for a person, with [firstName]) a bare
     * first name that exactly one known person starts with. Null when there is none, or the person said it is not a thing.
     */
    fun find(type: String, name: String, firstName: Boolean = true): String? {
        val norm = Text.normName(name)
        if (norm.isEmpty()) return null
        db.queryOne("SELECT id, user_state FROM entities WHERE type = ? AND norm = ?", listOf(type, norm)) { it.getString(0) to it.getString(1) }?.let {
            return if (it.second == UserState.REJECTED.wire) null else it.first
        }
        db.queryOne(
            "SELECT e.id, e.user_state FROM entity_aliases a JOIN entities e ON e.id = a.entity_id WHERE e.type = ? AND a.alias_norm = ?",
            listOf(type, norm),
        ) { it.getString(0) to it.getString(1) }?.let { return if (it.second == UserState.REJECTED.wire) null else it.first }
        if (firstName && type == "person" && !norm.contains(' ')) {
            val candidates = db.query("SELECT id FROM entities WHERE type = 'person' AND user_state != 'rejected' AND norm LIKE ?", listOf("$norm %")) { it.getString(0) }
            if (candidates.size == 1) return candidates[0]
        }
        return null
    }

    /**
     * "This memory is about someone else" (a wrong merge, or a first name that went to the wrong person): the mention of [entityId] by
     * [itemId] moves to the person called [name] (found, or made for it). The old link is kept, rejected, so analysing the item again does
     * not bring it back, and the new one is marked `how = user:split` (`user:split:sender` when the mention moved was the sender, so a reply
 * owed follows the sender and never a person the memory only mentions), with the old link's confidence and extraction id (none for a
 * sender; a later analysis replaces that extraction, and the correction stays). Promises of that
     * memory to or from the old person follow. When [name] was an alias of the old person, it stops being one. Returns the person the
     * mention went to, or null when there was nothing to move.
     */
    fun splitMention(entityId: String, itemId: String, name: String): String? {
        val norm = Text.normName(name)
        if (norm.isEmpty()) return null
        val from = db.queryOne("SELECT type, norm FROM entities WHERE id = ?", listOf(entityId)) { it.getString(0) to it.getString(1) } ?: return null
        if (from.second == norm) return null
        val olds = db.query(
            "SELECT id, confidence, extraction_id, how FROM links WHERE src_type = 'item' AND src_id = ? AND rel = 'mentions' AND dst_type = 'entity' AND dst_id = ? AND user_state != 'rejected'",
            listOf(itemId, entityId),
        ) { listOf(it.getString(0), it.getDouble(1), it.getStringOrNull(2), it.getString(3)) }
        val oldRow = olds.firstOrNull() ?: return null
        val old = Triple(oldRow[0] as String, oldRow[1] as Double, oldRow[2] as String?)
        // the sender moved stays the sender (a reply owed follows them); any other mention moved is only a mention
        val how = if (oldRow[3] == "sender" || oldRow[3] == HOW_SPLIT_SENDER) HOW_SPLIT_SENDER else HOW_SPLIT
        db.execute("DELETE FROM entity_aliases WHERE entity_id = ? AND alias_norm = ?", listOf(entityId, norm))
        val target = (find(from.first, name, firstName = false)?.takeIf { it != entityId }) ?: run {
            db.queryOne("SELECT id FROM entities WHERE type = ? AND norm = ?", listOf(from.first, norm)) { it.getString(0) }
                ?.also { db.execute("UPDATE entities SET user_state = 'confirmed' WHERE id = ?", listOf(it)) }
                ?: Ids.new(now()).also { db.execute("INSERT INTO entities(id, type, name, norm, created_at, user_state) VALUES(?,?,?,?,?,'confirmed')", listOf(it, from.first, name.trim(), norm, now())) }
        }
        db.execute("UPDATE links SET user_state = 'rejected' WHERE id = ?", listOf(old.first))
        val existing = db.queryOne(
            "SELECT id FROM links WHERE src_type = 'item' AND src_id = ? AND rel = 'mentions' AND dst_type = 'entity' AND dst_id = ?", listOf(itemId, target),
        ) { it.getString(0) }
        if (existing != null) {
            db.execute("UPDATE links SET user_state = 'corrected' WHERE id = ?", listOf(existing))
            if (how == HOW_SPLIT_SENDER) db.execute("UPDATE links SET how = ? WHERE id = ? AND how != 'sender'", listOf(how, existing))
        } else db.execute(
            "INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, extraction_id, how, created_at, user_state) VALUES(?,?,?,?,?,?,?,?,?,?,?,'corrected')",
            listOf(Ids.new(now()), "item", itemId, "mentions", "entity", target, old.second, itemId, old.third, how, now()),
        )
        db.execute("UPDATE commitments SET entity_id = ?, user_state = 'corrected' WHERE item_id = ? AND entity_id = ?", listOf(target, itemId, entityId))
        return target
    }

    /** Records that [itemId] mentions the named entity. */
    fun mention(itemId: String, type: String, name: String, confidence: Float, extractionId: String?, how: String) {
        // a call or a stay never names an entity (D142), whoever asks: the graph is shared by every item and reaches other apps
        if (isLocalOnlyItem(itemId)) return
        val entityId = resolve(type, name) ?: return
        val existing = db.queryOne(
            "SELECT id, user_state, confidence FROM links WHERE src_type = 'item' AND src_id = ? AND rel = 'mentions' AND dst_type = 'entity' AND dst_id = ?",
            listOf(itemId, entityId),
        ) { Triple(it.getString(0), it.getString(1), it.getDouble(2)) }
        if (existing != null) {
            if (existing.second == UserState.AUTO.wire && confidence > existing.third) {
                db.execute("UPDATE links SET confidence = ? WHERE id = ?", listOf(confidence.toDouble(), existing.first))
            }
            return
        }
        db.execute(
            "INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, extraction_id, how, created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
            listOf(Ids.new(now()), "item", itemId, "mentions", "entity", entityId, confidence.toDouble(), itemId, extractionId, how, now()),
        )
    }

    private fun isLocalOnlyItem(itemId: String): Boolean =
        db.count("SELECT COUNT(*) FROM items WHERE id = ? AND NOT ${LocalOnly.SQL_SHAREABLE}", listOf(itemId)) > 0

    fun peopleOf(itemId: String): List<String> = db.query(
        "SELECT e.name FROM links l JOIN entities e ON e.id = l.dst_id WHERE l.src_type = 'item' AND l.src_id = ? AND l.rel = 'mentions' " +
            "AND e.type = 'person' AND l.user_state != 'rejected' AND e.user_state != 'rejected' ORDER BY l.confidence DESC, e.name",
        listOf(itemId),
    ) { it.getString(0) }

    fun entities(type: EntityType? = null, limit: Int = 500): List<Entity> {
        val where = if (type != null) "WHERE e.type = ? AND e.user_state != 'rejected'" else "WHERE e.user_state != 'rejected'"
        return db.query(
            "SELECT e.id, e.type, e.name, e.user_state, (SELECT COUNT(*) FROM links l WHERE l.dst_type = 'entity' AND l.dst_id = e.id AND l.rel = 'mentions' AND l.user_state != 'rejected') AS n " +
                "FROM entities e $where ORDER BY n DESC, e.name LIMIT ?",
            if (type != null) listOf(type.wire, limit) else listOf(limit),
        ) { Entity(it.getString(0), EntityType.parse(it.getString(1)), it.getString(2), aliases(it.getString(0)), UserState.parse(it.getString(3)), it.getInt(4)) }
    }

    fun entity(id: String): Entity? = db.query(
        "SELECT e.id, e.type, e.name, e.user_state, (SELECT COUNT(*) FROM links l WHERE l.dst_type = 'entity' AND l.dst_id = e.id AND l.user_state != 'rejected') FROM entities e WHERE e.id = ? AND e.user_state != 'rejected'",
        listOf(id),
    ) { Entity(it.getString(0), EntityType.parse(it.getString(1)), it.getString(2), aliases(it.getString(0)), UserState.parse(it.getString(3)), it.getInt(4)) }.firstOrNull()

    fun aliases(entityId: String): List<String> = db.query("SELECT alias_norm FROM entity_aliases WHERE entity_id = ? ORDER BY alias_norm", listOf(entityId)) { it.getString(0) }

    fun itemsOf(entityId: String, limit: Int = 100): List<String> = db.query(
        "SELECT i.id FROM links l JOIN items i ON i.id = l.src_id WHERE l.dst_type = 'entity' AND l.dst_id = ? AND l.rel = 'mentions' AND l.src_type = 'item' " +
            "AND l.user_state != 'rejected' AND i.state != 'archived' ORDER BY i.created_at DESC LIMIT ?",
        listOf(entityId, limit),
    ) { it.getString(0) }

    // ---- where a note appears (D430): read only ---------------------------------------------------------------------------

    /**
     * How many notes each of [entityIds] appears in (D430), for the Note screen's "Appears in": the notes the person can open (not
     * archived; a call or a stay is never linked, D142), by a link nobody cut, to an entity nobody rejected. A sensitive note counts:
     * a number says nothing of what is in it, and it is among the notes a search for the name finds. An id with none is left out.
     */
    fun noteCounts(entityIds: Collection<String>): Map<String, Int> {
        val ids = entityIds.distinct()
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<String, Int>()
        for (chunk in ids.chunked(400)) { // far below the limit on the number of SQL variables
            db.query(
                "SELECT l.dst_id, COUNT(DISTINCT l.src_id) FROM links l JOIN entities e ON e.id = l.dst_id " +
                    "WHERE l.src_type = 'item' AND l.rel = 'mentions' AND l.dst_type = 'entity' AND l.user_state != 'rejected' AND e.user_state != 'rejected' " +
                    "AND l.dst_id IN (${chunk.joinToString(",") { "?" }}) " +
                    "AND l.src_id IN (SELECT id FROM items WHERE state != 'archived' AND ${LocalOnly.SQL_SHAREABLE}) GROUP BY l.dst_id",
                chunk,
            ) { it.getString(0) to it.getInt(1) }.forEach { (id, n) -> out[id] = n }
        }
        return out
    }

    /**
     * The newest notes, at most [limit], that share a person, place, organisation or project with [itemId] (D430), each with the
     * entities they share, for "Related notes". Only links nobody cut, on both sides, to entities nobody rejected; never [itemId]
     * itself, an archived note, a call or a stay, or a **sensitive** note: a sensitive note is shown where the person looks for it
     * (Memory, search, its own page), never offered beside another note.
     */
    fun relatedNotes(itemId: String, limit: Int = 5): List<RelatedNote> {
        if (limit <= 0) return emptyList()
        return db.query(
            "SELECT i.id, group_concat(DISTINCT l2.dst_id) FROM links l1 " +
                "JOIN entities e ON e.id = l1.dst_id AND e.user_state != 'rejected' " +
                "JOIN links l2 ON l2.dst_id = l1.dst_id AND l2.dst_type = 'entity' AND l2.src_type = 'item' AND l2.rel = 'mentions' " +
                "AND l2.user_state != 'rejected' AND l2.src_id != l1.src_id " +
                "JOIN items i ON i.id = l2.src_id " +
                "WHERE l1.src_type = 'item' AND l1.src_id = ? AND l1.rel = 'mentions' AND l1.dst_type = 'entity' AND l1.user_state != 'rejected' " +
                "AND i.state != 'archived' AND i.sensitivity != '${Sensitivity.SENSITIVE.wire}' " +
                "AND i.id IN (SELECT id FROM items WHERE ${LocalOnly.SQL_SHAREABLE}) " +
                "GROUP BY i.id ORDER BY i.created_at DESC, i.rid DESC LIMIT ?",
            listOf(itemId, limit),
        ) { RelatedNote(it.getString(0), it.getString(1).split(',').filter { s -> s.isNotEmpty() }.sorted()) }
    }

    // ---- note-to-note links (D453): the person links one note to another --------------------------------------------------

    /**
     * The person links [fromItemId] to [toItemId] — a deliberate `item --links_to--> item` edge in the generic [links] table. It is
     * directional: the other note shows this one as a backlink ([backlinks]) with nothing to do on its side. Returns false and writes
     * nothing when the two are the same note, either is missing, or either is local-only (a call or a stay is never linked, D142).
     * The edge is the person's own (`how = user:link`, `user_state = confirmed`), so re-analysis of the text never cuts it, and the
     * table's `UNIQUE(src,rel,dst)` makes a repeat link a no-op. Re-linking one the person had removed brings it back.
     *
     * Call with the store's lock held (the UI does, through `ItemModel.change { }`): the check-then-insert is not itself synchronised,
     * so two unsynchronised calls for the same pair could both see no row and the second `INSERT` would hit the `UNIQUE` constraint —
     * the same convention every other writer here follows ([mention], [splitMention]).
     */
    fun linkNotes(fromItemId: String, toItemId: String): Boolean {
        if (fromItemId == toItemId) return false
        if (isLocalOnlyItem(fromItemId) || isLocalOnlyItem(toItemId)) return false
        if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(fromItemId)) == 0L) return false
        if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(toItemId)) == 0L) return false
        val existing = db.queryOne(
            "SELECT id, user_state FROM links WHERE src_type = 'item' AND src_id = ? AND rel = ? AND dst_type = 'item' AND dst_id = ?",
            listOf(fromItemId, REL_LINKS_TO, toItemId),
        ) { it.getString(0) to it.getString(1) }
        if (existing != null) {
            if (existing.second == UserState.REJECTED.wire) db.execute("UPDATE links SET user_state = 'confirmed' WHERE id = ?", listOf(existing.first))
            return true
        }
        db.execute(
            "INSERT INTO links(id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, extraction_id, how, created_at, user_state) VALUES(?,?,?,?,?,?,?,?,?,?,?,'confirmed')",
            listOf(Ids.new(now()), "item", fromItemId, REL_LINKS_TO, "item", toItemId, 1.0, fromItemId, null, HOW_USER_LINK, now()),
        )
        return true
    }

    /** Removes the note-to-note link the person made from [fromItemId] to [toItemId] (the row, not a tombstone: they can link them again). */
    fun unlinkNotes(fromItemId: String, toItemId: String) {
        db.execute("DELETE FROM links WHERE src_type = 'item' AND src_id = ? AND rel = ? AND dst_type = 'item' AND dst_id = ?", listOf(fromItemId, REL_LINKS_TO, toItemId))
    }

    /** The notes [itemId] links out to (D453), the most recently linked first; each a note the person can still open (not archived). */
    fun outLinks(itemId: String, limit: Int = 50): List<String> = db.query(
        "SELECT i.id FROM links l JOIN items i ON i.id = l.dst_id WHERE l.src_type = 'item' AND l.src_id = ? AND l.rel = ? AND l.dst_type = 'item' " +
            "AND l.user_state != 'rejected' AND i.state != 'archived' ORDER BY l.created_at DESC, l.rowid DESC LIMIT ?",
        listOf(itemId, REL_LINKS_TO, limit),
    ) { it.getString(0) }

    /** The notes that link to [itemId] — its backlinks (D453), the most recently linked first; each a note the person can still open. */
    fun backlinks(itemId: String, limit: Int = 50): List<String> = db.query(
        "SELECT i.id FROM links l JOIN items i ON i.id = l.src_id WHERE l.dst_type = 'item' AND l.dst_id = ? AND l.rel = ? AND l.src_type = 'item' " +
            "AND l.user_state != 'rejected' AND i.state != 'archived' ORDER BY l.created_at DESC, l.rowid DESC LIMIT ?",
        listOf(itemId, REL_LINKS_TO, limit),
    ) { it.getString(0) }

    /**
     * The whole note-to-note graph (D453) for the graph view: every link the person made, as a directed edge [NoteEdge] from one note
     * to another, with both ends still a note the person can open (not archived; shareable — a call or a stay is never linked, D142,
     * so neither end is ever one). [NoteGraph.nodes] are the distinct notes that take part in a link, newest-linked first; a note nobody
     * linked is not interconnected and is left out, so the view draws only the web itself. Capped at [limit] edges (the most recently
     * linked), so a very tangled memory still builds fast; the UI resolves each node's title through the store's own item read.
     */
    fun noteGraph(limit: Int = 2000): NoteGraph {
        val edges = db.query(
            "SELECT l.src_id, l.dst_id FROM links l WHERE l.src_type = 'item' AND l.dst_type = 'item' AND l.rel = ? AND l.user_state != 'rejected' " +
                "AND l.src_id IN (SELECT id FROM items WHERE state != 'archived' AND ${LocalOnly.SQL_SHAREABLE}) " +
                "AND l.dst_id IN (SELECT id FROM items WHERE state != 'archived' AND ${LocalOnly.SQL_SHAREABLE}) " +
                "ORDER BY l.created_at DESC, l.rowid DESC LIMIT ?",
            listOf(REL_LINKS_TO, limit),
        ) { NoteEdge(it.getString(0), it.getString(1)) }
        val nodes = LinkedHashSet<String>()
        for (e in edges) { nodes.add(e.from); nodes.add(e.to) }
        return NoteGraph(nodes.toList(), edges)
    }

    /** Entities whose name or alias matches a word or phrase of the query (used to boost search). */
    fun matchQuery(query: String): List<String> {
        val toks = Text.tokens(query)
        if (toks.isEmpty()) return emptyList()
        val candidates = (toks + (0 until toks.size - 1).map { toks[it] + " " + toks[it + 1] }).distinct()
        val out = LinkedHashSet<String>()
        for (c in candidates) {
            db.query("SELECT id FROM entities WHERE user_state != 'rejected' AND (norm = ? OR norm LIKE ?)", listOf(c, "$c %")) { it.getString(0) }.forEach { out.add(it) }
            db.query("SELECT entity_id FROM entity_aliases WHERE alias_norm = ?", listOf(c)) { it.getString(0) }.forEach { out.add(it) }
        }
        return out.toList()
    }

    // ---- the user's corrections -----------------------------------------------------------------------------------------

    fun renameEntity(id: String, newName: String) {
        val norm = Text.normName(newName)
        if (norm.isEmpty()) return
        val old = db.queryOne("SELECT norm FROM entities WHERE id = ?", listOf(id)) { it.getString(0) } ?: return
        val other = db.queryOne("SELECT id FROM entities WHERE type = (SELECT type FROM entities WHERE id = ?) AND norm = ? AND id != ?", listOf(id, norm, id)) { it.getString(0) }
        if (other != null) { mergeEntities(other, id); return }
        db.execute("UPDATE entities SET name = ?, norm = ?, user_state = 'corrected' WHERE id = ?", listOf(newName.trim(), norm, id))
        db.execute("INSERT OR IGNORE INTO entity_aliases(entity_id, alias_norm) VALUES(?,?)", listOf(id, old))
    }

    /** Moves everything of [drop] onto [keep]: "Asha" and "Asha S." were the same person. */
    fun mergeEntities(keep: String, drop: String) {
        if (keep == drop) return
        val dropNorm = db.queryOne("SELECT norm FROM entities WHERE id = ?", listOf(drop)) { it.getString(0) }
        // a memory moved from one to the other (a split) and back by this merge: the link the person made wins over the one they rejected
        db.execute(
            "DELETE FROM links WHERE dst_type = 'entity' AND dst_id = ? AND user_state = 'rejected' AND EXISTS (SELECT 1 FROM links d WHERE d.src_type = links.src_type " +
                "AND d.src_id = links.src_id AND d.rel = links.rel AND d.dst_type = 'entity' AND d.dst_id = ? AND d.user_state != 'rejected')",
            listOf(keep, drop),
        )
        db.execute("DELETE FROM links WHERE dst_type = 'entity' AND dst_id = ? AND EXISTS (SELECT 1 FROM links k WHERE k.src_type = links.src_type AND k.src_id = links.src_id AND k.rel = links.rel AND k.dst_type = 'entity' AND k.dst_id = ?)", listOf(drop, keep))
        db.execute("UPDATE links SET dst_id = ? WHERE dst_type = 'entity' AND dst_id = ?", listOf(keep, drop))
        db.execute("UPDATE commitments SET entity_id = ? WHERE entity_id = ?", listOf(keep, drop))
        db.execute("INSERT OR IGNORE INTO entity_aliases(entity_id, alias_norm) SELECT ?, alias_norm FROM entity_aliases WHERE entity_id = ?", listOf(keep, drop))
        if (dropNorm != null) db.execute("INSERT OR IGNORE INTO entity_aliases(entity_id, alias_norm) VALUES(?,?)", listOf(keep, dropNorm))
        db.execute("DELETE FROM entity_aliases WHERE entity_id = ?", listOf(drop))
        db.execute("DELETE FROM entities WHERE id = ?", listOf(drop))
        db.execute("UPDATE entities SET user_state = 'corrected' WHERE id = ?", listOf(keep))
        // what the person said about either of them (important, work or personal) now says it about the one kept
        db.execute("UPDATE matters SET entity_id = ? WHERE entity_id = ?", listOf(keep, drop))
    }

    /** "This is not a person": the entity is hidden and never recreated by extraction. */
    fun rejectEntity(id: String) {
        db.execute("UPDATE entities SET user_state = 'rejected' WHERE id = ?", listOf(id))
    }

    fun confirmEntity(id: String) { db.execute("UPDATE entities SET user_state = 'confirmed' WHERE id = ?", listOf(id)) }

    fun setLinkState(linkId: String, state: UserState) { db.execute("UPDATE links SET user_state = ? WHERE id = ?", listOf(state.wire, linkId)) }

    fun setExtractionState(id: String, state: UserState) { db.execute("UPDATE extractions SET user_state = ? WHERE id = ?", listOf(state.wire, id)) }

    fun setCommitmentState(id: String, state: String) { db.execute("UPDATE commitments SET state = ? WHERE id = ?", listOf(state, id)) }

    // ---- extractions, links, commitments of an item ---------------------------------------------------------------------

    fun extractionsOf(itemId: String): List<StoredExtraction> = db.query(
        "SELECT id, item_id, kind, value, span_start, span_end, confidence, extractor, epoch_ms, attrs, user_state FROM extractions WHERE item_id = ? ORDER BY span_start",
        listOf(itemId),
    ) {
        StoredExtraction(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4), it.getInt(5), it.getDouble(6).toFloat(), it.getString(7), it.getLongOrNull(8), attrs(it.getString(9)), UserState.parse(it.getString(10)))
    }

    fun linksOf(itemId: String): List<Link> = db.query(
        "SELECT id, src_type, src_id, rel, dst_type, dst_id, confidence, item_id, extraction_id, how, user_state FROM links WHERE item_id = ? OR (src_type = 'item' AND src_id = ?)",
        listOf(itemId, itemId),
    ) { Link(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getString(5), it.getDouble(6).toFloat(), it.getStringOrNull(7), it.getStringOrNull(8), it.getString(9), UserState.parse(it.getString(10))) }

    fun commitments(openOnly: Boolean = true, itemId: String? = null): List<Commitment> {
        val where = ArrayList<String>(); val args = ArrayList<Any?>()
        if (openOnly) where += "c.state = 'open' AND c.user_state != 'rejected'"
        if (itemId != null) { where += "c.item_id = ?"; args += itemId }
        return db.query(
            "SELECT c.id, c.item_id, c.direction, c.entity_id, c.what, c.due_at, c.state, c.confidence, c.user_state, c.created_at, ${CommitmentFacts.DAY_ONLY}, c.origin " +
                "FROM commitments c ${CommitmentFacts.JOIN} ${if (where.isEmpty()) "" else "WHERE " + where.joinToString(" AND ")} ORDER BY COALESCE(c.due_at, 9223372036854775807), c.created_at",
            args,
        ) { Commitment(it.getString(0), it.getString(1), it.getString(2), it.getStringOrNull(3), it.getString(4), it.getLongOrNull(5), it.getString(6), it.getDouble(7).toFloat(), UserState.parse(it.getString(8)), it.getLong(9), it.getInt(10) == 1, CommitmentOrigin.parse(it.getString(11))) }
    }

    /**
     * Stores what the extractor found and rebuilds the graph edges and commitments that came from it, keeping the user's corrections.
     * What is found again keeps its id: an extraction with the same kind, value and start, and a promise with the same direction and
     * words (the anchors the Restorer uses), so a card keyed by them (`follow_up:<commitment>`, `travel:<extraction>`) keeps the state
     * the person gave it when the text is analysed again (new rules, an edit, read text).
     */
    fun replaceExtractions(item: Item, found: List<Extraction>, extractor: Extractor, ruleTodos: () -> List<RuleTodo> = { emptyList() }) {
        val how = "extractor:${extractor.id}@${extractor.version}"
        val oldExtractions = idsBy(
            "SELECT id, kind, value, span_start FROM extractions WHERE item_id = ? AND user_state = 'auto' AND extractor LIKE 'extractor:%' ORDER BY created_at, id", item.id,
        ) { "${it.getString(1)}\n${it.getString(2)}\n${it.getInt(3)}" }
        // the rules' ticked-off to-dos as they are now, with the kind of fact each came from, while those facts are still stored
        val ticked = db.query(
            "SELECT c.id, c.extraction_id, c.direction, c.entity_id, c.what, c.due_at, c.state, c.confidence, c.created_at, x.kind " +
                "FROM commitments c ${CommitmentFacts.JOIN} WHERE c.item_id = ? AND c.origin = 'rules' AND c.user_state = 'auto' AND c.state != 'open'",
            listOf(item.id),
        ) { r -> TickedRow(r.getString(0), r.getStringOrNull(1), r.getString(2), r.getStringOrNull(3), r.getString(4), r.getLongOrNull(5), r.getString(6), r.getDouble(7), r.getLong(8), r.getStringOrNull(9)) }
        val oldCommitments = OldCommitments(
            idsBy("SELECT id, direction, what FROM commitments WHERE item_id = ? AND $RULES_OWN ORDER BY created_at, id", item.id) {
                "${it.getString(1)}\n${it.getString(2)}"
            },
            db.query("SELECT extraction_id, id, state FROM commitments WHERE item_id = ? AND $RULES_OWN AND extraction_id IS NOT NULL ORDER BY created_at, id", listOf(item.id)) {
                it.getString(0) to (it.getString(1) to it.getString(2))
            }.toMap(),
        )
        // only what the rules found: facts the source stated (a calendar event's time and place) stay
        db.execute("DELETE FROM extractions WHERE item_id = ? AND user_state = 'auto' AND extractor LIKE 'extractor:%'", listOf(item.id))
        db.execute("DELETE FROM links WHERE item_id = ? AND user_state = 'auto' AND how LIKE 'extractor:%'", listOf(item.id))
        // a promise the user already ticked off stays done when the text is analysed again
        val finished = db.query("SELECT direction, what, state FROM commitments WHERE item_id = ? AND $RULES_OWN AND state != 'open'", listOf(item.id)) { Triple(it.getString(0), it.getString(1), it.getString(2)) }
        // only the rules' own rows (D392): Atom's to-dos and every row the person wrote, edited or judged stay as they are
        db.execute("DELETE FROM commitments WHERE item_id = ? AND $RULES_OWN", listOf(item.id))
        val rejected = db.query("SELECT kind, value, span_start FROM extractions WHERE item_id = ? AND user_state = 'rejected'", listOf(item.id)) { Triple(it.getString(0), it.getString(1), it.getInt(2)) }.toSet()
        val stored = ArrayList<Pair<String, Extraction>>()
        val secretText = SecretWords.speaksOfSecret(AnalysedText.of(item))
        for (e in found) {
            if (Triple(e.kind.name.lowercase(), e.value, e.start) in rejected) continue
            val id = oldExtractions["${e.kind.name.lowercase()}\n${e.value}\n${e.start}"]?.removeFirstOrNull() ?: Ids.new(now())
            db.execute(
                "INSERT INTO extractions(id, item_id, kind, value, span_start, span_end, confidence, extractor, epoch_ms, attrs, created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                listOf(id, item.id, e.kind.name.lowercase(), e.value, e.start, e.end, e.confidence.toDouble(), how, e.epochMs, JsonObject(e.attrs.mapValues { JsonPrimitive(it.value) }).toString(), now()),
            )
            stored += id to e
        }
        for ((id, e) in stored) {
            when (e.kind) {
                ExtractionKind.PERSON -> if (e.confidence >= personFloor(item.source)) mention(item.id, "person", e.value, e.confidence, id, how)
                ExtractionKind.ORG -> if (e.confidence >= 0.6f) mention(item.id, "org", e.value, e.confidence, id, how)
                ExtractionKind.PLACE -> if (e.confidence >= 0.6f) mention(item.id, "place", e.value, e.confidence, id, how)
                ExtractionKind.PROMISE -> if (e.confidence >= 0.5f) addCommitment(item, id, e, stored.map { it.second }, oldCommitments, secretText)
                else -> {}
            }
        }
        // the rules' other to-dos (D314), from the facts as now stored, beside the promises: they keep their ids and ticks the same way
        for (t in ruleTodos()) addRuleTodo(item, t, oldCommitments)
        for ((dir, what, state) in finished) db.execute("UPDATE commitments SET state = ? WHERE item_id = ? AND direction = ? AND what = ? AND state = 'open' AND $RULES_OWN", listOf(state, item.id, dir, what))
        keepTicked(item, ticked)
        // a to-do of Atom's that the rules now find too gives way to the rules' one, which has the fact, its due and its "Why"
        db.execute(
            "DELETE FROM commitments WHERE item_id = ? AND origin = 'atom' AND user_state = 'auto' AND state = 'open' AND lower(what) IN " +
                "(SELECT lower(what) FROM commitments WHERE item_id = ? AND $RULES_OWN)",
            listOf(item.id, item.id),
        )
        relinkJudged(item, stored, secretText)
    }

    /**
     * A promise the person judged keeps the fact it came from when that fact is found again under a new id: a restore makes every
     * fact again (D92), and an edit that moves the promise in the text gives its fact a new place. Each judged commitment whose fact is
     * gone is tied to a promise found now on the same item with the same direction and words, one each. One that matches none stays
     * as it is: of no known kind, a task only, never a follow-up (`CommitmentFacts.PROMISE_OR_HAND`).
     */
    private fun relinkJudged(item: Item, stored: List<Pair<String, Extraction>>, secretText: Boolean) {
        val lost = db.query(
            "SELECT c.id, c.direction, c.what FROM commitments c WHERE c.item_id = ? AND c.user_state NOT IN ('auto', 'kept') AND c.extraction_id IS NOT NULL " +
                "AND NOT EXISTS (SELECT 1 FROM extractions x WHERE x.id = c.extraction_id) ORDER BY c.created_at, c.id",
            listOf(item.id),
        ) { Triple(it.getString(0), it.getString(1), it.getString(2)) }
        if (lost.isEmpty()) return
        val free = HashMap<String, ArrayDeque<String>>()
        for ((id, e) in stored) {
            if (e.kind != ExtractionKind.PROMISE) continue
            val direction = if (e.attrs[PromiseAttrs.WHO] != "them") "mine" else "theirs"
            val inUse = db.count("SELECT COUNT(*) FROM commitments WHERE extraction_id = ?", listOf(id)) > 0
            if (inUse) continue
            // a judged row keeps the words it was stored with: the promise's own (before D411) or without the code (since), one queue
            val raw = e.attrs[PromiseAttrs.WHAT] ?: e.value
            val words = promiseWords(item, e, secretText)
            val q = free["$direction\n$words"] ?: free["$direction\n$raw"] ?: ArrayDeque()
            q.addLast(id)
            free["$direction\n$words"] = q; free["$direction\n$raw"] = q
        }
        for ((cid, direction, what) in lost) {
            val fact = free["$direction\n$what"]?.removeFirstOrNull() ?: continue
            db.execute("UPDATE commitments SET extraction_id = ? WHERE id = ?", listOf(fact, cid))
        }
    }

    /** The ids of rows of one item, in order, grouped by [anchor]: each is given back once to what is found again. */
    private fun idsBy(sql: String, itemId: String, anchor: (Row) -> String): HashMap<String, ArrayDeque<String>> {
        val out = HashMap<String, ArrayDeque<String>>()
        for ((k, id) in db.query(sql, listOf(itemId)) { anchor(it) to it.getString(0) }) out.getOrPut(k) { ArrayDeque() }.addLast(id)
        return out
    }

    /**
     * The rules' commitments of an item before it is analysed again, to give each found again its id and its tick back: by the fact it
     * came from (a fact found again keeps its id), else by its direction and words.
     */
    private class OldCommitments(private val byWords: HashMap<String, ArrayDeque<String>>, private val byFact: Map<String, Pair<String, String>>) {
        private val taken = HashSet<String>()

        /** The id for a commitment from [factId] with these words, and the state it had ("done", "dropped") when it was not open. */
        fun take(direction: String, what: String, factId: String): Pair<String?, String?> {
            byFact[factId]?.takeIf { it.first !in taken }?.let { (id, state) ->
                taken += id; byWords["$direction\n$what"]?.remove(id)
                return id to state.takeIf { it != "open" }
            }
            val q = byWords["$direction\n$what"] ?: return null to null
            while (q.isNotEmpty()) { val id = q.removeFirst(); if (taken.add(id)) return id to null }
            return null to null
        }
    }

    /** A ticked-off commitment of the rules' as it was before the item was analysed again; [factKind] null when its fact is not stored. */
    private class TickedRow(
        val id: String, val extractionId: String?, val direction: String, val entityId: String?, val what: String, val dueAt: Long?,
        val state: String, val confidence: Double, val createdAt: Long, val factKind: String?,
    )

    /**
     * A rules' to-do that is not a promise (D314) and that the person ticked off stays as it was when no rule makes it again: since
     * D418 none does, and the tick is the person's. Put back with its id, words, due and tick, unless a commitment of the item has its
     * id or its words now (a promise made again keeps its tick by its fact or its words, above).
     */
    private fun keepTicked(item: Item, ticked: List<TickedRow>) {
        for (t in ticked) {
            if (t.direction != "mine" || t.factKind == "promise") continue
            if (db.count(
                    "SELECT COUNT(*) FROM commitments WHERE id = ? OR (item_id = ? AND direction = ? AND lower(what) = lower(?))",
                    listOf(t.id, item.id, t.direction, t.what),
                ) > 0) continue
            db.execute(
                "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, state, confidence, created_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                listOf(t.id, item.id, t.extractionId, t.direction, t.entityId, t.what, t.dueAt, t.state, t.confidence, t.createdAt),
            )
        }
    }

    /**
     * A promise's words as stored, and so as shown on Home and on a card: without a code or a secret's value
     * when the item's text speaks of a secret ([secretText]), "Share the OTP with you", not "... 482913 ..." (D411).
     */
    private fun promiseWords(item: Item, e: Extraction, secretText: Boolean): String =
        SecretWords.shown(e.attrs[PromiseAttrs.WHAT] ?: e.value, secretText, AnalysedText.of(item))

    /** The words [what] of one of [item]'s promises as they are stored ([promiseWords]): to find the to-do the promise made. */
    fun storedPromiseWords(item: Item, what: String): String =
        AnalysedText.of(item).let { text -> SecretWords.shown(what, SecretWords.speaksOfSecret(text), text) }

    /**
     * The words of the item's to-dos made by the rules or by Atom, never the person's, with the codes taken out (D411): run by every
     * remake of the item's gist, so to-dos stored before [io.github.namanwtf.engram.core.extract.GistRules.VERSION] 3 lose theirs too.
     */
    internal fun hideCodesInTodos(item: Item) {
        val text = AnalysedText.of(item)
        val secretText = SecretWords.speaksOfSecret(text)
        val rows = db.query("SELECT id, what FROM commitments WHERE item_id = ? AND user_state = 'auto'", listOf(item.id)) { it.getString(0) to it.getString(1) }
        for ((id, what) in rows) {
            val shown = SecretWords.shown(what, secretText, text)
            if (shown != what) db.execute("UPDATE commitments SET what = ? WHERE id = ?", listOf(shown, id))
        }
    }

    private fun addCommitment(item: Item, extractionId: String, e: Extraction, all: List<Extraction>, old: OldCommitments, secretText: Boolean) {
        val mine = e.attrs[PromiseAttrs.WHO] != "them"
        val entityId = if (mine) {
            // who the user promised it to: the nearest person named in the same text, else the person they were writing to
            val near = all.filter { it.kind == ExtractionKind.PERSON && it.confidence >= 0.6f }.minByOrNull { kotlin.math.abs(it.start - e.start) }
            near?.let { resolve("person", it.value) } ?: item.sender?.let { resolve("person", it) }
        } else item.sender?.let { resolve("person", it) }
        val direction = if (mine) "mine" else "theirs"
        val what = promiseWords(item, e, secretText)
        // a promise the person already judged (moved to another person, said is not one, put in their own words: D282) is not made a
        // second time beside it; a fact found again keeps its id, so a reworded one is known by the fact it came from
        if (db.count(
                "SELECT COUNT(*) FROM commitments WHERE item_id = ? AND user_state != 'auto' AND ((direction = ? AND what = ?) OR extraction_id = ?)",
                listOf(item.id, direction, what, extractionId),
            ) > 0) return
        val (oldId, state) = old.take(direction, what, extractionId)
        val id = oldId ?: Ids.new(now())
        db.execute(
            "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, confidence, created_at) VALUES(?,?,?,?,?,?,?,?,?)",
            listOf(id, item.id, extractionId, direction, entityId, what, e.attrs[PromiseAttrs.DUE]?.toLongOrNull(), e.confidence.toDouble(), now()),
        )
        // ticked off before, known by its fact: still ticked off, whatever its words are now
        if (state != null) setCommitmentState(id, state)
    }

    /**
     * A to-do the rules found that is not a promise (pay, renew, a code to use, web check-in, leave for ...): one of the person's own
     * ("mine"), tied to the fact it came from. Not made when the person already judged one tied to that fact (put it in their own words,
     * said it is not a to-do) or one with the same words, nor beside an open promise with the same words.
     */
    private fun addRuleTodo(item: Item, t: RuleTodo, old: OldCommitments) {
        // judged already: by its fact, its words, or (a reworded one whose fact moved in an edit) its due, when the person reworded or
        // deleted one due then; a hand-written to-do has no due and never blocks one
        if (db.count(
                "SELECT COUNT(*) FROM commitments WHERE item_id = ? AND direction = 'mine' AND (" +
                    "(user_state != 'auto' AND (what = ? OR extraction_id = ?)) OR " +
                    "(user_state IN ('corrected', 'rejected') AND due_at IS NOT NULL AND due_at = ?) OR " +
                    "($RULES_OWN AND what = ?) OR " +
                    // one of Atom's with these words that the person ticked off or deleted: not made again beside it
                    "(origin = 'atom' AND state != 'open' AND lower(what) = lower(?)))",
                listOf(item.id, t.what, t.extractionId, t.dueAt, t.what, t.what),
            ) > 0) return
        val (oldId, state) = old.take("mine", t.what, t.extractionId)
        val id = oldId ?: Ids.new(now())
        db.execute(
            "INSERT INTO commitments(id, item_id, extraction_id, direction, entity_id, what, due_at, confidence, created_at) VALUES(?,?,?,'mine',NULL,?,?,?,?)",
            listOf(id, item.id, t.extractionId, t.what, t.dueAt, t.confidence.toDouble(), now()),
        )
        if (state != null) setCommitmentState(id, state)
    }

    /** Removes entities nothing links to any more (a rejected one stays: it is what stops the same wrong name coming back). */
    fun collectOrphans() {
        db.execute(
            "DELETE FROM entity_aliases WHERE entity_id IN (SELECT id FROM entities WHERE user_state != 'rejected' AND id NOT IN (SELECT dst_id FROM links WHERE dst_type = 'entity') AND id NOT IN (SELECT entity_id FROM commitments WHERE entity_id IS NOT NULL))",
        )
        db.execute(
            "DELETE FROM entities WHERE user_state != 'rejected' AND id NOT IN (SELECT dst_id FROM links WHERE dst_type = 'entity') AND id NOT IN (SELECT entity_id FROM commitments WHERE entity_id IS NOT NULL)",
        )
    }

    /**
     * The lowest confidence a PERSON extraction needs to reach the people graph, by where the note came from. A bare capitalised word in the
     * middle of a line is the weakest person cue (0.6); from text the person wrote or a message they had, that weak guess is worth keeping,
     * but screen text, photos and shared or clipped web pages ([NOISY_SOURCES]) are full of headings, UI labels, product names and words the
     * OCR cut off mid-word ("Decembe", "Marketi") that look exactly like a bare name, so there a person needs a real cue ("from X", "Hi X,",
     * "@x", "X:", "Dr. X", "X said"), which the cue rules score at 0.75 and up. The sender a message or calendar event names comes in through
     * [mention] directly, not here, so this never drops a known sender.
     */
    private fun personFloor(source: CaptureSource): Float = if (source in NOISY_SOURCES) 0.75f else 0.6f

    companion object {
        /** Sources whose text is mostly not the person's own prose, so a bare capitalised word there is too weak to be a person ([personFloor]). */
        private val NOISY_SOURCES = setOf(
            CaptureSource.SCREENSHOT, CaptureSource.CAMERA, CaptureSource.SHARE, CaptureSource.CLIPBOARD, CaptureSource.LINK, CaptureSource.NOTIFICATION,
        )

        /** The `how` of a link the person moved to another person ([splitMention]). */
        const val HOW_SPLIT = "user:split"
        /** A split of the memory's sender (D184): the person it moved to is now who sent it. */
        const val HOW_SPLIT_SENDER = "user:split:sender"
        /** The `rel` of a note the person linked to another note (D453): `item --links_to--> item`, directional, a backlink on the other side. */
        const val REL_LINKS_TO = "links_to"
        /** The `how` of a note-to-note link: the person made it by hand, so re-extraction (which touches only `extractor:%` rows) never cuts it. */
        const val HOW_USER_LINK = "user:link"
    }

    private fun attrs(s: String): Map<String, String> = try {
        json.parseToJsonElement(s).jsonObject.mapValues { it.value.jsonPrimitive.content }
    } catch (_: Exception) { emptyMap() }
}

/** A to-do the rules found that is not a promise (D314), to be stored as a commitment of the person's own, tied to [extractionId]. */
data class RuleTodo(val what: String, val dueAt: Long?, val confidence: Float, val extractionId: String)

/**
 * What a commitment's fact says about it, in SQL over a commitment `c` joined with [JOIN] (the facts' attributes are stored as compact
 * JSON, `{"precision":"day"}`).
 */
internal object CommitmentFacts {
    const val JOIN = "LEFT JOIN extractions x ON x.id = c.extraction_id"

    /**
     * A promise found in the text, or a to-do written by hand: not one of the rules' other to-dos (pay, renew, a code, check in, leave;
     * D314), which are shown as tasks only, never as a follow-up card or an open loop ("You said you would ..."). Written by hand is
     * the user state `kept` (or a row that never had a fact), not a fact that is missing: a corrected rule to-do whose fact has since
     * gone is of no known kind, and is a task only.
     */
    const val PROMISE_OR_HAND = "(c.user_state = 'kept' OR c.extraction_id IS NULL OR x.kind = 'promise')"

    /**
     * 1 when the due names a day and no time (D315): a promise whose due was said as a day ("tomorrow", "by Friday"), or a deadline's
     * date said as a day ("due on 18 Dec"). Such a due is the day's local midnight, and due until that day is over.
     */
    const val DAY_ONLY = "(CASE WHEN c.due_at IS NOT NULL AND ((x.kind = 'promise' AND x.attrs LIKE '%\"duePrecision\":\"day\"%') " +
        "OR (x.kind = 'date' AND x.attrs LIKE '%\"precision\":\"day\"%')) THEN 1 ELSE 0 END)"
}

/**
 * The rows of `commitments` the rules may write over (D392): their own, untouched. Not Atom's (origin `atom`), not the person's (origin
 * `person`), and not any row the person judged (`user_state` other than `auto`), whatever its origin: a row corrected under schema 9
 * still says `rules`.
 */
private const val RULES_OWN = "origin = 'rules' AND user_state = 'auto'"

/** A note that shares something with another (D430): its id, and the ids of the entities they share. */
data class RelatedNote(val itemId: String, val sharedEntityIds: List<String>)

/** One directed note-to-note link (D453) for the graph view: [from] `--links_to-->` [to], both note ids the person can open. */
data class NoteEdge(val from: String, val to: String)

/** The note-to-note graph (D453): the notes that take part in a link ([nodes]) and the directed links between them ([edges]). */
data class NoteGraph(val nodes: List<String>, val edges: List<NoteEdge>)
