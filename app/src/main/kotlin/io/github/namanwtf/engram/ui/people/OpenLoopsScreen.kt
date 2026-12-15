package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.Monogram
import io.github.namanwtf.engram.ui.common.SegmentedPill
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.LoopActions
import io.github.namanwtf.engram.core.people.LoopGroup
import io.github.namanwtf.engram.ui.state.LoopsModel
import io.github.namanwtf.engram.ui.state.LoopsState
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Everything open (D180), in two tabs, grouped by person, in the order of due date and age. Shown, never pushed. */
@Composable
fun OpenLoopsScreen(model: LoopsModel, onBack: (() -> Unit)?, onOpenItem: (String) -> Unit, onOpenPerson: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    OpenLoopsContent(state, model, onBack, onOpenItem, onOpenPerson, model::retry)
}

/**
 * Open loops (D229): the large title, the two tabs as one pill (I owe, Owed to me), then a card per person (their monogram and name over
 * it, a tap opens their page) with a row per loop, the circle being Done.
 */
@Composable
fun OpenLoopsContent(
    state: LoopsState, actions: LoopActions, onBack: (() -> Unit)?, onOpenItem: (String) -> Unit, onOpenPerson: (String) -> Unit, onRetry: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LargeTitlePage(title = stringResource(R.string.loops_title), onBack = onBack) {
        item(key = "tabs") {
            SegmentedPill(
                options = listOf(stringResource(R.string.loops_i_owe_n, state.iOweCount) to null, stringResource(R.string.loops_owed_to_me_n, state.owedCount) to null),
                selected = tab, onSelect = { tab = it }, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            )
        }
        loadFailedItem(state.failed, onRetry)
        if (state.failed || !state.loaded) return@LargeTitlePage
        val groups = if (tab == 0) state.iOwe else state.owedToMe
        if (groups.isEmpty()) item(key = "empty-$tab") {
            Footnote(stringResource(if (tab == 0) R.string.loops_none_i_owe else R.string.loops_none_owed), Modifier.padding(top = Spacing.l), center = true)
        }
        for (g in groups) {
            item(key = "g-$tab-" + g.key) {
                Column {
                    GroupHeading(g, onOpenPerson)
                    GroupCard { for (loop in g.loops) LoopRow(loop, actions, onOpenItem, withPerson = false) }
                }
            }
        }
    }
}

/** The person a group of loops is with: their monogram and name, a heading, which opens their page when Engram knows them. */
@Composable
private fun GroupHeading(g: LoopGroup, onOpenPerson: (String) -> Unit) {
    val name = g.name ?: stringResource(R.string.loops_someone)
    val pid = g.personId
    val base = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp).heightIn(min = Spacing.minTouch)
    Row(
        if (pid != null) base.clickable(role = Role.Button, onClickLabel = stringResource(R.string.loops_open_person, name)) { onOpenPerson(pid) } else base,
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Monogram(name, 28.dp)
        Text(
            name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.semantics { heading() },
        )
    }
}
