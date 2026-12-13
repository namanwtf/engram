package io.github.namanwtf.engram.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.store.NamingCandidate
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.durationText
import io.github.namanwtf.engram.ui.item.NameDialog
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * "Name this place?" (D143): shown when the same unnamed place held stays on two days or more. One tap names it Home, Work or Gym; any
 * other name through the dialog; or never ask about it again.
 */
@Composable
fun NamePlaceCard(c: NamingCandidate, onName: (String, PlaceLabel) -> Unit, onIgnore: () -> Unit) {
    val resources = LocalResources.current
    var naming by rememberSaveable(c.anchorItemId) { mutableStateOf(false) }
    val quick = listOf(PlaceLabel.HOME to R.string.place_label_home, PlaceLabel.WORK to R.string.place_label_work, PlaceLabel.GYM to R.string.place_label_gym)
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = Spacing.m, top = Spacing.m, end = Spacing.m), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(Icons.Outlined.Place, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(stringResource(R.string.name_place_card_title), style = MaterialTheme.typography.titleMedium)
                val days = c.days.joinToString(", ") { Format.dayHeading(resources, it) }
                Text(
                    pluralStringResource(R.plurals.name_place_card_body, c.days.size, c.days.size, durationText(c.totalMs / 1000), days),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    for ((label, res) in quick) {
                        val text = stringResource(res)
                        AssistChip(onClick = { onName(text, label) }, label = { Text(text) }, modifier = Modifier.heightIn(min = Spacing.minTouch))
                    }
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.xs), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onIgnore, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_not_this_place)) }
            TextButton(onClick = { naming = true }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_name_place)) }
        }
    }
    if (naming) {
        NameDialog(stringResource(R.string.name_place_title), "", withLabels = true, onDismiss = { naming = false }) { name, label -> onName(name, label); naming = false }
    }
}
