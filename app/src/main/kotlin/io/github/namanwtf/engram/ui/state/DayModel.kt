package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.day.Day
import io.github.namanwtf.engram.core.day.DayAssembler
import io.github.namanwtf.engram.core.day.DayEntry
import io.github.namanwtf.engram.core.day.DayWindow
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.remind.Reminders
import io.github.namanwtf.engram.ui.common.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

sealed interface DayLoad {
    data object Loading : DayLoad
    /** Reading failed (not because Engram is locked). */
    data object Failed : DayLoad
    /**
     * [day]: filtered to [person] when one is set; [whole]: the same day unfiltered (what "Delete an hour" offers). [apps]: the name of
     * each app whose notifications are in the day, by package (the package when the app is gone).
     */
    data class Ready(val day: Day, val whole: Day, val apps: Map<String, String>) : DayLoad {
        val person: String? get() = day.person
    }
}

/** What the Day page can change (D154): each goes through the store API that already does it elsewhere. */
interface DayActions {
    fun addNote(date: LocalDate, text: String)
    /** "Not part of my day": the item is forgotten, as with Forget on its own screen. */
    fun notMine(itemId: String)
    /** "Not part of my day" for a stay: only its time in this day is deleted; a part before or after the day is kept. */
    fun notMine(stay: DayEntry.Stay)
    fun edit(item: Item, title: String, summary: String, text: String)
    fun renameCall(itemId: String, name: String)
    fun namePlace(stay: DayEntry.Stay, name: String, label: PlaceLabel)
    /** Places and calls kept from [from] to [to] (one hour), each only when asked. */
    fun deleteHour(from: Long, to: Long, calls: Boolean, places: Boolean)
    fun retry()
}

/**
 * The Day page (D150 to D154): a day is read when it is shown, through [DayAssembler], and read again when the memory changes, so a
 * correction or a forget shows at once. Nothing of a day is kept anywhere else; the page posts no notification.
 */
class DayModel(
    private val c: AppController, private val scope: CoroutineScope, private val item: ItemModel, private val local: CallsPlacesModel,
) : DayActions {

    /**
     * The day of [date], filtered to [person] (a day person's key) or, when only their graph id is known ([personId], after Android
     * ended the process), to the person of the day with that id.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun day(date: LocalDate, person: String?, personId: String?): Flow<DayLoad> = c.version.mapLatest {
        // reminders live outside the memory (D104): read off the main thread, with the day
        val reminders = withContext(Dispatchers.IO) { runCatching { Reminders.book(c.app).all() }.getOrDefault(emptyMap()) }
        val zone = Format.clock.zone
        val now = Format.clock.millis()
        val r = c.attempt {
            val w = DayWindow(date, zone)
            val input = DayAssembler(this).read(w, reminders)
            // one read, assembled twice: the whole day, and the timeline of one person (assembling is pure and quick)
            val whole = DayAssembler.assemble(input, w, now)
            val key = person ?: personId?.let { id -> whole.people.firstOrNull { it.entityId == id }?.key }
            whole to (if (key == null) whole else DayAssembler.assemble(input, w, now, key))
        }
        when (r) {
            is Outcome.Ok -> {
                val (whole, day) = r.value
                val pkgs = whole.entries.filterIsInstance<DayEntry.Notifications>().map { it.app }.filter { it.isNotBlank() }.toSet()
                DayLoad.Ready(day, whole, withContext(Dispatchers.IO) { pkgs.associateWith { appLabel(it) } })
            }
            is Outcome.Failed -> DayLoad.Failed
            Outcome.Locked -> DayLoad.Loading
        }
    }

    private fun appLabel(pkg: String): String = runCatching {
        val pm = c.app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    }.getOrDefault(pkg)

    /** A typed note about the day (D152), through the sealed inbox like every capture; the "typed notes" switch decides whether it is kept. */
    override fun addNote(date: LocalDate, text: String) {
        val capture = DayAssembler.note(date, Format.clock.zone, text, Format.clock.millis()) ?: return
        scope.launch {
            val ok = withContext(Dispatchers.IO) { try { c.vault.enqueue(capture); true } catch (e: Exception) { false } }
            c.message(if (ok) R.string.msg_saved else R.string.msg_save_failed)
        }
    }

    override fun notMine(itemId: String) = item.forget(itemId) {}

    override fun notMine(stay: DayEntry.Stay) = local.deleteBetween(CaptureSource.PLACES, stay.start, stay.end)

    override fun edit(item: Item, title: String, summary: String, text: String) = this.item.saveEdit(item, title, summary, text)

    override fun renameCall(itemId: String, name: String) {
        if (name.isNotBlank()) local.renameCall(itemId, name.trim())
    }

    override fun namePlace(stay: DayEntry.Stay, name: String, label: PlaceLabel) {
        val placeId = stay.stay.placeId
        if (placeId != null && stay.stay.placeName != null) local.renamePlace(placeId, name.trim(), label)
        else local.namePlace(stay.itemId, name.trim(), label)
    }

    override fun deleteHour(from: Long, to: Long, calls: Boolean, places: Boolean) {
        val end = minOf(to, Format.clock.millis())
        if (end <= from) return
        local.deleteBetween(listOfNotNull(CaptureSource.CALL_LOG.takeIf { calls }, CaptureSource.PLACES.takeIf { places }), from, end)
    }

    override fun retry() = c.changed()
}
