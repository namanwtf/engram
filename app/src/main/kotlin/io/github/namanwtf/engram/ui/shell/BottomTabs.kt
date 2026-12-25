package io.github.namanwtf.engram.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem

/** The tabs at the bottom (D432), in order: Ask only while Atom's AI is on and Atom is on this phone ([ask]). */
fun tabsShown(ask: Boolean): List<Dest> = listOfNotNull(Dest.TODAY, Dest.MEMORY, Dest.SEARCH, if (ask) Dest.ASK else null)

/**
 * The tabs at the bottom (D432): Today, Memory, Search and Ask. The one of [current] is lit; a tap on another opens it with nothing
 * open; a tap on Memory shows its list (the words of a search are cleared, [onMemoryList]).
 */
@Composable
fun BottomTabs(current: Dest, ask: Boolean, onTab: (Dest) -> Unit, modifier: Modifier = Modifier) {
    NavigationBar(modifier = modifier, defaultWindowInsetsPadding = false) {
        for (d in tabsShown(ask)) {
            NavigationBarItem(selected = d == current, onClick = { onTab(d) }, icon = d.icon(), label = stringResource(d.labelRes()))
        }
    }
}

private fun Dest.icon(): ImageVector = when (this) {
    Dest.TODAY -> Icons.Outlined.WbSunny
    Dest.MEMORY -> Icons.Outlined.Inventory2
    Dest.SEARCH -> Icons.Outlined.Search
    Dest.ASK, Dest.SETTINGS -> Icons.Outlined.AutoAwesome
}

private fun Dest.labelRes(): Int = when (this) {
    Dest.TODAY -> R.string.tab_today
    Dest.MEMORY -> R.string.tab_memory
    Dest.SEARCH -> R.string.tab_search
    Dest.ASK, Dest.SETTINGS -> R.string.tab_ask
}
