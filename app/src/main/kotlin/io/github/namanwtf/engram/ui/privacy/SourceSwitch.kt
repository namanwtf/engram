package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.shortRes
import io.github.namanwtf.engram.ui.common.whyRes
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * One source: icon, name, one plain line, and a switch; the whole row is the switch, so it is easy to hit. The longer explanation is
 * folded away under "More" until asked for.
 */
@Composable
fun SourceSwitch(source: CaptureSource, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    var more by rememberSaveable(source) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(source.icon(), contentDescription = null, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(stringResource(source.labelRes()), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(source.shortRes()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = checked, onCheckedChange = null)
        }
        if (more) Text(stringResource(source.whyRes()), Modifier.padding(start = 40.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { more = !more }, modifier = Modifier.padding(start = 28.dp).heightIn(min = Spacing.minTouch)) {
            Text(stringResource(if (more) R.string.action_less else R.string.action_more))
        }
    }
}
