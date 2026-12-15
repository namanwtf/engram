package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.link.Confirmations
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.ui.common.HardenDialogWindow
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.RowButtons
import io.github.namanwtf.engram.ui.common.SecureDialog
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SmallButton
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * Other apps (D222): what apps asked to do that waits for the person's tap, then each app the person allowed, with a switch per kind of
 * access (each can be turned off). A request runs only after a second, deliberate tap: the dialog shows what will happen, in words
 * Engram wrote, and is kept out of screenshots.
 */
@Composable
fun LinkPage(state: PrivacyState, actions: PrivacyActions, onBack: (() -> Unit)?) {
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    state.pending.firstOrNull { it.id == asking }?.let { p ->
        ConfirmRequestDialog(p, onConfirm = { asking = null; actions.confirm(p.id) }, onCancel = { asking = null })
    }
    LargeTitlePage(title = stringResource(R.string.privacy_apps), onBack = onBack) {
        loadFailedItem(state.failed, actions::retry)
        if (state.pending.isNotEmpty()) {
            item(key = "pending") {
                SettingsGroup(title = stringResource(R.string.privacy_pending), footer = stringResource(R.string.privacy_pending_body), first = true) {
                    for (p in state.pending) {
                        // the summary is built from the item or card by Engram, never from the asking app
                        TextRow(p.summary)
                        NoteRow(stringResource(R.string.privacy_pending_from, p.caller))
                        RowButtons {
                            SmallButton(stringResource(R.string.privacy_pending_confirm), onClick = { asking = p.id }, primary = true)
                            SmallButton(stringResource(R.string.privacy_pending_reject), onClick = { actions.reject(p.id) })
                        }
                    }
                }
            }
        }
        if (state.linkApps.isEmpty()) {
            item(key = "none") {
                SettingsGroup(first = state.pending.isEmpty(), footer = stringResource(R.string.privacy_apps_body)) {
                    TextRow(stringResource(R.string.privacy_apps_none))
                }
            }
        }
        state.linkApps.forEachIndexed { i, app ->
            item(key = "app-${app.packageName}") {
                SettingsGroup(
                    title = app.packageName, first = i == 0 && state.pending.isEmpty(),
                    footer = if (i == state.linkApps.lastIndex) stringResource(R.string.privacy_apps_body) else null,
                ) {
                    for (c in app.classes) {
                        SwitchRow(
                            title = stringResource(classLabel(c.dataClass)), checked = c.enabled,
                            onCheckedChange = { actions.setLinkClass(app.packageName, c.dataClass, it) },
                            summary = if (!c.enabled) stringResource(R.string.privacy_app_off) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConfirmRequestDialog(p: Confirmations.Pending, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        properties = SecureDialog,
        title = { Text(stringResource(R.string.privacy_pending_sure)) },
        text = {
            HardenDialogWindow()
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(p.summary, style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.privacy_pending_from, p.caller), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.privacy_pending_sure_body), style = MaterialTheme.typography.bodyMedium)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.privacy_pending_confirm)) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun classLabel(c: String) = when (c) {
    DataClass.READ_GENERAL -> R.string.link_class_general
    DataClass.READ_PERSONAL -> R.string.link_class_personal
    DataClass.READ_SENSITIVE -> R.string.link_class_sensitive
    DataClass.WRITE -> R.string.link_class_write
    else -> R.string.link_class_cards
}
