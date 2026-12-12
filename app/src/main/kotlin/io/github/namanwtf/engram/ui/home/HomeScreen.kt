package io.github.namanwtf.engram.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.ItemRow
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.CaptureModel
import io.github.namanwtf.engram.ui.state.HomeModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** "Today": what needs a look, what is coming up, and a field to jot something down. Quiet when there is nothing. */
@Composable
fun HomeScreen(
    model: HomeModel,
    capture: CaptureModel,
    selectedItemId: String?,
    onOpenItem: (String) -> Unit,
    onLock: () -> Unit,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val pending by model.pendingConfirm.collectAsStateWithLifecycle()
    var laterOpen by rememberSaveable { mutableStateOf(false) }
    val resources = LocalResources.current

    ScreenFrame(
        title = stringResource(R.string.dest_home),
        actions = {
            IconButton(onClick = onLock) { Icon(Icons.Outlined.Lock, contentDescription = stringResource(R.string.home_lock_now)) }
        },
    ) {
        ReadableBox {
            LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                item(key = "quick") { QuickCapture(capture, Modifier.padding(horizontal = Spacing.m)) }

                if (state.failed) item(key = "failed") { LoadError(model::retry) }

                if (state.loaded && state.cards.isEmpty() && state.upcoming.isEmpty() && state.later.isEmpty()) {
                    item(key = "empty") {
                        EmptyState(Icons.Outlined.Inbox, stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_body))
                    }
                }

                if (state.cards.isNotEmpty()) {
                    item(key = "cards-h") { SectionHeader(stringResource(R.string.home_cards)) }
                    items(state.cards, key = { "card-" + it.id }) { card ->
                        CardView(card, model::onCardAction, Modifier.padding(horizontal = Spacing.m))
                    }
                }

                if (state.upcoming.isNotEmpty()) {
                    item(key = "up-h") { SectionHeader(stringResource(R.string.home_upcoming)) }
                    items(state.upcoming, key = { "up-" + it.id }) { item ->
                        ItemRow(
                            item,
                            onClick = { onOpenItem(item.id) },
                            supporting = item.dueAt?.let { Format.when_(resources, it) },
                            selected = item.id == selectedItemId,
                        )
                    }
                }

                if (state.later.isNotEmpty()) {
                    item(key = "later-h") {
                        TextButton(onClick = { laterOpen = !laterOpen }, Modifier.padding(horizontal = Spacing.s)) {
                            Icon(if (laterOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                            Text(pluralStringResource(R.plurals.home_later, state.later.size, state.later.size), Modifier.padding(start = Spacing.s))
                        }
                    }
                    if (laterOpen) items(state.later, key = { "later-" + it.id }) { card ->
                        CardView(card, model::onCardAction, Modifier.padding(horizontal = Spacing.m))
                    }
                }
                item(key = "end") { Spacer(Modifier.height(88.dp)) }
            }
        }
    }

    pending?.let { p ->
        ConfirmCardActionDialog(p, onConfirm = model::confirmPending, onDismiss = model::cancelPending)
    }
}
