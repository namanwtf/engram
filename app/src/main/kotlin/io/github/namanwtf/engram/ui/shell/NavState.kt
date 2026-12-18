package io.github.namanwtf.engram.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.namanwtf.engram.ui.settings.SettingsPage
import java.time.LocalDate

/** Two places only (D102): Home, and Settings behind the gear. */
enum class Dest { HOME, SETTINGS }

/**
 * What is open beside or over the list: a memory, a person, the open loops, a Settings page or a day (D153). Only ids and a date, so
 * it can be saved and restored.
 */
sealed interface Detail {
    data class Item(val id: String) : Detail
    data class Person(val id: String) : Detail
    data class Settings(val page: SettingsPage) : Detail
    /**
     * The Day page of [date]. On a wide screen it takes the list's place, and what is opened from it shows beside it. [person]: the
     * person the day is filtered to (a [io.github.namanwtf.engram.core.day.DayPerson.key]), kept here so folding, unfolding and back
     * keep it; [personId]: their id in the people graph, when they have one. Only the id is saved with the Activity: a name is memory
     * text, so a filter by a name that is in no graph is not kept when Android ends the process.
     */
    data class Day(val date: LocalDate, val person: String? = null, val personId: String? = null) : Detail
    /** The open loops screen (D180): what you owe people and what they owe you. */
    data object Loops : Detail
    /** The morning brief or the night review (D164): [kind] is its wire name, [date] its date; both null for the brief of now. */
    data class Brief(val kind: String? = null, val date: LocalDate? = null) : Detail
}

internal fun Detail.encode(): String = when (this) {
    is Detail.Item -> "i:$id"
    is Detail.Person -> "p:$id"
    is Detail.Settings -> "s:${page.name}"
    is Detail.Day -> "d:$date" + (personId?.let { ":$it" } ?: "")
    Detail.Loops -> "l:"
    is Detail.Brief -> "b:" + (if (kind != null && date != null) "$kind:$date" else "")
}

/** The other half of [encode]. Anything that is not well formed (empty, wrong prefix, unknown page) is dropped: saved state can come from another version. */
internal fun decodeDetail(s: String): Detail? = when {
    s.startsWith("i:") && s.length > 2 -> Detail.Item(s.substring(2))
    s.startsWith("p:") && s.length > 2 -> Detail.Person(s.substring(2))
    s == "l:" -> Detail.Loops
    s.startsWith("s:") -> SettingsPage.entries.firstOrNull { it.name == s.substring(2) }?.let { Detail.Settings(it) }
    s.startsWith("d:") -> {
        val rest = s.substring(2)
        val date = rest.substringBefore(':')
        val id = rest.substringAfter(':', "").ifEmpty { null }
        runCatching { LocalDate.parse(date) }.getOrNull()?.let { Detail.Day(it, personId = id) }
    }
    s.startsWith("b:") -> {
        val rest = s.substring(2)
        val kind = rest.substringBefore(':', "").takeIf { it == "morning" || it == "night" }
        val date = runCatching { LocalDate.parse(rest.substringAfter(':', "")) }.getOrNull()
        if (kind != null && date != null) Detail.Brief(kind, date) else Detail.Brief()
    }
    else -> null
}

/**
 * Which pages the extras that are on allow (D300, D301, D304). The brief and the briefs' settings need the briefs; the What matters
 * page needs What matters. A page of an extra that is off is never opened, from a notification or from saved state: it is Home instead.
 */
data class NavGate(val briefs: Boolean, val matters: Boolean) {
    fun allows(detail: Detail): Boolean = when (detail) {
        is Detail.Brief -> briefs
        is Detail.Settings -> allows(detail.page)
        else -> true
    }

    fun allows(page: SettingsPage): Boolean = when (page) {
        SettingsPage.BRIEFS -> briefs
        SettingsPage.MATTERS -> matters
        else -> true
    }

    companion object {
        val ALL = NavGate(briefs = true, matters = true)
    }
}

/**
 * Where the person is: a destination and a stack of opened things. It is saved with the Activity state, so rotating or folding the phone
 * keeps the place. Only ids are saved (no memory text goes into saved state).
 */
@Stable
class NavState(initialDest: Dest, initialStack: List<Detail>) {
    var dest by mutableStateOf(initialDest)
        private set
    val stack = mutableStateListOf<Detail>().apply { addAll(initialStack) }

    val top: Detail? get() = stack.lastOrNull()

    fun go(to: Dest) { dest = to; stack.clear() }

    /** Pick something from a list: it replaces what was open. */
    fun select(detail: Detail) { stack.clear(); stack.add(detail) }

    /** Open something from inside another detail (a person from a memory): back returns to where it was. */
    fun push(detail: Detail) { if (top != detail) stack.add(detail) }

    /** Open a memory from anywhere (a reminder, a jump): it lands on Home with that memory open. */
    fun openItem(id: String) { dest = Dest.HOME; select(Detail.Item(id)) }

    /** Open a Settings page from anywhere (the Home backup card opens Backup). */
    fun openSettings(page: SettingsPage) { dest = Dest.SETTINGS; select(Detail.Settings(page)) }

    /** Open the brief (a notification was tapped, or the Home button): on Home, over what was open. */
    fun openBrief(detail: Detail.Brief = Detail.Brief()) {
        if (dest != Dest.HOME) { dest = Dest.HOME; stack.clear() }
        val top = top
        if (top is Detail.Brief) stack[stack.lastIndex] = detail else stack.add(detail)
    }

    /** A tapped notification's page ([openSettings]), unless [gate] does not allow it: then Home, with nothing open. */
    fun openSettings(page: SettingsPage, gate: NavGate) { if (gate.allows(page)) openSettings(page) else go(Dest.HOME) }

    /** A tapped brief ([openBrief]), unless the briefs are off: then Home, with nothing open. */
    fun openBrief(detail: Detail.Brief, gate: NavGate) { if (gate.allows(detail)) openBrief(detail) else go(Dest.HOME) }

    /**
     * Closes what [gate] no longer allows (an extra was turned off, or the place was restored from before it was): each such page
     * goes from the stack, and what it was opened from stays.
     */
    fun drop(gate: NavGate) { stack.removeAll { !gate.allows(it) } }

    /** Back: closes the top thing, then leaves Settings for Home. False when there is nowhere left to go back to. */
    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (dest != Dest.HOME) { dest = Dest.HOME; return true }
        return false
    }

    fun closeAll() { stack.clear() }

    // ---- the Day page (D153) ------------------------------------------------------------------------------------------------------

    /** Where the open day is in the stack, or -1. */
    private val dayIndex: Int get() = stack.indexOfLast { it is Detail.Day }

    /** The day open now (the last one in the stack), or null. */
    val day: Detail.Day? get() = stack.getOrNull(dayIndex) as? Detail.Day

    /**
     * Opens the day of [date] over what is open: back returns to it. On a wide screen the day takes the list's place and what was open
     * stays beside it, so a memory and its day are seen together.
     */
    fun openDay(date: LocalDate) {
        val top = top
        if (top is Detail.Day) { if (top.date != date) stack[stack.lastIndex] = Detail.Day(date); return }
        // the same day just below (its memory's date tapped): back to it, not a second copy
        val below = stack.getOrNull(stack.lastIndex - 1)
        if (below is Detail.Day && below.date == date) { stack.removeAt(stack.lastIndex); return }
        if (dest == Dest.SETTINGS) { dest = Dest.HOME; stack.clear() }
        stack.add(Detail.Day(date))
    }

    /** Another day in the open day's place (previous, next, a picked date): what was opened from the old day closes. */
    fun moveDay(date: LocalDate) {
        val i = dayIndex
        if (i < 0) { openDay(date); return }
        while (stack.size > i + 1) stack.removeAt(stack.lastIndex)
        stack[i] = Detail.Day(date)
    }

    /** Filters the open day to [person] (a day person's key, and their graph id when they have one), or shows everyone (null). */
    fun filterDay(person: String?, personId: String?) {
        val i = dayIndex
        if (i < 0) return
        stack[i] = (stack[i] as Detail.Day).copy(person = person, personId = if (person == null) null else personId)
    }

    /** Opens something picked in the open day: it replaces what was opened from the day before, and back returns to the day. */
    fun openFromDay(detail: Detail) {
        val i = dayIndex
        if (i < 0) { push(detail); return }
        while (stack.size > i + 1) stack.removeAt(stack.lastIndex)
        stack.add(detail)
    }

    /**
     * On a wide screen, what shows beside the open day: what was opened from it, else what the day was opened from (a memory whose
     * date was tapped), else nothing.
     */
    val besideDay: Detail? get() {
        val i = dayIndex
        if (i < 0) return top
        if (stack.size > i + 1) return top
        return stack.getOrNull(i - 1)?.takeIf { it !is Detail.Day && it !is Detail.Settings }
    }

    /** True when back closes [besideDay] (it was opened from the day), not the day itself. */
    val besideDayCloses: Boolean get() = dayIndex in 0 until stack.lastIndex

    companion object {
        val Saver: Saver<NavState, Any> = listSaver(
            save = { listOf(it.dest.name) + it.stack.map(Detail::encode) },
            // an unknown or missing destination (state saved by another version, or damaged) falls back to Home; nothing here may throw
            restore = { l ->
                val strings = l.filterIsInstance<String>()
                NavState(Dest.entries.firstOrNull { it.name == strings.firstOrNull() } ?: Dest.HOME, strings.drop(1).mapNotNull(::decodeDetail))
            },
        )
    }
}

@Composable
fun rememberNavState(): NavState = rememberSaveable(saver = NavState.Saver) { NavState(Dest.HOME, emptyList()) }
