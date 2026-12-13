package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.Place
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.item.NameDialog
import io.github.namanwtf.engram.ui.state.CallsPlacesModel
import io.github.namanwtf.engram.ui.state.PauseChoice
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.LocalDate

/**
 * Under the Calls and Places switches (D144, D146): that they stay on the phone, pause with an end, delete an hour or a day, read the call
 * log now, the named places with rename and delete, and what places cost in battery.
 */
@Composable
fun CallsPlacesControls(source: CaptureSource, model: CallsPlacesModel, on: Boolean = true) {
    val state by model.state.collectAsStateWithLifecycle()
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var pausing by rememberSaveable(source) { mutableStateOf(false) }
    var deleting by rememberSaveable(source) { mutableStateOf(false) }
    Text(stringResource(R.string.local_only_note), style = MaterialTheme.typography.bodySmall, color = muted)
    val until = state.pausedUntil[source.wire]?.takeIf { on }
    if (until != null) {
        Text(
            if (until == Long.MAX_VALUE) stringResource(R.string.paused_until_resume) else stringResource(R.string.paused_until, Format.when_(LocalResources.current, until)),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        if (on) {
            if (until == null) OutlinedButton(onClick = { pausing = true }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_pause)) }
            else OutlinedButton(onClick = { model.resume(source) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_resume)) }
        }
        // offered with the source off too: what was kept can be deleted whatever the switch says
        OutlinedButton(onClick = { deleting = true }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_delete_time)) }
        if (source == CaptureSource.CALL_LOG && on) {
            OutlinedButton(onClick = { model.readCallsNow() }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_read_calls_now)) }
        }
    }
    if (source == CaptureSource.PLACES) {
        if (on) {
            if (!state.precise) Text(stringResource(R.string.places_coarse_note), style = MaterialTheme.typography.bodySmall, color = muted)
            Text(stringResource(R.string.places_battery), style = MaterialTheme.typography.bodySmall, color = muted)
            GpsRow(state.gps, state.precise, model::setGps)
        }
        NamedPlaces(state.places.filter { !it.ignored }, model)
    }
    if (pausing) PauseDialog(source, onDismiss = { pausing = false }) { model.pause(source, it); pausing = false }
    if (deleting) DeleteTimeDialog(source, onDismiss = { deleting = false }) { from, to -> model.deleteBetween(source, from, to); deleting = false }
}

@Composable
private fun NamedPlaces(places: List<Place>, model: CallsPlacesModel) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    Text(stringResource(R.string.places_named), Modifier.padding(top = Spacing.xs), style = MaterialTheme.typography.titleSmall)
    if (places.isEmpty()) Text(stringResource(R.string.places_none), style = MaterialTheme.typography.bodyMedium)
    for (p in places) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(p.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            TextButton(onClick = { renaming = p.id }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_rename_place)) }
            TextButton(onClick = { removing = p.id }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    places.firstOrNull { it.id == renaming }?.let { p ->
        NameDialog(stringResource(R.string.name_place_title), p.name, withLabels = true, onDismiss = { renaming = null }) { name, label ->
            model.renamePlace(p.id, name, label); renaming = null
        }
    }
    places.firstOrNull { it.id == removing }?.let { p ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.delete_place_title, p.name)) },
            text = { Text(stringResource(R.string.delete_place_body)) },
            confirmButton = {
                TextButton(onClick = { model.deletePlace(p.id); removing = null }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_delete_place), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** "Use GPS now and then", a row that is a switch as a whole, with its battery cost said plainly. */
@Composable
private fun GpsRow(on: Boolean, precise: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on && precise, enabled = precise, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.places_gps), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.places_gps_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!precise) Text(stringResource(R.string.places_gps_needs_precise), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Switch(checked = on && precise, onCheckedChange = null, enabled = precise)
    }
}

@Composable
private fun PauseDialog(source: CaptureSource, onDismiss: () -> Unit, onPick: (PauseChoice) -> Unit) {
    val choices = listOf(PauseChoice.HOUR to R.string.pause_hour, PauseChoice.TOMORROW to R.string.pause_tomorrow, PauseChoice.UNTIL_RESUMED to R.string.pause_until_resume)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pause_title, stringResource(source.labelRes()))) },
        text = {
            Column {
                for ((choice, res) in choices) {
                    Text(
                        stringResource(res),
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onPick(choice) }.padding(vertical = Spacing.m),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Pick a day of the last 30, then the whole day or one hour of it, then confirm. Nothing after now is offered or deleted (D144). */
@Composable
private fun DeleteTimeDialog(source: CaptureSource, onDismiss: () -> Unit, onDelete: (Long, Long) -> Unit) {
    val resources = LocalResources.current
    val zone = Format.clock.zone
    var dayEpoch by rememberSaveable { mutableStateOf<Long?>(null) }
    var hour by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    val sourceName = stringResource(source.labelRes())
    val day = dayEpoch?.let { LocalDate.ofEpochDay(it) }
    val now = Format.clock.millis()
    fun range(): Pair<Long, Long> {
        val start = day!!.atStartOfDay(zone).toInstant().toEpochMilli()
        val h = hour
        val (from, to) = if (h == null) start to day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        else day.atStartOfDay(zone).plusHours(h.toLong()).toInstant().toEpochMilli().let { it to it + 3_600_000L }
        return from to minOf(to, now) // the whole of today is up to now
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.delete_time_title, sourceName)) },
        text = {
            when {
                day == null -> Column {
                    Text(stringResource(R.string.delete_time_pick_day), style = MaterialTheme.typography.bodyMedium)
                    val today = LocalDate.now(Format.clock)
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items((0L until 30L).map { today.minusDays(it) }, key = { it.toEpochDay() }) { d ->
                            Text(
                                Format.dayHeading(resources, d),
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { dayEpoch = d.toEpochDay() }.padding(vertical = Spacing.m),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
                !confirming -> Column {
                    Text(stringResource(R.string.delete_time_pick_hour), style = MaterialTheme.typography.bodyMedium)
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        item {
                            Text(
                                stringResource(R.string.delete_time_whole_day),
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { hour = null; confirming = true }.padding(vertical = Spacing.m),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                        val hours = (0 until 24).filter { day.atStartOfDay(zone).plusHours(it.toLong()).toInstant().toEpochMilli() < now }
                        items(hours, key = { it }) { h ->
                            val start = day.atStartOfDay(zone).plusHours(h.toLong()).toInstant().toEpochMilli()
                            Text(
                                stringResource(R.string.time_range, Format.time(start), Format.time(start + 3_600_000L)),
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { hour = h; confirming = true }.padding(vertical = Spacing.m),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
                else -> {
                    val (from, to) = range()
                    val dayText = Format.dayHeading(resources, day)
                    Text(
                        if (hour == null) stringResource(R.string.delete_time_confirm_day, sourceName, dayText)
                        else stringResource(R.string.delete_time_confirm_hour, sourceName, dayText, stringResource(R.string.time_range, Format.time(from), Format.time(to))),
                    )
                }
            }
        },
        confirmButton = {
            if (day != null && confirming) {
                TextButton(onClick = { val (from, to) = range(); onDelete(from, to) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}
