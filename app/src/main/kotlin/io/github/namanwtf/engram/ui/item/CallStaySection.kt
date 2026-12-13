package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.common.callWho
import io.github.namanwtf.engram.ui.common.distanceText
import io.github.namanwtf.engram.ui.common.durationText
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * What a call or a stay holds, on the item screen (D140, D141): who and when, or where and when, that it never leaves the phone, and the
 * corrections: who the call was with, the name of the place, and deleting the place with all its stays.
 */
@Composable
fun CallStaySection(item: Item) {
    val model = LocalCallsPlaces.current
    val call = item.call
    val stay = item.stay
    if (call == null && stay == null) return
    var naming by rememberSaveable(item.id) { mutableStateOf(false) }
    var deleting by rememberSaveable(item.id) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        val muted = MaterialTheme.colorScheme.onSurfaceVariant
        if (call != null) {
            Text(stringResource(R.string.call_details), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.call_who, callWho(call)), style = MaterialTheme.typography.bodyLarge)
            if (call.number.isNotBlank() && call.name != null) Text(stringResource(R.string.call_number, call.number), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.call_type, stringResource(call.type.labelRes())), style = MaterialTheme.typography.bodyMedium)
            if (!call.missed) Text(stringResource(R.string.call_length, durationText(call.durationS)), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.call_local_only), style = MaterialTheme.typography.bodySmall, color = muted)
            if (model != null) OutlinedButton(onClick = { naming = true }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_change_name)) }
        }
        if (stay != null) {
            Text(stringResource(R.string.stay_details), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(stay.placeName?.let { stringResource(R.string.stay_place, it) } ?: stringResource(R.string.stay_unnamed_place), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.stay_times, Format.dateTime(stay.arrivedAt), Format.dateTime(stay.leftAt)), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.stay_accuracy, distanceText(stay.accuracyM)), style = MaterialTheme.typography.bodySmall, color = muted)
            Text(stringResource(R.string.stay_local_only), style = MaterialTheme.typography.bodySmall, color = muted)
            if (model != null) {
                OutlinedButton(onClick = { naming = true }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(if (stay.placeName != null) R.string.action_rename_place else R.string.action_name_place))
                }
                if (stay.placeId != null && stay.placeName != null) {
                    TextButton(onClick = { deleting = true }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                        Text(stringResource(R.string.action_delete_place), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (naming && model != null) {
        if (call != null) {
            NameDialog(stringResource(R.string.call_name_title), call.name.orEmpty(), withLabels = false, onDismiss = { naming = false }) { name, _ ->
                model.renameCall(item.id, name); naming = false
            }
        } else if (stay != null) {
            NameDialog(
                stringResource(R.string.name_place_title), stay.placeName.orEmpty(), withLabels = true, onDismiss = { naming = false },
                initialLabel = PlaceLabel.parse(stay.placeLabel),
            ) { name, label ->
                val placeId = stay.placeId
                if (placeId != null && stay.placeName != null) model.renamePlace(placeId, name, label) else model.namePlace(item.id, name, label)
                naming = false
            }
        }
    }
    if (deleting && model != null && stay?.placeId != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.delete_place_title, stay.placeName.orEmpty())) },
            text = { Text(stringResource(R.string.delete_place_body)) },
            confirmButton = {
                TextButton(onClick = { model.deletePlace(stay.placeId!!); deleting = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_delete_place), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = false }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/**
 * The label a typed place name stands for: a quick label when the name is that label's text in the phone's language ("Home", "घर"),
 * otherwise the label the place had (a rename keeps it; a new place has none).
 */
fun labelFor(typed: String, quick: Map<PlaceLabel, String>, initial: PlaceLabel): PlaceLabel =
    quick.entries.firstOrNull { it.value.trim().equals(typed.trim(), ignoreCase = true) }?.key ?: initial

/** A name, typed or (for a place) picked from the quick labels Home, Work and Gym. [initialLabel]: the place's label before. */
@Composable
fun NameDialog(title: String, initial: String, withLabels: Boolean, onDismiss: () -> Unit, initialLabel: PlaceLabel = PlaceLabel.OTHER, onDone: (String, PlaceLabel) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val quick = listOf(PlaceLabel.HOME to R.string.place_label_home, PlaceLabel.WORK to R.string.place_label_work, PlaceLabel.GYM to R.string.place_label_gym)
    val texts = quick.associate { (l, res) -> l to stringResource(res) }
    val label = if (withLabels) labelFor(name, texts, initialLabel) else PlaceLabel.OTHER
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (withLabels) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        for ((l, res) in quick) {
                            val text = stringResource(res)
                            FilterChip(
                                selected = label == l, onClick = { name = text }, label = { Text(text) },
                                modifier = Modifier.heightIn(min = Spacing.minTouch),
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(80) },
                    label = { Text(stringResource(if (withLabels) R.string.name_place_hint else R.string.call_name_hint)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(name.trim(), label) }, enabled = !withLabels || name.isNotBlank(), modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}
