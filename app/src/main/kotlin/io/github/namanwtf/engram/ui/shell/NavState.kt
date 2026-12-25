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

/**
 * Where the person is (D432, replacing D420's two places): Today, the start screen, and Memory, Search and Ask, the tabs at the bottom
 * ([tab]); Settings behind the gear. Search and Ask are the Memory screen with its field ready to type in (to find, or to ask Atom). A
 * place saved with Home (by an older version) comes back on Today.
 */
enum class Dest {
    TODAY, MEMORY, SEARCH, ASK, SETTINGS;

    /** A tab at the bottom (all but Settings). */
    val tab: Boolean get() = this != SETTINGS
}

/**
 * What is open beside or over the list: a note, a capture page or a Settings page. Only ids, so it can be saved and restored. The Day
 * page, the person pages and the open loops page are gone (D340), and so are the brief, What matters and the Extras page (D420): a place
 * saved with one of them (`d:`, `p:`, `l:`, `b:`, `s:MATTERS`, `s:BRIEFS`, `s:EXTRAS`) comes back without it, on what it was opened from
 * or on Memory.
 */
sealed interface Detail {
    data class Item(val id: String) : Detail
    data class Settings(val page: SettingsPage) : Detail
    /** A note opened from the Memory screen (D419): the Note screen, beside the capture page that stays. */
    data class Note(val id: String) : Detail
}

internal fun Detail.encode(): String = when (this) {
    is Detail.Item -> "i:$id"
    is Detail.Settings -> "s:${page.name}"
    is Detail.Note -> "n:$id"
}

/**
 * The other half of [encode]. Anything that is not well formed (empty, wrong prefix, unknown page) is dropped: saved state can come
 * from another version, a page that is gone (a day, a person, the open loops, D340; a brief, What matters, Extras, D420) included.
 */
internal fun decodeDetail(s: String): Detail? = when {
    s.startsWith("i:") && s.length > 2 -> Detail.Item(s.substring(2))
    s.startsWith("n:") && s.length > 2 -> Detail.Note(s.substring(2))
    s.startsWith("s:") -> SettingsPage.parse(s.substring(2))?.let { Detail.Settings(it) }
    else -> null
}

/**
 * Where the person is: a destination and a stack of opened things. It is saved with the Activity state, so rotating or folding the phone
 * keeps the place. Only ids are saved (no memory text goes into saved state).
 */
@Stable
class NavState(initialDest: Dest, initialStack: List<Detail>) {
    var dest by mutableStateOf(initialDest)
        private set

    /** The tab Settings was opened from: back from Settings returns to it (D432). */
    var from by mutableStateOf(Dest.TODAY)
        private set
    val stack = mutableStateListOf<Detail>().apply { addAll(initialStack) }

    val top: Detail? get() = stack.lastOrNull()

    fun go(to: Dest) { if (to == Dest.SETTINGS && dest.tab) from = dest; dest = to; stack.clear() }

    /** Pick something from a list: it replaces what was open. */
    fun select(detail: Detail) { stack.clear(); stack.add(detail) }

    /** Open something from inside another detail (a Settings page from another, a memory from a brief): back returns to where it was. */
    fun push(detail: Detail) { if (top != detail) stack.add(detail) }

    /**
     * The note or capture page [id] was forgotten from where it was open: every page of it goes from the stack, so a capture page
     * opened from its note ("All details") lands on what the note was opened from, not on the note that is gone (D422).
     */
    fun forgotten(id: String) {
        stack.removeAll { (it is Detail.Item && it.id == id) || (it is Detail.Note && it.id == id) }
    }

    /** "All details" on a note (D420): its capture page over the note, so back returns to the note. */
    fun openDetails(id: String) = push(Detail.Item(id))

    /** Open a capture page from anywhere (a jump): it lands on Memory with that page open; back then goes to Today. */
    fun openItem(id: String) { dest = Dest.MEMORY; select(Detail.Item(id)) }

    /** The Memory screen, with nothing open. */
    fun openMemory() = go(Dest.MEMORY)

    /** Memory's search, with nothing open: a name tapped on a note searches for it (D340). */
    fun openSearch() = go(Dest.SEARCH)

    /** Open a Settings page from anywhere (the suggestion on Today opens Backup). */
    fun openSettings(page: SettingsPage) { go(Dest.SETTINGS); select(Detail.Settings(page)) }

    /**
     * Back: closes the top thing; then leaves Settings for the tab it was opened from, and a tab for Today. False on Today with nothing
     * open: the app is left.
     */
    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (dest == Dest.SETTINGS) { dest = from; return true }
        if (dest != Dest.TODAY) { dest = Dest.TODAY; return true }
        return false
    }

    /** The back arrow on the list of Settings pages: the tab Settings was opened from, with nothing open. */
    fun leaveSettings() = go(from)

    fun closeAll() { stack.clear() }

    companion object {
        val Saver: Saver<NavState, Any> = listSaver(
            // where Settings was opened from is saved after the destination as "<TAB" (a detail is "x:..." so the two never meet)
            save = { n -> listOf(n.dest.name) + (if (n.dest == Dest.SETTINGS) listOf("<" + n.from.name) else emptyList()) + n.stack.map(Detail::encode) },
            // an unknown or missing destination (Home, saved by an older version, or damaged state) falls back to Today; nothing here may throw
            restore = { l ->
                val strings = l.filterIsInstance<String>()
                val rest = strings.drop(1)
                NavState(Dest.entries.firstOrNull { it.name == strings.firstOrNull() } ?: Dest.TODAY, rest.mapNotNull(::decodeDetail)).also { n ->
                    rest.firstOrNull { it.startsWith("<") }?.let { f -> Dest.entries.firstOrNull { it.name == f.drop(1) && it.tab } }?.let { n.from = it }
                }
            },
        )
    }
}

@Composable
fun rememberNavState(): NavState = rememberSaveable(saver = NavState.Saver) { NavState(Dest.TODAY, emptyList()) }
