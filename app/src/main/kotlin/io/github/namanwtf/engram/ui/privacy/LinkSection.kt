package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.Confirmations
import io.github.namanwtf.engram.ui.common.HardenDialogWindow
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.SecureDialog
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/** Other apps the user allowed (each can be turned off), and what apps asked to do that is waiting for the user's tap. */
@Composable
fun LinkSection(state: PrivacyState, model: PrivacyModel) {
    // a request runs only after a second, deliberate tap: the dialog shows what will happen, in words Engram wrote
    var asking by remember { mutableStateOf<String?>(null) }
    state.pending.firstOrNull { it.id == asking }?.let { p ->
        ConfirmRequestDialog(p, onConfirm = { asking = null; model.confirm(p.id) }, onCancel = { asking = null })
    }
    if (state.pending.isNotEmpty()) {
        SectionHeader(stringResource(R.string.privacy_pending))
        Text(stringResource(R.string.privacy_pending_body), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            for (p in state.pending) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    // the summary is built from the item or card by Engram, never from the asking app
                    Text(p.summary, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.privacy_pending_from, p.caller), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Button(onClick = { asking = p.id }) { Text(stringResource(R.string.privacy_pending_confirm)) }
                        OutlinedButton(onClick = { model.reject(p.id) }) { Text(stringResource(R.string.privacy_pending_reject)) }
                    }
                }
            }
        }
    }
    SectionHeader(stringResource(R.string.privacy_apps))
    Text(stringResource(R.string.privacy_apps_body), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s)) {
        if (state.linkApps.isEmpty()) Text(stringResource(R.string.privacy_apps_none), style = MaterialTheme.typography.bodyMedium)
        for (app in state.linkApps) {
            Text(app.packageName, Modifier.padding(top = Spacing.s), style = MaterialTheme.typography.titleSmall)
            for (c in app.classes) {
                val label = stringResource(classLabel(c.dataClass))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = c.enabled, role = Role.Switch, onValueChange = { model.setLinkClass(app.packageName, c.dataClass, it) }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                        if (!c.enabled) Text(stringResource(R.string.privacy_app_off), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = c.enabled, onCheckedChange = null, modifier = Modifier.padding(start = Spacing.s))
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
