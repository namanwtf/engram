package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.people.LoopGroup
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.state.LoopActions
import io.github.namanwtf.engram.ui.state.LoopsModel
import io.github.namanwtf.engram.ui.state.LoopsState
import io.github.namanwtf.engram.ui.theme.Spacing

/** Everything open (D180), in two tabs, grouped by person, in the order of due date and age. Shown, never pushed. */
@Composable
fun OpenLoopsScreen(model: LoopsModel, onBack: (() -> Unit)?, onOpenItem: (String) -> Unit, onOpenPerson: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    OpenLoopsContent(state, model, onBack, onOpenItem, onOpenPerson, model::retry)
}

@Composable
fun OpenLoopsContent(
    state: LoopsState, actions: LoopActions, onBack: (() -> Unit)?, onOpenItem: (String) -> Unit, onOpenPerson: (String) -> Unit, onRetry: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    ScreenFrame(title = stringResource(R.string.loops_title), onBack = onBack) {
        ReadableBox {
            Column(Modifier.fillMaxSize()) {
                PrimaryTabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
                    Tab(tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.loops_i_owe_n, state.iOweCount)) }, modifier = Modifier.heightIn(min = Spacing.minTouch))
                    Tab(tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.loops_owed_to_me_n, state.owedCount)) }, modifier = Modifier.heightIn(min = Spacing.minTouch))
                }
                when {
                    state.failed -> LoadError(onRetry)
                    !state.loaded -> Unit
                    else -> {
                        val groups = if (tab == 0) state.iOwe else state.owedToMe
                        LazyColumn(
                            Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.m, end = Spacing.m, top = Spacing.s, bottom = 112.dp),
                            verticalArrangement = Arrangement.spacedBy(Spacing.s),
                        ) {
                            if (groups.isEmpty()) item(key = "empty") {
                                Text(
                                    stringResource(if (tab == 0) R.string.loops_none_i_owe else R.string.loops_none_owed),
                                    style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xl),
                                )
                            }
                            for (g in groups) {
                                item(key = "g-" + g.key) { GroupHeading(g, onOpenPerson) }
                                items(g.loops, key = { "l-" + it.id }) { loop -> LoopRow(loop, actions, onOpenItem, withPerson = false) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The person a group of loops is with: a heading, which opens their page when Engram knows them. */
@Composable
private fun GroupHeading(g: LoopGroup, onOpenPerson: (String) -> Unit) {
    val name = g.name ?: stringResource(R.string.loops_someone)
    val pid = g.personId
    val base = Modifier.fillMaxWidth().padding(top = Spacing.s).heightIn(min = Spacing.minTouch)
    Row(
        if (pid != null) base.clickable(role = Role.Button, onClickLabel = stringResource(R.string.loops_open_person, name)) { onOpenPerson(pid) } else base,
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Initial(name, size = 32)
        Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
    }
}
