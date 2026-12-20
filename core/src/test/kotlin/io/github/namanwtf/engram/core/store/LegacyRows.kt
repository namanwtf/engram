package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.db.SqlDb
import io.github.namanwtf.engram.core.search.Text

/**
 * Rows exactly as an older version wrote them for What matters (tables `matters` and `feedback`, D170 to D174) and for the marks of open
 * loops (meta keys `loop:`, D186). No engine writes or reads them since D421; they stay, dormant, until forgotten, and restore as before.
 * Tests write them here, the way the removed engines did, to prove a forget still wipes them and a backup still carries them.
 */
class LegacyRows(private val db: SqlDb, private val now: () -> Long) {
    constructor(f: StoreFixture) : this(f.db, { f.clock })

    private fun insert(kind: String, target: String, name: String, value: String, entityId: String?, endsAt: Long?, id: String = Ids.new(now())): String {
        db.execute(
            "INSERT INTO matters(id, kind, target, name, value, entity_id, ends_at, created_at, updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
            listOf(id, kind, target, name, value, entityId, endsAt, now(), now()),
        )
        return id
    }

    /** An important person: by their normalised name, with the entity they meant when Engram knew them. */
    fun person(name: String, entityId: String? = null): String = insert("person", Text.normName(name), name, "", entityId, null)

    /** A goal: its own id is its target. */
    fun goal(name: String, endsAt: Long? = null): String = Ids.new(now()).let { id -> insert("goal", id, name, "", null, endsAt, id) }

    /** A work or personal label on an app. */
    fun appLabel(pkg: String, value: String): String = insert("label", "app:$pkg", pkg, value, null, null)

    /** A work or personal label on a person, by their normalised name. */
    fun personLabel(name: String, value: String, entityId: String? = null): String =
        insert("label", "person:" + Text.normName(name), name, value, entityId, null)

    /** The owner's own word on one item: no name, the item's id alone (D174). */
    fun itemLabel(itemId: String, value: String): String = insert("label", "item:$itemId", "", value, null, null)

    /** A "Not important" (`less`) or "More like this" (`more`) tap on something shown from [itemId]; [off]: what it no longer teaches. */
    fun tap(itemId: String, signal: String = "less", shown: String = "item", person: String? = null, app: String? = null, goalId: String? = null, off: String = ""): String {
        val id = Ids.new(now())
        db.execute(
            "INSERT INTO feedback(id, ts, signal, item_id, shown, person, app, goal_id, off) VALUES(?,?,?,?,?,?,?,?,?)",
            listOf(id, now(), signal, itemId, shown, person, app, goalId, off),
        )
        return id
    }

    /** A snooze or "still open" on a loop: `loop:` and the loop's id (`reply:<item>`, `asked:<item>:…`, a promise's id). */
    fun loopMark(loopId: String, value: String = "keep:${now()}") {
        db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf("loop:$loopId", value))
    }

    /** The mark on the loop of a promise, keyed as the removed open loops keyed it. */
    fun promiseMark(itemId: String, direction: String, what: String) = loopMark(Forgetter.promiseMarkId(itemId, direction, what))
}
