package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.calls.CallBack
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.places.Geo
import io.github.namanwtf.engram.core.places.StayConfig
import io.github.namanwtf.engram.core.search.Text
import java.time.Instant
import java.time.LocalDate

/** A place the person named, or one they asked not to be asked about ([ignored]). */
data class Place(
    val id: String, val name: String, val label: String, val lat: Double, val lon: Double, val radiusM: Double, val ignored: Boolean,
    val createdAt: Long, val updatedAt: Long,
)

/** The quick labels offered when a place is named. The name is what the person reads; the label lets later parts find "home". */
enum class PlaceLabel(val wire: String) { HOME("home"), WORK("work"), GYM("gym"), OTHER("") ;
    companion object { fun parse(s: String?): PlaceLabel = entries.firstOrNull { it.wire == s && it != OTHER } ?: OTHER }
}

/**
 * "Name this place?" (D143): unnamed stays close together, on [days] different days, [totalMs] in all. [anchorItemId] is the newest of
 * them; naming it names the place of all of them.
 */
data class NamingCandidate(val anchorItemId: String, val lat: Double, val lon: Double, val days: List<LocalDate>, val totalMs: Long, val stays: Int)

/** One entry of a time range of the day (part 4's Day page): a call or a stay, with its item. */
data class TimelineEntry(val itemId: String, val kind: ItemKind, val start: Long, val end: Long, val call: CallDetails?, val stay: StayDetails?)

/**
 * Calls and places in the memory (D140 to D144): the rows next to their items, the places the person named, the time query of the Day
 * page, and the deletes by hour, day and place. Everything runs under the store's lock; captures go through [MemoryStore.capture] like
 * every other source, so consent, sensitivity, audit and forget apply.
 */
class LocalSources internal constructor(private val store: MemoryStore) {
    private val db get() = store.db

    // ---- written with an item (inside MemoryStore.capture's transaction) ---------------------------------------------------------

    internal fun write(itemId: String, c: NewCapture) {
        c.call?.let { k ->
            db.execute(
                "INSERT INTO calls(item_id, number, name, type, started_at, duration_s) VALUES(?,?,?,?,?,?) " +
                    "ON CONFLICT(item_id) DO UPDATE SET number = excluded.number, name = excluded.name, type = excluded.type, started_at = excluded.started_at, duration_s = excluded.duration_s",
                listOf(itemId, k.number, k.name, k.type.wire, k.startedAt, k.durationS),
            )
        }
        c.stay?.let { s ->
            val place = s.placeId ?: placeAt(s.lat, s.lon)?.id
            db.execute(
                "INSERT INTO stays(item_id, lat, lon, accuracy_m, arrived_at, left_at, place_id) VALUES(?,?,?,?,?,?,?) " +
                    "ON CONFLICT(item_id) DO UPDATE SET lat = excluded.lat, lon = excluded.lon, accuracy_m = excluded.accuracy_m, arrived_at = excluded.arrived_at, " +
                    "left_at = excluded.left_at, place_id = excluded.place_id",
                listOf(itemId, Geo.round(s.lat), Geo.round(s.lon), s.accuracyM, s.arrivedAt, s.leftAt, place),
            )
            if (place != null) syncStayText(itemId, reanalyze = false) // the capture analyses the item next
        }
    }

    /** What a call or stay row holds, for [io.github.namanwtf.engram.core.model.Item.call] and [io.github.namanwtf.engram.core.model.Item.stay]. */
    internal fun callOf(itemId: String): CallDetails? = db.queryOne("SELECT number, name, type, started_at, duration_s FROM calls WHERE item_id = ?", listOf(itemId)) {
        CallDetails(it.getString(0), it.getStringOrNull(1), CallType.parse(it.getString(2)) ?: CallType.INCOMING, it.getLong(3), it.getLong(4))
    }

    internal fun stayOf(itemId: String, named: List<Place>? = null): StayDetails? {
        val row = db.queryOne("SELECT lat, lon, accuracy_m, arrived_at, left_at, place_id FROM stays WHERE item_id = ?", listOf(itemId)) {
            StayDetails(it.getDouble(0), it.getDouble(1), it.getDouble(2), it.getLong(3), it.getLong(4), it.getStringOrNull(5))
        } ?: return null
        return describe(row, named ?: placesInternal())
    }

    /** Adds the place's name, or for a stay with none, the closest named place and its distance. */
    private fun describe(s: StayDetails, all: List<Place>): StayDetails {
        val own = s.placeId?.let { id -> all.firstOrNull { it.id == id } }
        if (own != null && !own.ignored) return s.copy(placeName = own.name, placeLabel = own.label)
        val near = all.filter { !it.ignored }.minByOrNull { Geo.distanceM(it.lat, it.lon, s.lat, s.lon) }
        return s.copy(nearName = near?.name, nearM = near?.let { Geo.distanceM(it.lat, it.lon, s.lat, s.lon) })
    }

    // ---- places ------------------------------------------------------------------------------------------------------------------

    fun places(includeIgnored: Boolean = false): List<Place> = synchronized(store.lock) { placesInternal().filter { includeIgnored || !it.ignored } }

    private fun placesInternal(): List<Place> = db.query("SELECT id, name, label, lat, lon, radius_m, state, created_at, updated_at FROM places ORDER BY name, created_at") {
        Place(it.getString(0), it.getString(1), it.getString(2), it.getDouble(3), it.getDouble(4), it.getDouble(5), it.getString(6) == STATE_IGNORED, it.getLong(7), it.getLong(8))
    }

    /** The place (named or ignored) a point falls in: the closest whose radius reaches it. */
    internal fun placeAt(lat: Double, lon: Double): Place? =
        placesInternal().map { it to Geo.distanceM(it.lat, it.lon, lat, lon) }.filter { (p, d) -> d <= p.radiusM }.minByOrNull { it.second }?.first

    /**
     * Names the place of the stay [anchorItemId] (D143). A stay that already has a place renames it; otherwise a new place is made from
     * the unnamed stays around it (its centre their centre, its radius reaching them all, at least [MIN_RADIUS_M], at most
     * [MAX_RADIUS_M]), and every unnamed stay inside it gets the place. Their items' text becomes the name, so a search finds them; a name
     * the rules call private ("clinic", "therapy") makes their stays sensitive. Returns the place, or null when the stay is gone or the
     * name is blank.
     */
    fun nameFromStay(anchorItemId: String, name: String, label: PlaceLabel = PlaceLabel.OTHER, coarse: Boolean = false): Place? = synchronized(store.lock) {
        val clean = name.trim().take(MAX_PLACE_NAME).ifEmpty { return null }
        val result = db.transaction {
            val anchor = db.queryOne("SELECT lat, lon, place_id FROM stays WHERE item_id = ?", listOf(anchorItemId)) { Triple(it.getDouble(0), it.getDouble(1), it.getStringOrNull(2)) }
                ?: return@transaction null
            val existing = anchor.third?.let { id -> placesInternal().firstOrNull { it.id == id } }
            val place = if (existing != null) {
                db.execute("UPDATE places SET name = ?, label = ?, state = ?, updated_at = ? WHERE id = ?", listOf(clean, label.wire, STATE_NAMED, store.now(), existing.id))
                existing.id
            } else {
                val group = unnamedNear(anchor.first, anchor.second, if (coarse) StayConfig.COARSE.radiusM else GROUP_RADIUS_M)
                val lat = group.map { it.second }.average(); val lon = group.map { it.third }.average()
                val reach = group.maxOf { Geo.distanceM(lat, lon, it.second, it.third) }
                val radius = (reach + 50).coerceIn(if (coarse) StayConfig.COARSE.radiusM else MIN_RADIUS_M, if (coarse) StayConfig.COARSE.radiusM * 2 else MAX_RADIUS_M)
                val id = Ids.new(store.now())
                db.execute(
                    "INSERT INTO places(id, name, label, lat, lon, radius_m, state, created_at, updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
                    listOf(id, clean, label.wire, Geo.round(lat), Geo.round(lon), radius, STATE_NAMED, store.now(), store.now()),
                )
                // every stay without a place inside it is labelled now; future stays are labelled when they are kept
                db.execute("UPDATE stays SET place_id = ? WHERE place_id IS NULL AND item_id = ?", listOf(id, anchorItemId))
                for ((itemId, sLat, sLon) in db.query("SELECT item_id, lat, lon FROM stays WHERE place_id IS NULL") { Triple(it.getString(0), it.getDouble(1), it.getDouble(2)) }) {
                    if (Geo.distanceM(lat, lon, sLat, sLon) <= radius) db.execute("UPDATE stays SET place_id = ? WHERE item_id = ?", listOf(id, itemId))
                }
                id
            }
            for (itemId in db.query("SELECT item_id FROM stays WHERE place_id = ?", listOf(place)) { it.getString(0) }) syncStayText(itemId)
            store.audit.log("user", "place_named", Sensitivity.PERSONAL.wire, "", 1)
            placesInternal().firstOrNull { it.id == place }
        }
        runCatching { store.cards.refresh() }
        result
    }

    /** Renames a named place (its stays follow). */
    fun rename(placeId: String, name: String, label: PlaceLabel = PlaceLabel.OTHER): Boolean = synchronized(store.lock) {
        val clean = name.trim().take(MAX_PLACE_NAME).ifEmpty { return false }
        db.transaction {
            if (db.execute("UPDATE places SET name = ?, label = ?, state = ?, updated_at = ? WHERE id = ?", listOf(clean, label.wire, STATE_NAMED, store.now(), placeId)) == 0) return@transaction false
            for (itemId in db.query("SELECT item_id FROM stays WHERE place_id = ?", listOf(placeId)) { it.getString(0) }) syncStayText(itemId)
            true
        }
    }

    /**
     * "Don't ask about this place" on the naming prompt: a place with no name around the stay, so its stays are not offered again. It
     * can still be named later from one of its stays.
     */
    fun ignoreFromStay(anchorItemId: String): Boolean = synchronized(store.lock) {
        db.transaction {
            val anchor = db.queryOne("SELECT lat, lon, place_id FROM stays WHERE item_id = ?", listOf(anchorItemId)) { Triple(it.getDouble(0), it.getDouble(1), it.getStringOrNull(2)) }
                ?: return@transaction false
            if (anchor.third != null) return@transaction true
            val id = Ids.new(store.now())
            db.execute(
                "INSERT INTO places(id, name, label, lat, lon, radius_m, state, created_at, updated_at) VALUES(?,?,?,?,?,?,?,?,?)",
                listOf(id, "", "", Geo.round(anchor.first), Geo.round(anchor.second), GROUP_RADIUS_M, STATE_IGNORED, store.now(), store.now()),
            )
            for ((itemId, sLat, sLon) in db.query("SELECT item_id, lat, lon FROM stays WHERE place_id IS NULL") { Triple(it.getString(0), it.getDouble(1), it.getDouble(2)) }) {
                if (Geo.distanceM(anchor.first, anchor.second, sLat, sLon) <= GROUP_RADIUS_M) db.execute("UPDATE stays SET place_id = ? WHERE item_id = ?", listOf(id, itemId))
            }
            true
        }
    }

    /** Unnamed stays within [radius] of a point: (item id, lat, lon). */
    private fun unnamedNear(lat: Double, lon: Double, radius: Double): List<Triple<String, Double, Double>> =
        db.query("SELECT item_id, lat, lon FROM stays WHERE place_id IS NULL") { Triple(it.getString(0), it.getDouble(1), it.getDouble(2)) }
            .filter { Geo.distanceM(lat, lon, it.second, it.third) <= radius }
            .ifEmpty { listOf(Triple("", lat, lon)) }

    /** The item text of a stay is the name of its place (empty when it has none), so a search for "home" finds the stays at home. */
    private fun syncStayText(itemId: String, reanalyze: Boolean = true) {
        val row = db.queryOne("SELECT p.name, p.state FROM stays s JOIN places p ON p.id = s.place_id WHERE s.item_id = ?", listOf(itemId)) { it.getString(0) to it.getString(1) }
        val name = row?.takeIf { it.second == STATE_NAMED }?.first.orEmpty()
        val old = db.queryOne("SELECT text, sensitivity FROM items WHERE id = ?", listOf(itemId)) { it.getString(0) to Sensitivity.parse(it.getString(1)) } ?: return
        val sens = Sensitivity.max(old.second, SensitivityRules.classify(name, Sensitivity.PERSONAL))
        if (old.first != name || sens != old.second) {
            db.execute("UPDATE items SET text = ?, sensitivity = ?, updated_at = ? WHERE id = ?", listOf(name, sens.wire, store.now(), itemId))
            if (reanalyze) store.analyze(itemId)
        }
    }

    /**
     * Stays worth naming (D143): unnamed stays of the last [windowDays] days that lie within [GROUP_RADIUS_M] of one another, on at least
     * two different days. Newest first, at most [max].
     */
    fun namingCandidates(now: Long = store.now(), windowDays: Int = 14, max: Int = 3): List<NamingCandidate> = synchronized(store.lock) {
        val rows = db.query(
            "SELECT item_id, lat, lon, arrived_at, left_at FROM stays WHERE place_id IS NULL AND arrived_at >= ? ORDER BY arrived_at DESC",
            listOf(now - windowDays * 86_400_000L),
        ) { arrayOf<Any>(it.getString(0), it.getDouble(1), it.getDouble(2), it.getLong(3), it.getLong(4)) }
        val used = HashSet<String>()
        val out = ArrayList<NamingCandidate>()
        for (r in rows) {
            val id = r[0] as String
            if (id in used) continue
            val group = rows.filter { it[0] as String !in used && Geo.distanceM(r[1] as Double, r[2] as Double, it[1] as Double, it[2] as Double) <= GROUP_RADIUS_M }
            group.forEach { used += it[0] as String }
            val days = group.map { Instant.ofEpochMilli(it[3] as Long).atZone(store.zone).toLocalDate() }.distinct().sorted()
            if (days.size < 2) continue
            out += NamingCandidate(id, group.map { it[1] as Double }.average(), group.map { it[2] as Double }.average(), days, group.sumOf { (it[4] as Long) - (it[3] as Long) }, group.size)
            if (out.size >= max) break
        }
        out
    }

    // ---- calls -------------------------------------------------------------------------------------------------------------------

    /**
     * The person says who a call was with (or clears it with a blank [name]): the call's name, the item's sender (so it joins that
     * person's page) and its text follow.
     */
    fun correctCallName(itemId: String, name: String): Boolean = synchronized(store.lock) {
        val clean = name.trim().take(CallRules.MAX_NAME_CHARS).ifEmpty { null }
        val ok = db.transaction {
            val call = callOf(itemId) ?: return@transaction false
            db.execute("UPDATE calls SET name = ? WHERE item_id = ?", listOf(clean, itemId))
            db.execute("DELETE FROM links WHERE item_id = ? AND how = 'sender'", listOf(itemId))
            db.execute(
                "UPDATE items SET sender = ?, text = ?, updated_at = ? WHERE id = ?",
                listOf(clean, listOfNotNull(clean, call.number.ifBlank { null }).joinToString(" "), store.now(), itemId),
            )
            if (clean != null) store.graph.mention(itemId, "person", clean, 0.95f, null, "sender")
            store.graph.collectOrphans()
            store.analyze(itemId)
            store.audit.log("user", "call_corrected", Sensitivity.PERSONAL.wire, "", 1)
            true
        }
        if (ok) runCatching { store.cards.refresh() }
        ok
    }

    /** The call-back candidates of [CallRules.callBacks], from the calls of the last week. */
    fun callBacks(now: Long = store.now()): List<CallBack> = synchronized(store.lock) {
        val rows = db.query(
            "SELECT c.item_id, c.number, c.name, c.type, c.started_at, c.duration_s, i.sensitivity FROM calls c JOIN items i ON i.id = c.item_id " +
                "WHERE c.started_at >= ? AND i.state != 'archived'",
            listOf(now - CallRules.CALL_BACK_WINDOW_MS),
        ) { Triple(it.getString(0), CallDetails(it.getString(1), it.getStringOrNull(2), CallType.parse(it.getString(3)) ?: CallType.INCOMING, it.getLong(4), it.getLong(5)), Sensitivity.parse(it.getString(6))) }
        CallRules.callBacks(rows, now)
    }

    // ---- the call log cursor (D140) -----------------------------------------------------------------------------------------------

    /**
     * Where the next read of the call log starts (epoch ms of the newest call seen), kept in the encrypted memory. Null before the first
     * read: that one goes back [CallRules.FIRST_READ_DAYS] days.
     */
    fun callCursor(): Long? = synchronized(store.lock) {
        db.queryOne("SELECT value FROM meta WHERE key = ?", listOf(META_CALL_CURSOR)) { it.getString(0) }?.toLongOrNull()
    }

    fun setCallCursor(at: Long) = synchronized(store.lock) {
        db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf(META_CALL_CURSOR, at.toString()))
    }

    /** After "forget everything from the call log": the next read starts now, so the forgotten calls are not read again. */
    internal fun restartCallCursor() = setCallCursor(store.now())

    // ---- the Day page --------------------------------------------------------------------------------------------------------------

    /**
     * Stays and calls between [from] and [to] (epoch ms), in time order: calls that began in the range and stays that overlap it. Both
     * read through their time index (stays are never longer than [StayConfig.MAX_STAY_MS], which bounds the scan).
     */
    fun between(from: Long, to: Long): List<TimelineEntry> = synchronized(store.lock) {
        if (to <= from) return emptyList()
        val named = placesInternal()
        val calls = db.query(
            "SELECT c.item_id, c.number, c.name, c.type, c.started_at, c.duration_s FROM calls c JOIN items i ON i.id = c.item_id " +
                "WHERE c.started_at >= ? AND c.started_at < ? AND i.state != 'archived' ORDER BY c.started_at",
            listOf(from, to),
        ) {
            val call = CallDetails(it.getString(1), it.getStringOrNull(2), CallType.parse(it.getString(3)) ?: CallType.INCOMING, it.getLong(4), it.getLong(5))
            TimelineEntry(it.getString(0), ItemKind.CALL, call.startedAt, call.startedAt + call.durationS * 1000, call, null)
        }
        val stays = db.query(
            "SELECT s.item_id, s.lat, s.lon, s.accuracy_m, s.arrived_at, s.left_at, s.place_id FROM stays s JOIN items i ON i.id = s.item_id " +
                "WHERE s.arrived_at >= ? AND s.arrived_at < ? AND s.left_at > ? AND i.state != 'archived' ORDER BY s.arrived_at",
            listOf(from - StayConfig.MAX_STAY_MS, to, from),
        ) {
            val stay = StayDetails(it.getDouble(1), it.getDouble(2), it.getDouble(3), it.getLong(4), it.getLong(5), it.getStringOrNull(6))
            TimelineEntry(it.getString(0), ItemKind.STAY, stay.arrivedAt, stay.leftAt, null, stay)
        }.map { e -> e.copy(stay = describe(e.stay!!, named)) }
        (calls + stays).sortedWith(compareBy({ it.start }, { it.itemId }))
    }

    // ---- stays from the detector -------------------------------------------------------------------------------------------------

    /** The capture of a detected stay: through [MemoryStore.capture], so the `places` consent, audit and forget apply. */
    fun capture(s: DetectedStay): NewCapture = NewCapture(
        source = CaptureSource.PLACES, kind = ItemKind.STAY, text = "", createdAt = s.arrivedAt, actor = CONSENT_PLACES,
        sourceKey = "stay:${s.arrivedAt}", stay = StayDetails(Geo.round(s.lat), Geo.round(s.lon), s.accuracyM, s.arrivedAt, s.leftAt),
    )

    // ---- deletes ---------------------------------------------------------------------------------------------------------------------

    /**
     * Forgets what [source] (calls or places) kept between [from] and [to]: calls that began in the range, stays that overlap it. Each is
     * forgotten like any item (with a tombstone of its source key, so it does not come back). Returns how many.
     */
    fun forgetBetween(source: CaptureSource, from: Long, to: Long): ForgetReport = synchronized(store.lock) {
        val ids = when (source) {
            CaptureSource.CALL_LOG -> db.query("SELECT item_id FROM calls WHERE started_at >= ? AND started_at < ?", listOf(from, to)) { it.getString(0) }
            CaptureSource.PLACES -> db.query("SELECT item_id FROM stays WHERE arrived_at < ? AND left_at > ?", listOf(to, from)) { it.getString(0) }
            else -> return ForgetReport(0, 0)
        }
        if (ids.isEmpty()) { store.audit.log("user", "forget", "source:${source.wire}", "range", 0); return ForgetReport(0, 0) }
        store.forgetter.forgetItems(ids, why = "range:${source.wire}")
    }

    /** Forgets a place and every stay at it (D144). */
    fun forgetPlace(placeId: String): ForgetReport = synchronized(store.lock) {
        val ids = db.query("SELECT item_id FROM stays WHERE place_id = ?", listOf(placeId)) { it.getString(0) }
        val r = if (ids.isEmpty()) ForgetReport(0, 0) else store.forgetter.forgetItems(ids, why = "place", compactNow = false)
        db.transaction {
            db.execute("DELETE FROM places WHERE id = ?", listOf(placeId))
            store.audit.log("user", "forget", "place", "place", ids.size)
        }
        store.forgetter.compactIfNeeded(includeDue = true)
        r
    }

    /** True when the memory holds anything of [source]'s own tables. */
    internal fun hasRows(): Boolean = db.count("SELECT COUNT(*) FROM calls") + db.count("SELECT COUNT(*) FROM stays") + db.count("SELECT COUNT(*) FROM places") > 0

    /** People names for [Forgetter.forgetEntity]: the call rows whose name is one of [names] lose it (the number stays). */
    internal fun dropCallNames(itemId: String, names: Set<String>) {
        val call = callOf(itemId) ?: return
        val n = call.name ?: return
        if (Text.normName(n) !in names) return
        db.execute("UPDATE calls SET name = NULL WHERE item_id = ?", listOf(itemId))
        db.execute("UPDATE items SET text = ? WHERE id = ?", listOf(call.number, itemId))
    }

    companion object {
        const val CONSENT_PLACES = "places"
        const val META_CALL_CURSOR = "call_log_cursor"
        const val STATE_NAMED = "named"
        const val STATE_IGNORED = "ignored"
        /** Stays this close to each other are offered as one place to name. */
        const val GROUP_RADIUS_M = 150.0
        const val MIN_RADIUS_M = 100.0
        const val MAX_RADIUS_M = 500.0
        const val MAX_PLACE_NAME = 80
    }
}
