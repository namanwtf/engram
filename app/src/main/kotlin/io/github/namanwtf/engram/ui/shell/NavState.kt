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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.namanwtf.engram.R

enum class Dest(val labelRes: Int, val icon: ImageVector, val hasDetail: Boolean) {
    HOME(R.string.dest_home, Icons.Outlined.Home, true),
    TIMELINE(R.string.dest_timeline, Icons.Outlined.History, true),
    SEARCH(R.string.dest_search, Icons.Outlined.Search, true),
    PEOPLE(R.string.dest_people, Icons.Outlined.Groups, true),
    PRIVACY(R.string.dest_privacy, Icons.Outlined.Shield, false),
}

/** What is open beside or over the list: a memory or a person. Only ids, so it can be saved and restored. */
sealed interface Detail {
    data class Item(val id: String) : Detail
    data class Person(val id: String) : Detail
}

internal fun Detail.encode(): String = when (this) { is Detail.Item -> "i:$id"; is Detail.Person -> "p:$id" }
/** The other half of [encode]. Anything that is not a well-formed id (empty, wrong prefix) is dropped: saved state can come from another version. */
internal fun decodeDetail(s: String): Detail? = when {
    s.startsWith("i:") && s.length > 2 -> Detail.Item(s.substring(2))
    s.startsWith("p:") && s.length > 2 -> Detail.Person(s.substring(2))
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

    fun back(): Boolean { if (stack.isEmpty()) return false; stack.removeAt(stack.lastIndex); return true }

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
