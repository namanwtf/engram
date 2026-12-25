package io.github.namanwtf.engram.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The bottom navigation (D445): Home, Notes (the Memory list), People, and Add. It floats over the list with the same fade-into-the-page
 * backdrop as the app's other bottom bar, and leaves the navigation-bar inset clear. It is drawn only over a list, never over an open
 * note or a Settings page, and it does no work of its own: each tab is a plain destination change.
 */
@Composable
fun BottomNav(current: Dest, onHome: () -> Unit, onNotes: () -> Unit, onPeople: () -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val page = MiuixTheme.colorScheme.surface
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(BlockDefaults.BarFade).background(Brush.verticalGradient(listOf(page.copy(alpha = 0f), page))))
        Row(
            Modifier.fillMaxWidth().background(page).padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = inset + 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NavTab(Icons.Outlined.Home, stringResource(R.string.nav_home), current == Dest.HOME, onHome)
            NavTab(Icons.Outlined.Description, stringResource(R.string.nav_notes), current == Dest.MEMORY, onNotes)
            NavTab(Icons.Outlined.Group, stringResource(R.string.nav_people), current == Dest.PEOPLE, onPeople)
            NavTab(Icons.Outlined.Add, stringResource(R.string.nav_add), selected = false, onClick = onAdd, accent = true)
        }
    }
}

/** One tab of [BottomNav]: an icon over a small label, the accent colour when it is the open tab (or [accent], for Add). */
@Composable
private fun RowScope.NavTab(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, accent: Boolean = false) {
    val colors = MiuixTheme.colorScheme
    val tint = if (selected || accent) colors.primary else colors.onSurfaceVariantSummary
    Column(
        Modifier.weight(1f).heightIn(min = Spacing.minTouch)
            .clickable(role = Role.Tab, onClickLabel = label, onClick = onClick)
            .semantics { this.selected = selected; contentDescription = label }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, fontSize = 11.sp, color = tint, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}
