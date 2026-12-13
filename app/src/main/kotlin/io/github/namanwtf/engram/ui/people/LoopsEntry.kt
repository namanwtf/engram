package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Handshake
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.state.LoopsModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** The way into the open loops screen from Home: the loops and how to open the screen. There in the app, not in previews and screenshot tests. */
class LoopsEntry(val model: LoopsModel, val open: () -> Unit)

val LocalLoopsEntry = staticCompositionLocalOf<LoopsEntry?> { null }

/** One quiet row: "Open loops, I owe: 2 · Owed to me: 1". Nothing when nothing is open, and never a notification (D180). */
@Composable
fun LoopsEntryRow(entry: LoopsEntry, modifier: Modifier = Modifier, showWhenEmpty: Boolean = false) {
    val state by entry.model.state.collectAsStateWithLifecycle()
    if (!state.loaded || (!showWhenEmpty && state.iOweCount + state.owedCount == 0)) return
    LoopsEntryCard(state.iOweCount, state.owedCount, entry.open, modifier)
}

@Composable
fun LoopsEntryCard(iOwe: Int, owed: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpen).semantics(mergeDescendants = true) {},
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = Spacing.m, vertical = Spacing.s), horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Handshake, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.loops_entry), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.loops_entry_counts, iOwe, owed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
        }
    }
}
