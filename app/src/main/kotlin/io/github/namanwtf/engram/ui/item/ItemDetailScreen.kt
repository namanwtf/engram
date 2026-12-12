package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.ui.common.ConfirmDialog
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.headline
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.ItemLoad
import io.github.namanwtf.engram.ui.state.ItemModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** One memory with everything Engram derived from it, and the tools to correct or forget it. */
@Composable
fun ItemDetailScreen(
    itemId: String,
    model: ItemModel,
    onBack: (() -> Unit)?,
    onOpenPerson: (String) -> Unit,
    onGone: () -> Unit,
) {
    val load by remember(itemId) { model.detail(itemId) }.collectAsStateWithLifecycle(initialValue = ItemLoad.Loading)
    var editing by remember(itemId) { mutableStateOf(false) }
    var forgetting by remember(itemId) { mutableStateOf(false) }

    val ready = load as? ItemLoad.Ready
    ScreenFrame(
        title = ready?.detail?.item?.kind?.let { stringResource(it.labelRes()) } ?: stringResource(R.string.item_title),
        onBack = onBack,
        actions = {
            if (ready != null) {
                IconButton(onClick = { editing = true }) { Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.item_edit)) }
                IconButton(onClick = { forgetting = true }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = stringResource(R.string.item_forget)) }
            }
        },
    ) {
        ReadableBox {
            when (load) {
                ItemLoad.Loading -> Unit
                ItemLoad.Failed -> LoadError(model::retry)
                ItemLoad.Gone -> EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.item_gone_title), stringResource(R.string.item_gone_body))
                is ItemLoad.Ready -> {
                    val d = (load as ItemLoad.Ready).detail
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        ItemBody(d.item)
                        if (d.item.kind == ItemKind.VOICE) VoiceSection(d, model)
                        TextFromImageSection(d, model)
                        ItemMeta(d.item, model)
                        FactsSection(d, model)
                        CommitmentsSection(d, model)
                        LinksSection(d, model, onOpenPerson)
                        AttachmentsSection(d.item)
                        OutlinedButton(
                            onClick = { forgetting = true },
                            modifier = Modifier.padding(horizontal = Spacing.m).fillMaxWidth().padding(top = Spacing.s),
                        ) { Text(stringResource(R.string.item_forget), color = MaterialTheme.colorScheme.error) }
                        Spacer(Modifier.height(Spacing.m))
                    }
                    if (editing) EditItemDialog(d.item, onSave = { t, x -> model.saveText(d.item, t, x); editing = false }, onDismiss = { editing = false })
                    if (forgetting) {
                        ConfirmDialog(
                            title = stringResource(R.string.item_forget_title),
                            text = stringResource(R.string.item_forget_body),
                            confirmLabel = stringResource(R.string.action_forget),
                            destructive = true,
                            onConfirm = { forgetting = false; model.forget(itemId, onGone) },
                            onDismiss = { forgetting = false },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ItemBody(item: io.github.namanwtf.engram.core.model.Item) {
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (item.title.isNotBlank()) Text(item.title, style = MaterialTheme.typography.titleLarge)
                if (item.kind == ItemKind.VOICE) Unit // the transcript is shown with the recording, with where it came from
                else if (item.text.isNotBlank()) Text(item.text, style = MaterialTheme.typography.bodyLarge)
                // a picture whose text was read shows it in "Text from image" below, so "no text" is not said here
                else if (item.title.isBlank() && item.recognized.isEmpty()) Text(item.headline().ifEmpty { stringResource(R.string.item_no_text) }, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
