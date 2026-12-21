package io.github.namanwtf.engram.ui.item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.EditLocationAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.CalmTextField
import io.github.namanwtf.engram.ui.common.CardRow
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.common.PillChip
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.callWho
import io.github.namanwtf.engram.ui.common.distanceText
import io.github.namanwtf.engram.ui.common.durationText
import io.github.namanwtf.engram.ui.common.labelRes
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * What a call or a stay holds, on the item screen (D140, D141), in one white card: who and when, or where and when, that it never leaves
 * the phone ("Only on this phone", said in full), and the corrections as rows: who the call was with, the name of the place, and
 * deleting the place with all its stays (in red). [details] false (the Note screen, D431, whose table says who, when and where): only
 * that it never leaves the phone, and the corrections.
 */
@Composable
fun CallStaySection(item: Item, details: Boolean = true) {
    val model = LocalCallsPlaces.current
    val call = item.call
    val stay = item.stay
    if (call == null && stay == null) return
    var naming by rememberSaveable(item.id) { mutableStateOf(false) }
    var deleting by rememberSaveable(item.id) { mutableStateOf(false) }
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    GroupCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (call != null && !details) Text(stringResource(R.string.call_local_only), fontSize = 13.sp, color = muted)
            if (stay != null && !details) Text(stringResource(R.string.stay_local_only), fontSize = 13.sp, color = muted)
            if (call != null && details) {
                Text(stringResource(R.string.call_details), fontSize = 13.sp, color = muted, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.call_who, callWho(call)), fontSize = 17.sp)
                if (call.number.isNotBlank() && call.name != null) Text(stringResource(R.string.call_number, call.number), fontSize = 15.sp)
                Text(stringResource(R.string.call_type, stringResource(call.type.labelRes())), fontSize = 15.sp)
                if (!call.missed) Text(stringResource(R.string.call_length, durationText(call.durationS)), fontSize = 15.sp)
                Text(stringResource(R.string.call_local_only), fontSize = 13.sp, color = muted, modifier = Modifier.padding(top = 4.dp))
            }
            if (stay != null && details) {
                Text(stringResource(R.string.stay_details), fontSize = 13.sp, color = muted, modifier = Modifier.semantics { heading() })
                Text(stay.placeName?.let { stringResource(R.string.stay_place, it) } ?: stringResource(R.string.stay_unnamed_place), fontSize = 17.sp)
                Text(stringResource(R.string.stay_times, Format.dateTime(stay.arrivedAt), Format.dateTime(stay.leftAt)), fontSize = 15.sp)
                Text(stringResource(R.string.stay_accuracy, distanceText(stay.accuracyM)), fontSize = 13.sp, color = muted)
                Text(stringResource(R.string.stay_local_only), fontSize = 13.sp, color = muted, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (model != null) {
            if (call != null) {
                RowDivider()
                CardRow(stringResource(R.string.action_change_name), onClick = { naming = true }, icon = Icons.Outlined.Edit)
            }
            if (stay != null) {
                RowDivider()
                CardRow(
                    stringResource(if (stay.placeName != null) R.string.action_rename_place else R.string.action_name_place), onClick = { naming = true },
                    icon = Icons.Outlined.EditLocationAlt,
                )
                if (stay.placeId != null && stay.placeName != null) {
                    CardRow(stringResource(R.string.action_delete_place), onClick = { deleting = true }, icon = Icons.Outlined.DeleteOutline, destructive = true)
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
            ) { name, label ->
                val placeId = stay.placeId
                if (placeId != null && stay.placeName != null) model.renamePlace(placeId, name, label) else model.namePlace(item.id, name, label)
                naming = false
            }
        }
    }
    if (deleting && model != null && stay?.placeId != null) {
        CalmConfirmDialog(
            title = stringResource(R.string.delete_place_title, stay.placeName.orEmpty()),
            text = stringResource(R.string.delete_place_body),
            confirmLabel = stringResource(R.string.action_delete_place),
            destructive = true,
            onConfirm = { model.deletePlace(stay.placeId!!); deleting = false },
            onDismiss = { deleting = false },
        )
    }
}

/**
 * The label a typed place name stands for: a quick label when the name is that label's text in the phone's language ("Home", "घर"),
 * otherwise none. A place keeps its label only while its name still says it: renaming "Home" to "Office" drops HOME.
 */
fun labelFor(typed: String, quick: Map<PlaceLabel, String>): PlaceLabel =
    quick.entries.firstOrNull { it.value.trim().equals(typed.trim(), ignoreCase = true) }?.key ?: PlaceLabel.OTHER

/** The quick labels of a place and their words (D424): Home, Office (`WORK`), Gym and Hotel. */
val PlaceQuickLabels: List<Pair<PlaceLabel, Int>> = listOf(
    PlaceLabel.HOME to R.string.place_label_home, PlaceLabel.WORK to R.string.place_label_work,
    PlaceLabel.GYM to R.string.place_label_gym, PlaceLabel.HOTEL to R.string.place_label_hotel,
)

/** A name, typed or (for a place) picked from the quick labels ([PlaceQuickLabels]); the label follows the name ([labelFor]). */
@Composable
fun NameDialog(title: String, initial: String, withLabels: Boolean, onDismiss: () -> Unit, onDone: (String, PlaceLabel) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    val quick = PlaceQuickLabels
    val texts = quick.associate { (l, res) -> l to stringResource(res) }
    val label = if (withLabels) labelFor(name, texts) else PlaceLabel.OTHER
    CalmDialog(
        title = title,
        onDismiss = onDismiss,
        buttons = listOf(
            DialogButton(stringResource(R.string.action_cancel), onDismiss),
            DialogButton(stringResource(R.string.action_save), { onDone(name.trim(), label) }, primary = true, enabled = !withLabels || name.isNotBlank()),
        ),
    ) {
        if (withLabels) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((l, res) in quick) {
                    val text = stringResource(res)
                    PillChip(text, selected = label == l, onClick = { name = text })
                }
            }
        }
        CalmTextField(
            value = name, onValueChange = { name = it.take(80) },
            label = stringResource(if (withLabels) R.string.name_place_hint else R.string.call_name_hint), singleLine = true, floatingLabel = true,
        )
    }
}
