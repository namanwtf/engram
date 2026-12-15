package io.github.namanwtf.engram.ui.people

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Handshake
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.state.LoopsModel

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

/** The card of [LoopsEntryRow]: the soft-blue handshake, "Open loops" and the counts, and an arrow; one button to TalkBack. */
@Composable
fun LoopsEntryCard(iOwe: Int, owed: Int, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    GroupCard(modifier) {
        ArrowRow(
            title = stringResource(R.string.loops_entry), onClick = onOpen,
            summary = stringResource(R.string.loops_entry_counts, iOwe, owed), icon = Icons.Outlined.Handshake,
        )
    }
}
