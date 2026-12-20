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

/**
 * Two places (D102): Home, and Settings behind the gear. And, beside them while it is built (D419), the new Memory screen: opened from
 * Settings, Extras; back from it is Home.
 */
enum class Dest { HOME, SETTINGS, MEMORY }

/**
 * What is open beside or over the list: a memory, a Settings page or a brief. Only ids and a date, so it can be saved and restored.
 * The Day page, the person pages and the open loops page are gone (D340): a place saved with one of them (`d:`, `p:`, `l:`) comes back
 * without it, on what it was opened from (a capture) or on Home.
 */
sealed interface Detail {
    data class Item(val id: String) : Detail
    data class Settings(val page: SettingsPage) : Detail
    /** The morning brief or the night review (D164): [kind] is its wire name, [date] its date; both null for the brief of now. */
    data class Brief(val kind: String? = null, val date: LocalDate? = null) : Detail
    /** A note opened from the Memory screen (D419): the new Note screen, beside the capture page that stays. */
    data class Note(val id: String) : Detail
}

internal fun Detail.encode(): String = when (this) {
    is Detail.Item -> "i:$id"
    is Detail.Settings -> "s:${page.name}"
    is Detail.Brief -> "b:" + (if (kind != null && date != null) "$kind:$date" else "")
    is Detail.Note -> "n:$id"
}

/**
 * The other half of [encode]. Anything that is not well formed (empty, wrong prefix, unknown page) is dropped: saved state can come
 * from another version, a page that is gone (a day, a person, the open loops, D340) included.
 */
internal fun decodeDetail(s: String): Detail? = when {
    s.startsWith("i:") && s.length > 2 -> Detail.Item(s.substring(2))
    s.startsWith("n:") && s.length > 2 -> Detail.Note(s.substring(2))
    s.startsWith("s:") -> SettingsPage.entries.firstOrNull { it.name == s.substring(2) }?.let { Detail.Settings(it) }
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

    /** Open something from inside another detail (a Settings page from another, a memory from a brief): back returns to where it was. */
    fun push(detail: Detail) { if (top != detail) stack.add(detail) }

    /** Open a memory from anywhere (a reminder, a jump): it lands on Home with that memory open. */
    fun openItem(id: String) { dest = Dest.HOME; select(Detail.Item(id)) }

    /** The Memory screen (D419), with nothing open. */
    fun openMemory() = go(Dest.MEMORY)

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

    /** Home with nothing open: where a link to a page that is gone (a day, the open loops, D340) leads. */
    fun home() = go(Dest.HOME)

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
