package io.github.namanwtf.engram.core.matters

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.SecretWords
import io.github.namanwtf.engram.core.model.AnalysedText
import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * "What matters to me" (D170 to D174), kept in the encrypted database: the people the person marked important, their goals, their work
 * and personal labels (table `matters`), and their taps on "Not important" and "More like this" (table `feedback`). Every read and write
 * runs under the store's lock. Forgetting an item takes its taps; forgetting a person takes the person's rows and the taps about them
 * (see [io.github.namanwtf.engram.core.store.Forgetter]); all of it is in the export.
 */
class Matters internal constructor(private val store: MemoryStore) {
    private val db get() = store.db

    /** How many taps are kept ([MAX_FEEDBACK]); a test sets a small one. */
    internal var maxFeedback: Int = MAX_FEEDBACK

    /**
     * Whether "What matters to me" is switched on (an extra of the app, D301; on unless the app says otherwise). While off it has no
     * effect: [context] knows no people, goals or taps (the ranking falls back to due time, kind and recency), [workLabels] says nothing
     * is work, and [record] keeps no tap. What is stored stays, in exports and backups, until it is forgotten.
     */
    @Volatile var enabled: Boolean = true

    // ---- people ------------------------------------------------------------------------------------------------------------

    /** The important people, oldest first, each with every name that means them. */
    fun importantPeople(): List<ImportantPerson> = synchronized(store.lock) {
        val rows = db.query("SELECT id, target, name, entity_id FROM matters WHERE kind = ? ORDER BY created_at, rowid", listOf(KIND_PERSON)) {
            arrayOf(it.getString(0), it.getString(1), it.getString(2), it.getStringOrNull(3))
        }
        val seen = HashSet<String>()
        rows.mapNotNull { (id, norm, name, entityId) ->
            val e = entityId?.let { store.graph.entity(it) }
            // two rows that came to mean the same person (a merge) are one
            if (e != null && !seen.add(e.id)) return@mapNotNull null
            ImportantPerson(id!!, e?.name ?: name!!, e?.id, namesOf(norm!!, e?.id))
        }
    }

    /**
     * Marks a person important: one Engram knows ([entityId]), or a typed [name], which is matched to a person Engram knows when one has
     * that name. Returns the row's id (the same one when they are already on the list), or null for an empty name or a full list.
     */
    fun addPerson(name: String, entityId: String? = null): String? = synchronized(store.lock) {
        val who = person(name, entityId) ?: return null
        db.queryOne("SELECT id FROM matters WHERE kind = ? AND (target = ? OR (? IS NOT NULL AND entity_id = ?))", listOf(KIND_PERSON, who.norm, who.entityId, who.entityId)) { it.getString(0) }
            ?.let { return it }
        if (db.count("SELECT COUNT(*) FROM matters WHERE kind = ?", listOf(KIND_PERSON)) >= MAX_PEOPLE) return null
        insert(KIND_PERSON, who.norm, who.name, "", who.entityId, null)
    }

    /** Takes a person off the important list; the returned row puts them back ([putBack], the Undo right after). */
    fun removePerson(id: String): Removed? = synchronized(store.lock) {
        val row = rowOf(id, KIND_PERSON) ?: return null
        db.execute("DELETE FROM matters WHERE id = ? AND kind = ?", listOf(id, KIND_PERSON))
        Removed(row, emptyList())
    }

    // ---- goals -------------------------------------------------------------------------------------------------------------

    fun goals(): List<Goal> = synchronized(store.lock) {
        db.query("SELECT id, name, ends_at, created_at FROM matters WHERE kind = ? ORDER BY created_at, rowid", listOf(KIND_GOAL)) {
            Goal(it.getString(0), it.getString(1), it.getLongOrNull(2), it.getLong(3))
        }
    }

    /** A goal or theme in the person's words, with an optional end ([endsAt], the last moment it counts). Null for an empty text or a full list. */
    fun addGoal(text: String, endsAt: Long? = null): String? = synchronized(store.lock) {
        val clean = clean(text, MAX_GOAL_CHARS) ?: return null
        if (db.count("SELECT COUNT(*) FROM matters WHERE kind = ?", listOf(KIND_GOAL)) >= MAX_GOALS) return null
        val id = Ids.new(store.now())
        db.execute(
            "INSERT INTO matters(id, kind, target, name, value, entity_id, ends_at, created_at, updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
            listOf(id, KIND_GOAL, id, clean, "", null, endsAt, store.now(), store.now()),
        )
        id
    }

    fun updateGoal(id: String, text: String, endsAt: Long?): Boolean = synchronized(store.lock) {
        val clean = clean(text, MAX_GOAL_CHARS) ?: return false
        db.execute("UPDATE matters SET name = ?, ends_at = ?, updated_at = ? WHERE id = ? AND kind = ?", listOf(clean, endsAt, store.now(), id, KIND_GOAL)) > 0
    }

    /** Removes a goal, and with it what the taps learned about it. The returned row puts both back ([putBack]). */
    fun removeGoal(id: String): Removed? = synchronized(store.lock) {
        val row = rowOf(id, KIND_GOAL) ?: return null
        val taps = db.query("SELECT id FROM feedback WHERE goal_id = ?", listOf(id)) { it.getString(0) }
        db.transaction {
            db.execute("DELETE FROM matters WHERE id = ? AND kind = ?", listOf(id, KIND_GOAL))
            db.execute("UPDATE feedback SET goal_id = NULL WHERE goal_id = ?", listOf(id))
        }
        Removed(row, taps)
    }

    /**
     * Puts back what [removePerson] or [removeGoal] took (Undo). A person who was forgotten meanwhile comes back by name only, the taps
     * that were forgotten meanwhile stay gone, and nothing is doubled when the same thing was added again.
     */
    fun putBack(r: Removed) = synchronized(store.lock) {
        val v = r.row.toMutableList()
        if (v[5] != null && store.graph.entity(v[5] as String) == null) v[5] = null
        db.transaction {
            val n = db.execute("INSERT OR IGNORE INTO matters(id, kind, target, name, value, entity_id, ends_at, created_at, updated_at) VALUES(?,?,?,?,?,?,?,?,?)", v)
            if (n > 0) for (t in r.taps) db.execute("UPDATE feedback SET goal_id = ? WHERE id = ? AND goal_id IS NULL", listOf(v[0], t))
        }
        Unit
    }

    private fun rowOf(id: String, kind: String): List<Any?>? =
        db.queryOne("SELECT id, kind, target, name, value, entity_id, ends_at, created_at, updated_at FROM matters WHERE id = ? AND kind = ?", listOf(id, kind)) {
            listOf(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getStringOrNull(5), it.getLongOrNull(6), it.getLong(7), it.getLong(8))
        }

    // ---- work and personal -------------------------------------------------------------------------------------------------

    fun labels(): List<LabelEntry> = synchronized(store.lock) {
        db.query("SELECT id, target, name, value, entity_id FROM matters WHERE kind = ? ORDER BY name", listOf(KIND_LABEL)) {
            val target = it.getString(1)
            val label = Label.parse(it.getString(3)) ?: return@query null
            when {
                target.startsWith(LabelTarget.APP.prefix) -> LabelEntry(it.getString(0), LabelTarget.APP, target.removePrefix(LabelTarget.APP.prefix), it.getString(2), label, null)
                target.startsWith(LabelTarget.PERSON.prefix) -> {
                    val e = it.getStringOrNull(4)?.let { id -> store.graph.entity(id) }
                    LabelEntry(it.getString(0), LabelTarget.PERSON, target.removePrefix(LabelTarget.PERSON.prefix), e?.name ?: it.getString(2), label, e?.id)
                }
                target.startsWith(LabelTarget.ITEM.prefix) -> LabelEntry(it.getString(0), LabelTarget.ITEM, target.removePrefix(LabelTarget.ITEM.prefix), "", label, null)
                else -> null
            }
        }.filterNotNull()
    }

    /** Labels an app (by package) work or personal; null removes the label. */
    fun setAppLabel(pkg: String, label: Label?) = synchronized(store.lock) {
        val key = pkg.trim().takeIf { it.isNotEmpty() && it.length <= MemoryStore.MAX_NAME_CHARS } ?: return
        setLabel(LabelTarget.APP.prefix + key, key, null, label)
    }

    /** Labels a person (one Engram knows, or a typed name) work or personal; null removes the label. */
    fun setPersonLabel(name: String, entityId: String?, label: Label?) = synchronized(store.lock) {
        val who = person(name, entityId) ?: return
        // a label set before on the same person under another name of theirs is replaced, not doubled
        if (who.entityId != null) db.execute("DELETE FROM matters WHERE kind = ? AND entity_id = ? AND target != ?", listOf(KIND_LABEL, who.entityId, LabelTarget.PERSON.prefix + who.norm))
        setLabel(LabelTarget.PERSON.prefix + who.norm, who.name, who.entityId, label)
    }

    /**
     * The owner's own word on one item: work or personal (null: back to what the labels make of it). The only way a note, a voice
     * note, a screenshot or a share becomes work (D172).
     */
    fun setItemLabel(itemId: String, label: Label?) = synchronized(store.lock) {
        if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(itemId)) == 0L) return
        val target = LabelTarget.ITEM.prefix + itemId
        if (label == null) { db.execute("DELETE FROM matters WHERE kind = ? AND target = ?", listOf(KIND_LABEL, target)); return }
        val n = db.execute("UPDATE matters SET value = ?, updated_at = ? WHERE kind = ? AND target = ?", listOf(label.wire, store.now(), KIND_LABEL, target))
        if (n == 0) insert(KIND_LABEL, target, "", label.wire, null, null)
    }

    /** The owner's word on [itemId], if they gave one. */
    fun itemLabel(itemId: String): Label? = synchronized(store.lock) {
        db.queryOne("SELECT value FROM matters WHERE kind = ? AND target = ?", listOf(KIND_LABEL, LabelTarget.ITEM.prefix + itemId)) { Label.parse(it.getString(0)) }
    }

    private fun setLabel(target: String, name: String, entityId: String?, label: Label?) {
        if (label == null) { db.execute("DELETE FROM matters WHERE kind = ? AND target = ?", listOf(KIND_LABEL, target)); return }
        val n = db.execute("UPDATE matters SET value = ?, name = ?, entity_id = ?, updated_at = ? WHERE kind = ? AND target = ?", listOf(label.wire, name, entityId, store.now(), KIND_LABEL, target))
        if (n == 0 && db.count("SELECT COUNT(*) FROM matters WHERE kind = ?", listOf(KIND_LABEL)) < MAX_LABELS) insert(KIND_LABEL, target, name, label.wire, entityId, null)
    }

    /** The labels, ready to match items (a person's label covers every name of theirs). The AI rule no longer reads them (D371). */
    fun workLabels(): WorkLabels = synchronized(store.lock) {
        if (!enabled) return WorkLabels.NONE
        val apps = HashMap<String, Label>()
        val people = HashMap<String, Label>()
        val items = HashMap<String, Label>()
        db.query("SELECT target, value, entity_id FROM matters WHERE kind = ?", listOf(KIND_LABEL)) { Triple(it.getString(0), it.getString(1), it.getStringOrNull(2)) }
            .forEach { (target, value, entityId) ->
                val label = Label.parse(value) ?: return@forEach
                if (target.startsWith(LabelTarget.APP.prefix)) apps[target.removePrefix(LabelTarget.APP.prefix)] = label
                else if (target.startsWith(LabelTarget.ITEM.prefix)) items[target.removePrefix(LabelTarget.ITEM.prefix)] = label
                else if (target.startsWith(LabelTarget.PERSON.prefix)) {
                    for (n in namesOf(target.removePrefix(LabelTarget.PERSON.prefix), entityId)) {
                        // personal wins when two labels name the same person
                        if (people[n] != Label.PERSONAL) people[n] = label
                    }
                }
            }
        WorkLabels(apps, people, items)
    }

    /** The apps Engram has kept something from (package, count), most first: what the screen offers to label. */
    fun knownApps(limit: Int = 100): List<Pair<String, Int>> = synchronized(store.lock) {
        db.query("SELECT app, COUNT(*) FROM items WHERE app IS NOT NULL AND app != '' GROUP BY app ORDER BY 2 DESC, 1 LIMIT ?", listOf(limit)) { it.getString(0) to it.getInt(1) }
    }

    /** Nothing set yet: no important person, no goal, no label. */
    fun isEmpty(): Boolean = synchronized(store.lock) { db.count("SELECT COUNT(*) FROM matters") == 0L }

    // ---- feedback ----------------------------------------------------------------------------------------------------------

    /**
     * Keeps one tap on [c]. The features it teaches are worked out now ([Ranker.features]) and stored with it, so what it taught does not
     * change when a goal is edited later. The same tap on the same thing twice is one tap. Returns the event's id (for an immediate
     * Undo), or null when [c] is not about a kept item, or while What matters is off ([enabled]).
     */
    fun record(c: Candidate, signal: Signal, ctx: RankContext = context()): String? = synchronized(store.lock) {
        if (!enabled) return null
        val itemId = c.itemId ?: return null
        if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(itemId)) == 0L) return null
        db.queryOne("SELECT id FROM feedback WHERE item_id = ? AND shown = ? AND signal = ?", listOf(itemId, c.kind, signal.wire)) { it.getString(0) }?.let { return it }
        val fs = Ranker.features(c, ctx)
        fun of(t: FeatureType) = fs.firstOrNull { it.type == t }?.value
        val id = Ids.new(store.now())
        db.transaction {
            db.execute(
                "INSERT INTO feedback(id, ts, signal, item_id, shown, person, app, goal_id) VALUES(?,?,?,?,?,?,?,?)",
                listOf(id, store.now(), signal.wire, itemId, c.kind, of(FeatureType.PERSON), of(FeatureType.APP)?.take(MemoryStore.MAX_NAME_CHARS), of(FeatureType.GOAL)),
            )
            // bounded: the oldest taps go first
            db.execute("DELETE FROM feedback WHERE id IN (SELECT id FROM feedback ORDER BY ts DESC, id DESC LIMIT -1 OFFSET ?)", listOf(maxFeedback))
        }
        id
    }

    /** Takes one tap back (the Undo right after it): as if it never happened. */
    fun undoEvent(id: String) = synchronized(store.lock) { db.execute("DELETE FROM feedback WHERE id = ?", listOf(id)); Unit }

    /** Every tap kept, newest first, with the features each still teaches. */
    fun events(): List<FeedbackEvent> = synchronized(store.lock) {
        db.query("SELECT id, ts, signal, item_id, shown, person, app, goal_id, off FROM feedback ORDER BY ts DESC, id DESC") {
            val signal = Signal.parse(it.getString(2)) ?: return@query null
            val off = it.getString(8).split(',').mapNotNull(FeatureType::parse).toSet()
            val fs = buildList {
                it.getStringOrNull(5)?.let { v -> add(Feature(FeatureType.PERSON, v)) }
                it.getStringOrNull(6)?.let { v -> add(Feature(FeatureType.APP, v)) }
                add(Feature(FeatureType.KIND, it.getString(4)))
                it.getStringOrNull(7)?.let { v -> add(Feature(FeatureType.GOAL, v)) }
            }.filter { f -> f.type !in off }
            FeedbackEvent(it.getString(0), it.getLong(1), signal, it.getString(3), it.getString(4), fs, undone = off.isNotEmpty())
        }.filterNotNull()
    }

    /** What the taps taught, for the ranking: the weights only (the names are read only for the screen, [effects]). */
    fun learned(): Learned = synchronized(store.lock) { Learning.learn(events()) }

    /** What the taps taught, strongest first: shown on the What-matters screen, each with Undo. */
    fun effects(): List<Effect> = synchronized(store.lock) {
        Learning.learn(events(), ::nameOf).effects.values.sortedWith(compareByDescending<Effect> { kotlin.math.abs(it.net) }.thenBy { it.name })
    }

    /** The things "Not important" took off For you, newest first, with the words of their item: listed with Undo ([undoEvent]). */
    fun hiddenThings(): List<HiddenThing> = synchronized(store.lock) {
        val hiding = events().filter { it.signal == Signal.LESS && !it.undone }
        val items = store.itemsByIdsLight(hiding.map { it.itemId }.distinct()).associateBy { it.id }
        hiding.mapNotNull { e -> items[e.itemId]?.let { HiddenThing(e.id, e.itemId, e.shown, it.title.ifEmpty { it.autoTitle }.ifEmpty { SecretWords.titleFrom(it.text.take(80), it.text) }, e.ts) } }
    }

    /**
     * Undo of one learned effect: [f] is taught by no tap any more (the taps stay, and what else they taught; a "Not important" whose
     * features were undone no longer hides its thing). Returns the taps it changed, for [redo] (the Undo of the Undo).
     */
    fun undo(f: Feature): List<String> = synchronized(store.lock) {
        val column = when (f.type) {
            FeatureType.PERSON -> "person"
            FeatureType.APP -> "app"
            FeatureType.KIND -> "shown"
            FeatureType.GOAL -> "goal_id"
        }
        val changed = db.query("SELECT id FROM feedback WHERE $column = ? AND (',' || off || ',') NOT LIKE ?", listOf(f.value, "%," + f.type.wire + ",%")) { it.getString(0) }
        db.transaction {
            for (id in changed) db.execute("UPDATE feedback SET off = CASE WHEN off = '' THEN ? ELSE off || ',' || ? END WHERE id = ?", listOf(f.type.wire, f.type.wire, id))
        }
        changed
    }

    /** Takes back an [undo]: [f] is taught again by the taps [ids] (those still kept). */
    fun redo(f: Feature, ids: List<String>) = synchronized(store.lock) {
        db.transaction {
            for (id in ids) {
                val off = db.queryOne("SELECT off FROM feedback WHERE id = ?", listOf(id)) { it.getString(0) } ?: continue
                db.execute("UPDATE feedback SET off = ? WHERE id = ?", listOf(off.split(',').filter { it.isNotEmpty() && it != f.type.wire }.joinToString(","), id))
            }
        }
        Unit
    }

    // ---- ranking -----------------------------------------------------------------------------------------------------------

    /** Everything the ranking needs, read once: people, goals, the learned weights, and the sentence model when one is loaded. */
    fun context(now: Long = store.now()): RankContext = synchronized(store.lock) {
        if (!enabled) return RankContext(now, store.zone)
        RankContext(now, store.zone, importantPeople(), goals(), learned(), similarity())
    }

    /**
     * The cosine between an item and a goal, from the on-device sentence model (D9) when one is loaded. The built-in hashing embedder
     * matches spellings, not meanings, so it is not used here: the goal's words already do that ([GoalMatch]).
     */
    private fun similarity(): ((String, Goal) -> Float?)? {
        val embedder = store.embedder
        if (embedder.modelId.startsWith("hash-")) return null
        val goalVecs = HashMap<String, FloatArray>()
        return { itemId, goal ->
            val v = store.vectors.get(itemId)
            val g = goalVecs.getOrPut(goal.id) { embedder.embed(goal.text) }
            if (v == null || v.size != g.size) null else v.indices.fold(0f) { acc, i -> acc + v[i] * g[i] }
        }
    }

    /** Cards as the ranking sees them: who they are from or about, the open loop, when they are due, and the item's words. */
    fun candidatesOf(cards: List<Card>): List<Candidate> = synchronized(store.lock) {
        val items = store.itemsByIds(cards.map { it.sourceRef }.distinct()).associateBy { it.id }
        cards.map { card ->
            val item = items[card.sourceRef]
            val commitment = if (card.kind == CardKind.FOLLOW_UP) item?.let { i -> store.graph.commitments(false, i.id).firstOrNull { "follow_up:" + it.id == card.id } } else null
            val who = commitment?.entityId?.let { store.graph.entity(it)?.name }
            Candidates.ofCard(card, item, commitment, who)
        }
    }

    // ---- forget (inside the forget's transaction) --------------------------------------------------------------------------

    internal fun forgetItems(ids: Collection<String>) {
        for (chunk in ids.chunked(400)) {
            db.execute("DELETE FROM feedback WHERE item_id IN (${chunk.joinToString(",") { "?" }})", chunk)
            db.execute("DELETE FROM matters WHERE kind = ? AND target IN (${chunk.joinToString(",") { "?" }})", listOf(KIND_LABEL) + chunk.map { LabelTarget.ITEM.prefix + it })
        }
    }

    /**
     * A person forgotten: they leave the important list and the labels, and every tap that learned about them goes. When they were
     * labelled Personal, every item of theirs that stays ([items], and any it still names as sender) first gets a Personal mark of its
     * own, with no name in it: their messages in a work app must not turn into work once the label and the name are gone (D174).
     */
    internal fun forgetPerson(entityId: String, names: Set<String>, items: Collection<String> = emptyList()) {
        val wasPersonal = db.count(
            "SELECT COUNT(*) FROM matters WHERE kind = ? AND value = ? AND (entity_id = ? OR target IN (${names.joinToString(",") { "?" }.ifEmpty { "NULL" }}))",
            listOf(KIND_LABEL, Label.PERSONAL.wire, entityId) + names.map { LabelTarget.PERSON.prefix + it },
        ) > 0
        if (wasPersonal) {
            val bySender = db.query("SELECT id, sender FROM items WHERE sender IS NOT NULL") { it.getString(0) to it.getString(1) }
                .filter { (_, sender) -> Text.normName(sender) in names }.map { it.first }
            for (id in (items + bySender).distinct()) {
                if (db.count("SELECT COUNT(*) FROM items WHERE id = ?", listOf(id)) == 0L) continue
                val target = LabelTarget.ITEM.prefix + id
                if (db.execute("UPDATE matters SET value = ?, updated_at = ? WHERE kind = ? AND target = ?", listOf(Label.PERSONAL.wire, store.now(), KIND_LABEL, target)) == 0)
                    insert(KIND_LABEL, target, "", Label.PERSONAL.wire, null, null)
            }
        }
        db.execute("DELETE FROM matters WHERE kind IN (?, ?) AND entity_id = ?", listOf(KIND_PERSON, KIND_LABEL, entityId))
        for (n in names) {
            db.execute("DELETE FROM matters WHERE (kind = ? AND target = ?) OR (kind = ? AND target = ?)", listOf(KIND_PERSON, n, KIND_LABEL, LabelTarget.PERSON.prefix + n))
            db.execute("DELETE FROM feedback WHERE person = ?", listOf(n))
        }
    }

    /** After a whole source is forgotten: the labels of apps nothing is kept from any more go too, with their names. */
    /** Once per forget, after its items are deleted (a scan of the items: never once per item). */
    internal fun forgetGoneApps() {
        // (an app label is about the app; with nothing kept from it, it says which apps the person used: it goes)
        db.execute(
            "DELETE FROM matters WHERE kind = ? AND target LIKE 'app:%' AND substr(target, 5) NOT IN (SELECT DISTINCT app FROM items WHERE app IS NOT NULL)",
            listOf(KIND_LABEL),
        )
    }

    internal fun forgetAll() { db.execute("DELETE FROM matters"); db.execute("DELETE FROM feedback") }

    // ---- helpers -----------------------------------------------------------------------------------------------------------

    private class Who(val norm: String, val name: String, val entityId: String?)

    /** A person by entity, or by a typed name matched to an entity Engram knows with that name or alias (never made here). */
    private fun person(name: String, entityId: String?): Who? {
        if (entityId != null) {
            val e = store.graph.entity(entityId) ?: return null
            return Who(Text.normName(e.name), e.name, e.id)
        }
        val shown = clean(name, MAX_NAME_CHARS) ?: return null
        val norm = Text.normName(shown).takeIf { it.isNotEmpty() } ?: return null
        val known = db.queryOne("SELECT id FROM entities WHERE type = 'person' AND user_state != 'rejected' AND norm = ?", listOf(norm)) { it.getString(0) }
            ?: db.queryOne("SELECT e.id FROM entity_aliases a JOIN entities e ON e.id = a.entity_id WHERE e.type = 'person' AND e.user_state != 'rejected' AND a.alias_norm = ?", listOf(norm)) { it.getString(0) }
            // a bare first name that exactly one known person starts with ("Asha" for "Asha Sharma"), as the graph reads names
            ?: if (' ' !in norm) db.query("SELECT id FROM entities WHERE type = 'person' AND user_state != 'rejected' AND norm LIKE ?", listOf("$norm %")) { it.getString(0) }.singleOrNull() else null
        return Who(norm, shown, known)
    }

    /** [norm] and, when the entity is still there, its current name and every alias. */
    private fun namesOf(norm: String, entityId: String?): Set<String> {
        val out = linkedSetOf(norm)
        if (entityId != null) {
            db.queryOne("SELECT norm FROM entities WHERE id = ?", listOf(entityId)) { it.getString(0) }?.let(out::add)
            out += store.graph.aliases(entityId)
        }
        return out
    }

    /** The words the screen shows for a feature: a person's name, a goal's words (apps and kinds are named by the screen). */
    private fun nameOf(f: Feature): String? = when (f.type) {
        FeatureType.PERSON -> db.queryOne("SELECT name FROM entities WHERE norm = ? AND type = 'person'", listOf(f.value)) { it.getString(0) }
            ?: db.queryOne("SELECT e.name FROM entity_aliases a JOIN entities e ON e.id = a.entity_id WHERE a.alias_norm = ?", listOf(f.value)) { it.getString(0) }
            ?: db.queryOne("SELECT name FROM matters WHERE kind IN (?, ?) AND (target = ? OR target = ?)", listOf(KIND_PERSON, KIND_LABEL, f.value, LabelTarget.PERSON.prefix + f.value)) { it.getString(0) }
        FeatureType.GOAL -> db.queryOne("SELECT name FROM matters WHERE id = ? AND kind = ?", listOf(f.value, KIND_GOAL)) { it.getString(0) }
        else -> null
    }

    private fun insert(kind: String, target: String, name: String, value: String, entityId: String?, endsAt: Long?): String {
        val id = Ids.new(store.now())
        db.execute(
            "INSERT INTO matters(id, kind, target, name, value, entity_id, ends_at, created_at, updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
            listOf(id, kind, target, name, value, entityId, endsAt, store.now(), store.now()),
        )
        return id
    }

    private fun clean(s: String, max: Int): String? = s.replace(Regex("\\s+"), " ").trim().take(max).trim().takeIf { it.isNotEmpty() }

    companion object {
        const val KIND_PERSON = "person"
        const val KIND_GOAL = "goal"
        const val KIND_LABEL = "label"
        val KINDS = setOf(KIND_PERSON, KIND_GOAL, KIND_LABEL)
        const val MAX_PEOPLE = 200
        const val MAX_GOALS = 50
        const val MAX_LABELS = 500
        const val MAX_GOAL_CHARS = 120
        const val MAX_NAME_CHARS = 200
        /** The taps kept; older ones go first. A year of a few taps a day. */
        const val MAX_FEEDBACK = 5_000
    }
}

/** What a removal took, for its Undo ([Matters.putBack]): the row, and the taps that named the goal. */
class Removed internal constructor(internal val row: List<Any?>, internal val taps: List<String>)

/** A thing "Not important" took off For you: the tap ([eventId]) and the item's words. */
data class HiddenThing(val eventId: String, val itemId: String, val shown: String, val title: String, val ts: Long)

/** From what the screens show to what the ranking reads. */
object Candidates {
    private const val HOUR = 3_600_000L

    /** A card: its item gives the words, people, app and source; the card's kind gives the loop and the date. */
    fun ofCard(card: Card, item: Item?, commitment: Commitment?, who: String?): Candidate {
        val people = buildList { who?.let(::add); item?.sender?.let(::add); item?.people?.let(::addAll) }.distinct()
        val (loop, due, fromFirst) = when (card.kind) {
            CardKind.REPLY_OWED -> Triple(item?.let { Loop(LoopType.REPLY_OWED, it.createdAt, it.sender) }, null, item?.sender != null)
            CardKind.FOLLOW_UP -> {
                val mine = commitment?.direction != "theirs"
                Triple(Loop(if (mine) LoopType.PROMISED else LoopType.THEY_PROMISED, item?.createdAt ?: card.createdAt, who), commitment?.dueAt?.let { Due(it) }, !mine && who != null)
            }
            // a trip card ends two hours after its start (CardEngine.travel)
            CardKind.TRAVEL -> Triple(null, card.expiresAt?.let { Due(it - 2 * HOUR, event = true) }, false)
            CardKind.OTHER -> Triple(null, null, false)
        }
        return Candidate(
            kind = card.kind.wire, itemId = item?.id ?: card.sourceRef, title = card.title, text = item?.let(AnalysedText::of).orEmpty(),
            people = people, fromFirst = fromFirst, app = item?.app, source = item?.source, createdAt = item?.createdAt ?: card.createdAt,
            due = due, loop = loop, base = card.priority / 100.0,
        )
    }

    /** Any kept item, shown as [kind] ([Shown]): a date found in it ([due] an event), a promise in it ([loop]), or the item itself. */
    fun ofItem(item: Item, kind: String = Shown.ITEM, due: Due? = null, loop: Loop? = null, people: List<String> = emptyList(), base: Double = 0.0): Candidate =
        Candidate(
            kind = kind, itemId = item.id, title = item.title.ifEmpty { item.autoTitle }, text = AnalysedText.of(item),
            people = (people + listOfNotNull(item.sender) + item.people).distinct(), fromFirst = people.isEmpty() && item.sender != null,
            app = item.app, source = item.source, createdAt = item.createdAt, due = due, loop = loop, base = base,
        )

    /** A promise of the person's, still open, made to [toName]. */
    fun ofPromise(c: Commitment, item: Item?, toName: String?): Candidate {
        // its words without a code, as the brief and Home show them (D411)
        val what = SecretWords.shown(c.what, item?.sensitivity == Sensitivity.SENSITIVE)
        val base = Candidate(kind = Shown.PROMISE, itemId = c.itemId, title = what, createdAt = item?.createdAt ?: 0L)
        val withItem = item?.let { ofItem(it, Shown.PROMISE, people = listOfNotNull(toName)) }?.copy(title = what) ?: base.copy(people = listOfNotNull(toName))
        return withItem.copy(loop = Loop(LoopType.PROMISED, withItem.createdAt, toName), due = c.dueAt?.let { Due(it) }, fromFirst = false)
    }
}
