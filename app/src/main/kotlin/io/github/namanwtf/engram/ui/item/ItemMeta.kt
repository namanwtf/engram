package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.ItemActions
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.material3.Text as MaterialText

/** Where it came from, when, how private it is. Sensitivity is stated in words and can be changed. */
@Composable
fun ItemMeta(item: Item, model: ItemActions) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(item.source.icon(), contentDescription = null, modifier = Modifier.size(20.dp), tint = muted)
            Text(stringResource(item.source.labelRes()), fontSize = 15.sp, color = muted)
        }
        MetaLine(stringResource(R.string.meta_kept), Format.dateTime(item.createdAt))
        if (item.updatedAt > item.createdAt + 1000) MetaLine(stringResource(R.string.meta_edited), Format.dateTime(item.updatedAt))
        item.dueAt?.let { due ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { MetaLine(stringResource(R.string.meta_due), Format.dateTime(due)) }
                QuietTextButton(stringResource(R.string.action_clear), onClick = { model.clearDue(item.id) }, modifier = Modifier.padding(end = 4.dp))
            }
        }
        item.sender?.let { MetaLine(stringResource(R.string.meta_from), it) }
        item.app?.let { MetaLine(stringResource(R.string.meta_app), it) }
        if (item.direction != Direction.SELF) {
            MetaLine(stringResource(R.string.meta_direction), stringResource(if (item.direction == Direction.INCOMING) R.string.direction_incoming else R.string.direction_outgoing))
        }
        SensitivityRow(item, model)
    }
}

/** A label and its value on one line, the label grey. */
@Composable
private fun MetaLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(label, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.widthIn(min = 96.dp, max = 140.dp))
        Text(value, fontSize = 14.sp)
    }
}

@Composable
private fun SensitivityRow(item: Item, model: ItemActions) {
    var open by remember { mutableStateOf(false) }
    val change = stringResource(R.string.meta_change_privacy)
    val current = stringResource(item.sensitivity.labelRes())
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.meta_privacy), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.widthIn(min = 96.dp, max = 140.dp))
        Box {
            Row(
                Modifier.heightIn(min = Spacing.minTouch).clickable(role = Role.Button) { open = true }.semantics(mergeDescendants = true) { contentDescription = "$current. $change" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(current, fontSize = 14.sp, color = MiuixTheme.colorScheme.primary)
                Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, tint = MiuixTheme.colorScheme.primary)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(16.dp)) {
                for (s in Sensitivity.entries) {
                    DropdownMenuItem(
                        text = {
                            Column {
                                MaterialText(stringResource(s.labelRes()))
                                MaterialText(stringResource(sensitivityHint(s)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        onClick = { open = false; model.setSensitivity(item.id, s) },
                        modifier = Modifier.heightIn(min = Spacing.minTouch),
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
