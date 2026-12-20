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
 * Two places (D420, replacing D102's Home): Memory, the start screen, and Settings behind its gear. Home, For you and the brief are gone;
 * a place saved with Home (by an older version) comes back on Memory.
 */
enum class Dest { MEMORY, SETTINGS }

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
    val stack = mutableStateListOf<Detail>().apply { addAll(initialStack) }

    val top: Detail? get() = stack.lastOrNull()

    fun go(to: Dest) { dest = to; stack.clear() }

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

    /** Open a capture page from anywhere (a jump): it lands on Memory with that page open. */
    fun openItem(id: String) { dest = Dest.MEMORY; select(Detail.Item(id)) }

    /** The Memory screen, with nothing open. */
    fun openMemory() = go(Dest.MEMORY)

    /** Open a Settings page from anywhere (the backup card on Memory opens Backup). */
    fun openSettings(page: SettingsPage) { dest = Dest.SETTINGS; select(Detail.Settings(page)) }

    /** Back: closes the top thing, then leaves Settings for Memory. False when there is nowhere left to go back to. */
    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (dest != Dest.MEMORY) { dest = Dest.MEMORY; return true }
        return false
    }

    fun closeAll() { stack.clear() }

    companion object {
        val Saver: Saver<NavState, Any> = listSaver(
            save = { listOf(it.dest.name) + it.stack.map(Detail::encode) },
            // an unknown or missing destination (Home, saved by an older version, or damaged state) falls back to Memory; nothing here may throw
            restore = { l ->
                val strings = l.filterIsInstance<String>()
                NavState(Dest.entries.firstOrNull { it.name == strings.firstOrNull() } ?: Dest.MEMORY, strings.drop(1).mapNotNull(::decodeDetail))
            },
        )
    }
}

@Composable
fun rememberNavState(): NavState = rememberSaveable(saver = NavState.Saver) { NavState(Dest.MEMORY, emptyList()) }
