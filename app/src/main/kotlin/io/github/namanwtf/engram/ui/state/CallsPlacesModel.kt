package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.FixBuffer
import io.github.namanwtf.engram.capture.PauseBook
import io.github.namanwtf.engram.capture.PlacesSource
import io.github.namanwtf.engram.capture.SourcePauses
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.core.store.Place
import io.github.namanwtf.engram.core.store.PlaceLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Calls and places on screen: the named places, the place to name next, and when each source is paused until. */
data class CallsPlacesState(
    val places: List<Place> = emptyList(),
    val naming: NamingCandidate? = null,
    /** End of the pause that holds now, by source wire name ([Long.MAX_VALUE]: until resumed). */
    val pausedUntil: Map<String, Long> = emptyMap(),
    val precise: Boolean = true,
    /** "Use GPS now and then" (D141): off means passive only. */
    val gps: Boolean = false,
)

/** How long a pause lasts, as offered in Settings (D146). */
enum class PauseChoice { HOUR, TOMORROW, UNTIL_RESUMED }

/**
 * Pause, delete by hour, day or place, naming places and correcting who a call was with (D143, D144, D146). Every change goes through
 * the store, so audit, forget and the screens follow; a paused source keeps nothing in the paused time.
 */
class CallsPlacesModel(private val c: AppController, private val scope: CoroutineScope) {
    private val pauses = SourcePauses(c.app)
    private val tick = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<CallsPlacesState> = combine(c.version, tick) { v, t -> v to t }.mapLatest { load() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), CallsPlacesState())

    private suspend fun load(): CallsPlacesState {
        val now = System.currentTimeMillis()
        val paused = listOf(CaptureSource.CALL_LOG, CaptureSource.PLACES).mapNotNull { s -> pauses.endAt(s.wire, now)?.let { s.wire to it } }.toMap()
        val precise = withContext(Dispatchers.IO) { PlacesSource.hasPrecise(c.app) }
        val gps = withContext(Dispatchers.IO) { PlacesSource.gpsOn(c.app) }
        val placesOn = c.prefs.sourceOn(CaptureSource.PLACES.wire, false)
        return c.store {
            CallsPlacesState(local.places(), if (placesOn) local.namingCandidates(max = 1).firstOrNull() else null, paused, precise, gps)
        } ?: CallsPlacesState(pausedUntil = paused, precise = precise, gps = gps)
    }

    fun pause(source: CaptureSource, choice: PauseChoice) {
        scope.launch {
            val now = System.currentTimeMillis()
            val until = when (choice) {
                PauseChoice.HOUR -> now + 3_600_000L
                PauseChoice.TOMORROW -> PauseBook.tomorrowMorning(now)
                PauseChoice.UNTIL_RESUMED -> Long.MAX_VALUE
            }
            // the stay that is open ends where the pause begins; nothing is kept during it
            if (source == CaptureSource.PLACES) withContext(Dispatchers.IO) { runCatching { PlacesSource.processNow(c.app, flush = true) } }
            pauses.pause(source.wire, now, until)
            // while paused: no GPS request; "until I resume" removes the passive one too (D146, PlacesSource.requests)
            if (source == CaptureSource.PLACES) withContext(Dispatchers.IO) { runCatching { PlacesSource.arm(c.app) } }
            c.mutate { audit.log("user", "source_paused", source.wire, "", 1) }
            // a pause deletes the briefs' digest; it is made again from the open memory (D161)
            withContext(Dispatchers.IO) { io.github.namanwtf.engram.brief.Briefs.invalidate(c.app); c.vault.refreshBriefAsync() }
            tick.value++
        }
    }

    fun resume(source: CaptureSource) {
        scope.launch {
            pauses.resume(source.wire, System.currentTimeMillis())
            if (source == CaptureSource.PLACES) withContext(Dispatchers.IO) { runCatching { PlacesSource.arm(c.app) } }
            c.mutate { audit.log("user", "source_resumed", source.wire, "", 1) }
            tick.value++
            if (source == CaptureSource.CALL_LOG) c.sources.readCalls()
        }
    }

    /** "Delete an hour or a day": what [source] kept from [from] to [to], and for places the fixes still waiting in that time. */
    fun deleteBetween(source: CaptureSource, from: Long, to: Long) = deleteBetween(listOf(source), from, to)

    /** The same for several sources at once (calls and places of an hour, from the Day page), said in one message. */
    fun deleteBetween(sources: List<CaptureSource>, from: Long, to: Long) {
        if (sources.isEmpty()) return
        val places = CaptureSource.PLACES in sources
        scope.launch {
            // the fixes still waiting are taken in first, so the store's cut of the open stay sees all of it; then none before [to] stays
            val config = withContext(Dispatchers.IO) {
                if (places) runCatching { PlacesSource.processNow(c.app) }
                PlacesSource.config(c.app)
            }
            val r = c.changeAndSay(R.string.msg_deleted_time, R.string.msg_forget_failed) {
                // one after the other, not in one transaction: a forget may compact the file, which cannot run inside one
                sources.forEach { local.forgetBetween(it, from, to, config) }
            }
            if (r is Outcome.Ok && places) withContext(Dispatchers.IO) { runCatching { PlacesSource.dropFixes(c.app, from, to) } }
        }
    }

    /** "Use GPS now and then" (D141). */
    fun setGps(on: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) { PlacesSource.setGps(c.app, on) }
            c.mutate { audit.log("user", if (on) "places_gps_on" else "places_gps_off", CaptureSource.PLACES.wire, "", 1) }
            tick.value++
        }
    }

    fun deletePlace(placeId: String) {
        scope.launch { c.changeAndSay(R.string.msg_place_deleted, R.string.msg_forget_failed) { local.forgetPlace(placeId) } }
    }

    fun namePlace(anchorItemId: String, name: String, label: PlaceLabel) {
        if (name.isBlank()) return
        scope.launch {
            val coarse = withContext(Dispatchers.IO) { !PlacesSource.hasPrecise(c.app) }
            c.changeAndSay(R.string.msg_place_named, R.string.msg_consent_failed) { local.nameFromStay(anchorItemId, name, label, coarse) }
        }
    }

    fun renamePlace(placeId: String, name: String, label: PlaceLabel) {
        if (name.isBlank()) return
        scope.launch { c.changeAndSay(R.string.msg_place_named, R.string.msg_consent_failed) { local.rename(placeId, name, label) } }
    }

    fun ignorePlace(anchorItemId: String) { scope.launch { c.change { local.ignoreFromStay(anchorItemId) } } }

    fun renameCall(itemId: String, name: String) {
        scope.launch { c.changeAndSay(R.string.msg_call_renamed, R.string.msg_consent_failed) { local.correctCallName(itemId, name) } }
    }

    fun readCallsNow() = c.sources.readCalls()

    /** For a test or the health check: how many location fixes wait to be read. */
    fun waitingFixes(): Int = FixBuffer.count(c.app)
}
