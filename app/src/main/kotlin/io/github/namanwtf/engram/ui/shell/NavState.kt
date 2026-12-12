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

/** Two places only (D102): Home, and Settings behind the gear. */
enum class Dest { HOME, SETTINGS }

/** What is open beside or over the list: a memory, a person or a Settings page. Only ids, so it can be saved and restored. */
sealed interface Detail {
    data class Item(val id: String) : Detail
    data class Person(val id: String) : Detail
    data class Settings(val page: SettingsPage) : Detail
}

internal fun Detail.encode(): String = when (this) {
    is Detail.Item -> "i:$id"
    is Detail.Person -> "p:$id"
    is Detail.Settings -> "s:${page.name}"
}

/** The other half of [encode]. Anything that is not well formed (empty, wrong prefix, unknown page) is dropped: saved state can come from another version. */
internal fun decodeDetail(s: String): Detail? = when {
    s.startsWith("i:") && s.length > 2 -> Detail.Item(s.substring(2))
    s.startsWith("p:") && s.length > 2 -> Detail.Person(s.substring(2))
    s.startsWith("s:") -> SettingsPage.entries.firstOrNull { it.name == s.substring(2) }?.let { Detail.Settings(it) }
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

    /** Open something from inside another detail (a person from a memory): back returns to where it was. */
    fun push(detail: Detail) { if (top != detail) stack.add(detail) }

    /** Open a memory from anywhere (a reminder, a jump): it lands on Home with that memory open. */
    fun openItem(id: String) { dest = Dest.HOME; select(Detail.Item(id)) }

    /** Open a Settings page from anywhere (the Home backup card opens Backup). */
    fun openSettings(page: SettingsPage) { dest = Dest.SETTINGS; select(Detail.Settings(page)) }

    /** Back: closes the top thing, then leaves Settings for Home. False when there is nowhere left to go back to. */
    fun back(): Boolean {
        if (stack.isNotEmpty()) { stack.removeAt(stack.lastIndex); return true }
        if (dest != Dest.HOME) { dest = Dest.HOME; return true }
        return false
    }

    fun closeAll() { stack.clear() }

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
