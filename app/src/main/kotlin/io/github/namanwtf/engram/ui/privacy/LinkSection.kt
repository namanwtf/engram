package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/** Other apps the user allowed (each can be turned off), and what apps asked to do that is waiting for the user's tap. */
@Composable
fun LinkSection(state: PrivacyState, model: PrivacyModel) {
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
                        Button(onClick = { model.confirm(p.id) }) { Text(stringResource(R.string.privacy_pending_confirm)) }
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
            for (cls in app.classes) {
                val label = stringResource(classLabel(cls))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = true, role = Role.Switch, onValueChange = { model.revokeLink(app.packageName, cls) }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = true, onCheckedChange = null, modifier = Modifier.padding(start = Spacing.s))
                }
            }
        }
    }
}

private fun classLabel(c: String) = when (c) {
    DataClass.READ_GENERAL -> R.string.link_class_general
    DataClass.READ_PERSONAL -> R.string.link_class_personal
    DataClass.READ_SENSITIVE -> R.string.link_class_sensitive
    DataClass.WRITE -> R.string.link_class_write
    else -> R.string.link_class_cards
}
