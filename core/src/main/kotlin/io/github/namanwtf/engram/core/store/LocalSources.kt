package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.calls.CallBack
import io.github.namanwtf.engram.core.calls.CallCursor
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallPresentation
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.places.DetectorState
import io.github.namanwtf.engram.core.places.Fix
import io.github.namanwtf.engram.core.places.Geo
import io.github.namanwtf.engram.core.places.StayConfig
import io.github.namanwtf.engram.core.places.StayDetector
import io.github.namanwtf.engram.core.search.Text
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A place the person named, or one they asked not to be asked about ([ignored]). */
data class Place(
    val id: String, val name: String, val label: String, val lat: Double, val lon: Double, val radiusM: Double, val ignored: Boolean,
    val createdAt: Long, val updatedAt: Long,
)

/**
 * The quick labels offered when a place is named. The name is what the person reads; the label lets later parts find "home". `WORK` is
 * shown as "Office" (D424, the owner's word; its wire stays `work`). `HOTEL` came with schema 12 (D424).
 */
enum class PlaceLabel(val wire: String) { HOME("home"), WORK("work"), GYM("gym"), HOTEL("hotel"), OTHER("") ;
    companion object { fun parse(s: String?): PlaceLabel = entries.firstOrNull { it.wire == s && it != OTHER } ?: OTHER }
}

/**
 * "Name this place?" (D143, D424): unnamed stays close together, on [days] different days, [totalMs] in all. [anchorItemId] is the newest
 * of them; naming it names the place of all of them.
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
            // a name the person gave stays: a later read of the call log (the dialer's name changed) does not overwrite it
            db.execute(
                "INSERT INTO calls(item_id, number, name, type, started_at, duration_s, presentation) VALUES(?,?,?,?,?,?,?) " +
                    "ON CONFLICT(item_id) DO UPDATE SET number = excluded.number, name = CASE WHEN calls.name_by_user = 1 THEN calls.name ELSE excluded.name END, " +
                    "type = excluded.type, started_at = excluded.started_at, duration_s = excluded.duration_s, presentation = excluded.presentation",
                listOf(itemId, k.number, k.name, k.type.wire, k.startedAt, k.durationS, k.presentation.wire),
            )
            val kept = callOf(itemId)
            if (kept != null && kept.nameByUser) db.execute("UPDATE items SET text = ? WHERE id = ?", listOf(CallRules.textOf(kept.name, kept.number), itemId))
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
    internal fun callOf(itemId: String): CallDetails? = db.queryOne("SELECT $CALL_COLS FROM calls WHERE item_id = ?", listOf(itemId)) { callRow(it, 0) }

    /** A [CallDetails] from the columns [CALL_COLS], read from [at] on. */
    private fun callRow(r: io.github.namanwtf.engram.core.db.Row, at: Int) = CallDetails(
        r.getString(at), r.getStringOrNull(at + 1), CallType.parse(r.getString(at + 2)) ?: CallType.INCOMING, r.getLong(at + 3), r.getLong(at + 4),
        CallPresentation.parse(r.getString(at + 5)) ?: CallPresentation.ALLOWED, r.getLong(at + 6) == 1L,
    )

    internal fun stayOf(itemId: String, named: List<Place>? = null): StayDetails? {
        val row = db.queryOne("SELECT lat, lon, accuracy_m, arrived_at, left_at, place_id FROM stays WHERE item_id = ?", listOf(itemId)) {
            StayDetails(it.getDouble(0), it.getDouble(1), it.getDouble(2), it.getLong(3), it.getLong(4), it.getStringOrNull(5))
        } ?: return null
        return describe(row, named ?: placesCached())
    }

    /** Adds the place's name, or for a stay with none, the closest named place and its distance. */
    private fun describe(s: StayDetails, all: List<Place>): StayDetails {
        val own = s.placeId?.let { id -> all.firstOrNull { it.id == id } }
        if (own != null && !own.ignored) return s.copy(placeName = own.name, placeLabel = own.label)
        val near = all.filter { !it.ignored }.minByOrNull { Geo.distanceM(it.lat, it.lon, s.lat, s.lon) }
        return s.copy(nearName = near?.name, nearM = near?.let { Geo.distanceM(it.lat, it.lon, s.lat, s.lon) })
    }

    // ---- places ------------------------------------------------------------------------------------------------------------------

    fun places(includeIgnored: Boolean = false): List<Place> = synchronized(store.lock) { placesCached().filter { includeIgnored || !it.ignored } }

    /**
     * The places, read once and kept until one changes (every list of stays describes each stay by them: no query per stay). Always
     * used under the store's lock; [placesChanged] drops it, also after a transaction that may have rolled back.
     */
    private var cache: List<Place>? = null

    private fun placesCached(): List<Place> = cache ?: placesInternal().also { cache = it }

    internal fun placesChanged() { cache = null }

    private fun placesInternal(): List<Place> = db.query("SELECT id, name, label, lat, lon, radius_m, state, created_at, updated_at FROM places ORDER BY name, created_at") {
        Place(it.getString(0), it.getString(1), it.getString(2), it.getDouble(3), it.getDouble(4), it.getDouble(5), it.getString(6) == STATE_IGNORED, it.getLong(7), it.getLong(8))
    }

    /** The place (named or ignored) a point falls in: the closest whose radius reaches it. */
    internal fun placeAt(lat: Double, lon: Double): Place? =
        placesCached().map { it to Geo.distanceM(it.lat, it.lon, lat, lon) }.filter { (p, d) -> d <= p.radiusM }.minByOrNull { it.second }?.first

    /**
     * Names the place of the stay [anchorItemId] (D143). A stay that already has a place renames it; otherwise a new place is made from
     * the unnamed stays around it (its centre their centre, its radius reaching them all, at least [MIN_RADIUS_M], at most
     * [MAX_RADIUS_M]), and every unnamed stay inside it gets the place. Their items' text becomes the name, so a search finds them; a name
     * the rules call private ("clinic", "therapy") makes their stays sensitive. Returns the place, or null when the stay is gone or the
     * name is blank.
     */
    fun nameFromStay(anchorItemId: String, name: String, label: PlaceLabel = PlaceLabel.OTHER, coarse: Boolean = false): Place? = synchronized(store.lock) {
        val clean = name.trim().take(MAX_PLACE_NAME).ifEmpty { return null }
        val result = changingPlaces { db.transaction {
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
        } }
        runCatching { store.cards.refresh() }
        result
    }

    /** Renames a named place (its stays follow). */
    fun rename(placeId: String, name: String, label: PlaceLabel = PlaceLabel.OTHER): Boolean = synchronized(store.lock) {
        val clean = name.trim().take(MAX_PLACE_NAME).ifEmpty { return false }
        changingPlaces { db.transaction {
            if (db.execute("UPDATE places SET name = ?, label = ?, state = ?, updated_at = ? WHERE id = ?", listOf(clean, label.wire, STATE_NAMED, store.now(), placeId)) == 0) return@transaction false
            for (itemId in db.query("SELECT item_id FROM stays WHERE place_id = ?", listOf(placeId)) { it.getString(0) }) syncStayText(itemId)
            true
        } }
    }

    private inline fun <T> changingPlaces(block: () -> T): T { placesChanged(); try { return block() } finally { placesChanged() } }

    /**
     * "Don't ask about this place" on the naming prompt: a place with no name around the stay, so its stays are not offered again. It
     * can still be named later from one of its stays.
     */
    fun ignoreFromStay(anchorItemId: String): Boolean = synchronized(store.lock) {
        changingPlaces { db.transaction {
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
        } }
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
     * Stays worth naming (D143, D424): unnamed stays of the last [windowDays] days that lie within [GROUP_RADIUS_M] of one another, a
     * regular place for more than a week: on at least [REGULAR_DAYS] different days, the first and the last more than [REGULAR_SPAN_DAYS]
     * days apart (an office from Monday to the Tuesday after; a gym once a week, at its third visit). Newest first, at most [max].
     */
    fun namingCandidates(now: Long = store.now(), windowDays: Int = WINDOW_DAYS, max: Int = 3): List<NamingCandidate> = synchronized(store.lock) {
        candidates(now, windowDays, max, containing = null)
    }

    /** [namingCandidates], or, with [containing], only the regular place whose stays include that stay (however many come before it). */
    private fun candidates(now: Long, windowDays: Int, max: Int, containing: String?): List<NamingCandidate> {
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
            if (days.size < REGULAR_DAYS || ChronoUnit.DAYS.between(days.first(), days.last()) <= REGULAR_SPAN_DAYS) continue
            if (containing != null && group.none { it[0] == containing }) continue
            out += NamingCandidate(id, group.map { it[1] as Double }.average(), group.map { it[2] as Double }.average(), days, group.sumOf { (it[4] as Long) - (it[3] as Long) }, group.size)
            if (out.size >= max || containing != null) break
        }
        return out
    }

    /**
     * The place to ask about on Memory (D424), at most one: once a place's question has been shown ([asked]), it is asked that day only.
     * A question left unanswered past the day it was first shown counts as "Don't ask" ([ignoreFromStay]), so a place is asked once and
     * never again; it can still be named from one of its stays. A question shown and then answered, or whose stay was forgotten, is
     * settled too. Never asks about a place before its question has been shown.
     *
     * While a question is open, only its own place is offered, however many newer regular places there are; if its place is no longer
     * regular (some of its stays were forgotten), nothing is offered until the question is settled. So the card on Memory is always the
     * place whose question is recorded, and no other place is shown unrecorded in the meantime.
     */
    fun placeToAsk(now: Long = store.now()): NamingCandidate? = synchronized(store.lock) {
        val open = settleAsked(now) ?: return namingCandidates(now, max = 1).firstOrNull()
        candidates(now, WINDOW_DAYS, 1, containing = open).firstOrNull()
    }

    /**
     * The question about the place of [anchorItemId] was shown (D424): the day it was first shown is kept, in the encrypted memory and
     * never exported (a restore may ask once more). Only the first question shown counts until it is settled ([placeToAsk]).
     */
    fun asked(anchorItemId: String, now: Long = store.now()) = synchronized(store.lock) {
        if (meta(META_PLACE_ASKED) == null && db.count("SELECT COUNT(*) FROM stays WHERE item_id = ? AND place_id IS NULL", listOf(anchorItemId)) > 0) {
            setMeta(META_PLACE_ASKED, "$anchorItemId|$now")
        }
    }

    /** Settles a question shown on an earlier day ("Don't ask"), answered, or whose stay is gone; returns the stay of an open one. */
    private fun settleAsked(now: Long): String? {
        val (anchor, shownAt) = meta(META_PLACE_ASKED)?.split('|')?.takeIf { it.size == 2 }?.let { it[0] to it[1].toLongOrNull() } ?: return null
        val stay = db.queryOne("SELECT place_id FROM stays WHERE item_id = ?", listOf(anchor)) { listOf(it.getStringOrNull(0)) }
        val today = Instant.ofEpochMilli(now).atZone(store.zone).toLocalDate()
        val open = stay != null && stay[0] == null && shownAt != null && !Instant.ofEpochMilli(shownAt).atZone(store.zone).toLocalDate().isBefore(today)
        if (open) return anchor
        if (stay != null && stay[0] == null && shownAt != null) ignoreFromStay(anchor) // asked on an earlier day, never answered
        setMeta(META_PLACE_ASKED, null)
        return null
    }

    // ---- calls -------------------------------------------------------------------------------------------------------------------

    /**
     * The person says who a call was with (or clears it with a blank [name]): the call's name and its item's text follow, and a later
     * read of the call log keeps it. The name stays with the call: it never joins the people graph (D142).
     */
    fun correctCallName(itemId: String, name: String): Boolean = synchronized(store.lock) {
        val clean = name.trim().take(CallRules.MAX_NAME_CHARS).ifEmpty { null }
        val ok = db.transaction {
            val call = callOf(itemId) ?: return@transaction false
            db.execute("UPDATE calls SET name = ?, name_by_user = 1 WHERE item_id = ?", listOf(clean, itemId))
            db.execute("UPDATE items SET text = ?, updated_at = ? WHERE id = ?", listOf(CallRules.textOf(clean, call.number), store.now(), itemId))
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
            "SELECT c.item_id, ${CALL_COLS.split(", ").joinToString(", ") { "c.$it" }}, i.sensitivity FROM calls c JOIN items i ON i.id = c.item_id " +
                "WHERE c.started_at >= ? AND i.state != 'archived'",
            listOf(now - CallRules.CALL_BACK_WINDOW_MS),
        ) { Triple(it.getString(0), callRow(it, 1), Sensitivity.parse(it.getString(8))) }
        CallRules.callBacks(rows, now)
    }

    // ---- the call log cursor (D140) -----------------------------------------------------------------------------------------------

    /**
     * Where the next read of the call log starts (the newest call time and row id seen), kept in the encrypted memory. Empty before the
     * first read: that one goes back [CallRules.FIRST_READ_DAYS] days.
     */
    fun callCursor(): CallCursor = synchronized(store.lock) { CallCursor.decode(meta(META_CALL_CURSOR)) }

    fun setCallCursor(c: CallCursor) = synchronized(store.lock) { setMeta(META_CALL_CURSOR, c.encode()) }

    /**
     * After forgetting the call log or everything: nothing before now is read again, not even through the read's overlap, so the
     * forgotten calls do not come back. Row ids from before are no reason to read either.
     */
    internal fun restartCallCursor() = setCallCursor(CallCursor(date = store.now(), lastId = null, floor = store.now()))

    private fun meta(key: String): String? = db.queryOne("SELECT value FROM meta WHERE key = ?", listOf(key)) { it.getString(0) }

    private fun setMeta(key: String, value: String?) {
        if (value == null) db.execute("DELETE FROM meta WHERE key = ?", listOf(key))
        else db.execute("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value", listOf(key, value))
    }

    // ---- the stay still open (D141) ----------------------------------------------------------------------------------------------

    /** What the detector carries between runs: a summary of the open stay, never its fixes. In the encrypted memory, not exported. */
    fun detectorState(): DetectorState = synchronized(store.lock) { DetectorState.decode(meta(META_OPEN_STAY)) }

    fun setDetectorState(s: DetectorState) = synchronized(store.lock) {
        setMeta(META_OPEN_STAY, if (s.open == null && s.away == null && s.floor == null) null else s.encode())
    }

    /** One run of the detector over fixes that came since the last: the stays that ended are captured, the state is kept. */
    fun takeFixes(fixes: List<Fix>, config: StayConfig, now: Long = store.now(), flush: Boolean = false): Int = synchronized(store.lock) {
        val r = StayDetector(config).run(detectorState(), fixes, now, flush)
        var kept = 0
        for (stay in r.stays) {
            val res = store.capture(capture(stay))
            if (res is CaptureResult.Stored && res.change != CaptureResult.Change.UNCHANGED) kept++
        }
        setDetectorState(r.state)
        kept
    }

    internal fun clearDetectorState() = setMeta(META_OPEN_STAY, null)

    // ---- the Day page --------------------------------------------------------------------------------------------------------------

    /**
     * Stays and calls between [from] and [to] (epoch ms), in time order: calls that began in the range and stays that overlap it. Both
     * read through their time index (stays are never longer than [StayConfig.MAX_STAY_MS], which bounds the scan).
     */
    fun between(from: Long, to: Long): List<TimelineEntry> = synchronized(store.lock) {
        if (to <= from) return emptyList()
        val named = placesCached()
        val calls = db.query(
            "SELECT c.item_id, ${CALL_COLS.split(", ").joinToString(", ") { "c.$it" }} FROM calls c JOIN items i ON i.id = c.item_id " +
                "WHERE c.started_at >= ? AND c.started_at < ? AND i.state != 'archived' ORDER BY c.started_at",
            listOf(from, to),
        ) {
            val call = callRow(it, 1)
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
     * "Delete an hour or a day" (D144) for [source], with the source on or off. Calls that began between [from] and [to] are forgotten
     * like any item (with a tombstone of their key, so a re-read does not bring them back). Stays lose exactly that time: a stay inside
     * it is forgotten, one that reaches into it is shortened to end at [from] or begin at [to], and one that spans it is cut in two. The
     * stay still open ends at [from] and no location before [to] is taken in later ([config]: the detector's, for how long a stay is).
     */
    fun forgetBetween(source: CaptureSource, from: Long, asked: Long, config: StayConfig = StayConfig.PRECISE): ForgetReport = synchronized(store.lock) {
        // never past now: a range in the future would set the detector's floor there and stop Places silently until then
        val to = minOf(asked, store.now())
        if (to <= from) return ForgetReport(0, 0)
        when (source) {
            CaptureSource.CALL_LOG -> {
                val ids = db.query("SELECT item_id FROM calls WHERE started_at >= ? AND started_at < ?", listOf(from, to)) { it.getString(0) }
                if (ids.isEmpty()) { store.audit.log("user", "forget", "source:${source.wire}", "range", 0); return ForgetReport(0, 0) }
                store.forgetter.forgetItems(ids, why = "range:${source.wire}")
            }
            CaptureSource.PLACES -> {
                val (closed, state) = StayDetector(config).cut(detectorState(), from, to)
                setDetectorState(state)
                if (closed != null) store.captureKeptPart(capture(closed))
                val rows = db.query("SELECT item_id, arrived_at, left_at FROM stays WHERE arrived_at < ? AND left_at > ?", listOf(to, from)) { Triple(it.getString(0), it.getLong(1), it.getLong(2)) }
                val inside = rows.filter { (_, a, l) -> a >= from && l <= to }.map { it.first }
                var trimmed = 0
                db.transaction {
                    for ((id, a, l) in rows) {
                        when {
                            a >= from && l <= to -> Unit
                            a < from && l > to -> { // cut in two: this item keeps the time before, a new one the time after
                                val row = db.queryOne("SELECT lat, lon, accuracy_m, place_id FROM stays WHERE item_id = ?", listOf(id)) { arrayOf<Any?>(it.getDouble(0), it.getDouble(1), it.getDouble(2), it.getStringOrNull(3)) }!!
                                db.execute("UPDATE stays SET left_at = ? WHERE item_id = ?", listOf(from, id))
                                store.captureKeptPart(NewCapture(
                                    source = CaptureSource.PLACES, kind = ItemKind.STAY, text = "", createdAt = to, actor = "user", sourceKey = "stay:$to",
                                    stay = StayDetails(row[0] as Double, row[1] as Double, row[2] as Double, to, l, row[3] as String?),
                                ))
                                trimmed++
                            }
                            a < from -> { db.execute("UPDATE stays SET left_at = ? WHERE item_id = ?", listOf(from, id)); trimmed++ }
                            else -> {
                                db.execute("UPDATE stays SET arrived_at = ? WHERE item_id = ?", listOf(to, id))
                                db.execute("UPDATE items SET created_at = ?, updated_at = ? WHERE id = ?", listOf(to, store.now(), id))
                                trimmed++
                            }
                        }
                    }
                    if (trimmed > 0) store.audit.log("user", "stay_trimmed", Sensitivity.PERSONAL.wire, "range", trimmed)
                }
                val r = if (inside.isEmpty()) { store.audit.log("user", "forget", "source:${source.wire}", "range", 0); ForgetReport(0, 0) }
                else store.forgetter.forgetItems(inside, why = "range:${source.wire}")
                ForgetReport(r.items + trimmed, r.files)
            }
            else -> ForgetReport(0, 0)
        }
    }

    /**
     * How many stays were kept at the place [placeId] (D431), for a stay's Note screen ("12 visits"): read only. Stays of archived
     * items are not counted.
     */
    fun visitsAt(placeId: String): Int = synchronized(store.lock) {
        db.count("SELECT COUNT(*) FROM stays s JOIN items i ON i.id = s.item_id WHERE s.place_id = ? AND i.state != 'archived'", listOf(placeId)).toInt()
    }

    /** Forgets a place and every stay at it (D144). */
    fun forgetPlace(placeId: String): ForgetReport = synchronized(store.lock) {
        val place = placesInternal().firstOrNull { it.id == placeId }
        val ids = db.query("SELECT item_id FROM stays WHERE place_id = ?", listOf(placeId)) { it.getString(0) }
        val r = if (ids.isEmpty()) ForgetReport(0, 0) else store.forgetter.forgetItems(ids, why = "place", compactNow = false)
        changingPlaces { db.transaction {
            db.execute("DELETE FROM places WHERE id = ?", listOf(placeId))
            // a stay still open there would be kept at that place when it ends: it goes too
            val open = detectorState().open
            if (place != null && open != null && Geo.distanceM(place.lat, place.lon, open.lat, open.lon) <= place.radiusM) setDetectorState(detectorState().copy(open = null, away = null))
            store.audit.log("user", "forget", "place", "place", ids.size)
        } }
        store.forgetter.compactIfNeeded(includeDue = true)
        r
    }

    /** True when the memory holds anything of [source]'s own tables. */
    internal fun hasRows(): Boolean = db.count("SELECT COUNT(*) FROM calls") + db.count("SELECT COUNT(*) FROM stays") + db.count("SELECT COUNT(*) FROM places") > 0

    /**
     * For [Forgetter.forgetEntity]: every call whose name is one of [names] (normalised) loses it; the number stays. Calls are not in the
     * people graph (D142), so they are found by name. Returns their item ids, whose full-text rows the caller rebuilds.
     */
    internal fun dropCallNames(names: Set<String>): List<String> {
        val hit = db.query("SELECT item_id, name, number FROM calls WHERE name IS NOT NULL") { Triple(it.getString(0), it.getString(1), it.getString(2)) }
            .filter { Text.normName(it.second) in names }
        for ((itemId, _, number) in hit) {
            db.execute("UPDATE calls SET name = NULL, name_by_user = 0 WHERE item_id = ?", listOf(itemId))
            db.execute("UPDATE items SET text = ? WHERE id = ?", listOf(number, itemId))
        }
        return hit.map { it.first }
    }

    companion object {
        const val CONSENT_PLACES = "places"
        const val META_CALL_CURSOR = "call_log_cursor"
        const val META_OPEN_STAY = "places_open_stay"
        /** The question about a place shown on Memory and not yet settled (D424): `<stay item id>|<when first shown, epoch ms>`. */
        const val META_PLACE_ASKED = "places_asked"
        internal const val CALL_COLS = "number, name, type, started_at, duration_s, presentation, name_by_user"
        const val STATE_NAMED = "named"
        const val STATE_IGNORED = "ignored"
        /** Stays this close to each other are offered as one place to name. */
        const val GROUP_RADIUS_M = 150.0
        const val MIN_RADIUS_M = 100.0
        const val MAX_RADIUS_M = 500.0
        const val MAX_PLACE_NAME = 80
        /** How far back stays are looked at for a place to name (D424). */
        const val WINDOW_DAYS = 28
        /** A regular place (D424): seen on this many different days at least... */
        const val REGULAR_DAYS = 3
        /** ...the first and the last more than this many days apart: more than a week. */
        const val REGULAR_SPAN_DAYS = 7L
    }
}
