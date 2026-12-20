package io.github.namanwtf.engram.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.state.ExtrasModel
import io.github.namanwtf.engram.ui.state.ExtrasState

/** Settings, Extras (D300, D301): the models' side of [ExtrasContent]. */
@Composable
fun ExtrasScreen(model: ExtrasModel, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit, onOpenMemory: () -> Unit = {}) {
    val state by model.state.collectAsStateWithLifecycle()
    ExtrasContent(state, model::setBriefs, model::setMatters, onBack, onOpenPage, onOpenMemory)
}

/**
 * One switch per extra, each with a line of what it does; while one is on, a row under it opens its own settings. Off for a new
 * memory; off, it has no screen anywhere and no effect, and what it knows stays (the footnote says so). Under them, a row that opens
 * the new Memory screen (D419), built beside Home until it replaces it.
 */
@Composable
fun ExtrasContent(
    state: ExtrasState, onBriefs: (Boolean) -> Unit, onMatters: (Boolean) -> Unit, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit,
    onOpenMemory: () -> Unit = {},
) {
    LazyTitlePage(title = stringResource(R.string.settings_extras), onBack = onBack) {
        item(key = "briefs") {
            SettingsGroup(first = true) {
                SwitchRow(
                    title = stringResource(R.string.extras_briefs), checked = state.briefs, onCheckedChange = onBriefs,
                    summary = stringResource(R.string.extras_briefs_body), icon = Icons.Outlined.WbSunny,
                )
                if (state.briefs) ArrowRow(title = stringResource(R.string.extras_briefs_open), onClick = { onOpenPage(SettingsPage.BRIEFS) })
            }
        }
        item(key = "matters") {
            SettingsGroup {
                SwitchRow(
                    title = stringResource(R.string.extras_matters), checked = state.matters, onCheckedChange = onMatters,
                    summary = stringResource(R.string.extras_matters_body), icon = Icons.Outlined.FavoriteBorder,
                )
                if (state.matters) ArrowRow(title = stringResource(R.string.extras_matters_open), onClick = { onOpenPage(SettingsPage.MATTERS) })
            }
        }
        item(key = "foot") { Footnote(stringResource(R.string.extras_foot)) }
        item(key = "memory") {
            SettingsGroup {
                ArrowRow(
                    title = stringResource(R.string.extras_memory), summary = stringResource(R.string.extras_memory_body),
                    icon = Icons.Outlined.Inventory2, onClick = onOpenMemory,
                )
            }
        }
    }
}
