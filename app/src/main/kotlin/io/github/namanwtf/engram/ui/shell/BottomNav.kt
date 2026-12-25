package io.github.namanwtf.engram.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Home
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.GlassEdge
import io.github.namanwtf.engram.ui.common.LocalGlassState
import io.github.namanwtf.engram.ui.common.glassBar
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem

/**
 * The bottom navigation (D445, D446): Home, Notes (the Memory list), People, and Add, drawn with miuix's own [NavigationBar] so it is the
 * genuine HyperOS bar — the same bar shape, insets and selected-tint the system uses. Over it rides the suite's glass look (D446): when a
 * [LocalGlassState] is in scope (every list screen), the bar's own fill is cleared and a frosted/translucent band is drawn behind it
 * instead, so the list shows through. It is shown only over a list (Home, Notes, People), never over an open note or a Settings page, and
 * it does no work of its own: Home/Notes/People switch destination, Add opens the capture pill. Add is never a "current" tab; it is an
 * action that happens to live in the bar.
 */
@Composable
fun BottomNav(current: Dest, onHome: () -> Unit, onNotes: () -> Unit, onPeople: () -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val glass = LocalGlassState.current
    val tabs: @Composable RowScope.() -> Unit = {
        NavigationBarItem(selected = current == Dest.HOME, onClick = onHome, icon = Icons.Outlined.Home, label = stringResource(R.string.nav_home))
        NavigationBarItem(selected = current == Dest.MEMORY, onClick = onNotes, icon = Icons.Outlined.Description, label = stringResource(R.string.nav_notes))
        NavigationBarItem(selected = current == Dest.PEOPLE, onClick = onPeople, icon = Icons.Outlined.Group, label = stringResource(R.string.nav_people))
        NavigationBarItem(selected = false, onClick = onAdd, icon = Icons.Outlined.Add, label = stringResource(R.string.nav_add))
    }
    if (glass != null) {
        Box(modifier.glassBar(glass, GlassEdge.Bottom)) {
            NavigationBar(color = Color.Transparent, showDivider = false, content = tabs)
        }
    } else {
        NavigationBar(modifier = modifier, content = tabs)
    }
}
