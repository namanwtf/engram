package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LabelValue
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.theme.Spacing

/** Where it came from, when, how private it is. Sensitivity is stated in words and can be changed. */
@Composable
fun ItemMeta(item: Item, model: ItemActions) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(Modifier.padding(horizontal = Spacing.m), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Icon(item.source.icon(), contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(item.source.labelRes()), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LabelValue(stringResource(R.string.meta_kept), Format.dateTime(item.createdAt))
        if (item.updatedAt > item.createdAt + 1000) LabelValue(stringResource(R.string.meta_edited), Format.dateTime(item.updatedAt))
        item.dueAt?.let { due ->
            Row(Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) { LabelValue(stringResource(R.string.meta_due), Format.dateTime(due)) }
                TextButton(onClick = { model.clearDue(item.id) }) { Text(stringResource(R.string.action_clear)) }
            }
        }
        item.sender?.let { LabelValue(stringResource(R.string.meta_from), it) }
        item.app?.let { LabelValue(stringResource(R.string.meta_app), it) }
        if (item.direction != Direction.SELF) {
            LabelValue(stringResource(R.string.meta_direction), stringResource(if (item.direction == Direction.INCOMING) R.string.direction_incoming else R.string.direction_outgoing))
        }
        SensitivityRow(item, model)
    }
}

@Composable
private fun SensitivityRow(item: Item, model: ItemActions) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.padding(horizontal = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.meta_privacy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = Spacing.m))
        Box {
            TextButton(onClick = { open = true }) {
                Text(stringResource(item.sensitivity.labelRes()))
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = stringResource(R.string.meta_change_privacy))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (s in Sensitivity.entries) {
                    DropdownMenuItem(
                        text = { Column { Text(stringResource(s.labelRes())); Text(stringResource(sensitivityHint(s)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                        onClick = { open = false; model.setSensitivity(item.id, s) },
                    )
                }
            }
        }
    }
}

private fun sensitivityHint(s: Sensitivity): Int = when (s) {
    Sensitivity.GENERAL -> R.string.sensitivity_general_hint
    Sensitivity.PERSONAL -> R.string.sensitivity_personal_hint
    Sensitivity.SENSITIVE -> R.string.sensitivity_sensitive_hint
}
