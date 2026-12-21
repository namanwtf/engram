package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.PlacesSource
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.Place
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmConfirmDialog
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.InfoDialog
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.PlainRow
import io.github.namanwtf.engram.ui.common.RowMenuEntry
import io.github.namanwtf.engram.ui.common.RowMoreMenu
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.dialogButtons
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.item.NameDialog
import io.github.namanwtf.engram.ui.state.CallsPlacesModel
import io.github.namanwtf.engram.ui.state.CallsPlacesState
import io.github.namanwtf.engram.ui.state.PauseChoice
import io.github.namanwtf.engram.ui.state.PrivacyModel
import java.time.LocalDate
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Calls and places, from the models: whether each source is on comes from Privacy, the rest from [local]. */
@Composable
fun CallsPlacesScreen(local: CallsPlacesModel, privacy: PrivacyModel, onBack: (() -> Unit)?) {
    val state by local.state.collectAsStateWithLifecycle()
    val consents by privacy.state.collectAsStateWithLifecycle()
    val actions = remember(local) { local.actions() }
    CallsPlacesPage(
        state, callsOn = consents.consents[CaptureSource.CALL_LOG] == true, placesOn = consents.consents[CaptureSource.PLACES] == true,
        actions = actions, onBack = onBack,
    )
}

/**
 * Calls and places (D144, D146): that they stay on this phone; for each, pause with an end (or resume), delete an hour or a day, and
 * read the call log now; for places what they cost in battery, "Use GPS now and then", and the named places with rename and delete.
 * Deleting is offered with a source off too: what was kept can be deleted whatever the switch says.
 */
@Composable
fun CallsPlacesPage(state: CallsPlacesState, callsOn: Boolean, placesOn: Boolean, actions: CallsPlacesActions, onBack: (() -> Unit)?) {
    var pausing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    LazyTitlePage(title = stringResource(R.string.settings_calls_places), onBack = onBack) {
        item(key = "calls") {
            SourceGroup(CaptureSource.CALL_LOG, callsOn, state, actions, onPause = { pausing = it.wire }, onDelete = { deleting = it.wire }, first = true)
        }
        item(key = "places") {
            SourceGroup(CaptureSource.PLACES, placesOn, state, actions, onPause = { pausing = it.wire }, onDelete = { deleting = it.wire }) {
                if (placesOn) {
                    var gpsInfo by rememberSaveable { mutableStateOf(false) }
                    // what GPS now and then does differs below Android 12 (D433)
                    val hourly = PlacesSource.gpsHourly()
                    val body = if (hourly) R.string.places_gps_body_hourly else R.string.places_gps_body
                    if (gpsInfo) InfoDialog(stringResource(R.string.places_gps), stringResource(body)) { gpsInfo = false }
                    SwitchRow(
                        title = stringResource(R.string.places_gps), checked = state.gps && state.precise, onCheckedChange = actions::setGps,
                        enabled = state.precise, summary = stringResource(if (hourly) R.string.places_gps_short_hourly else R.string.places_gps_short),
                        info = { gpsInfo = true }, infoDescription = stringResource(R.string.ui_about_source, stringResource(R.string.places_gps)),
                        warning = if (!state.precise) stringResource(R.string.places_gps_needs_precise) else null,
                    )
                    if (!state.precise) NoteRow(stringResource(R.string.places_coarse_note))
                    NoteRow(stringResource(R.string.places_battery))
                }
            }
        }
        item(key = "named") { NamedPlaces(state.places.filter { !it.ignored }, actions) }
        item(key = "foot") { io.github.namanwtf.engram.ui.common.Footnote(stringResource(R.string.local_only_note)) }
    }
    val sources = listOf(CaptureSource.CALL_LOG, CaptureSource.PLACES)
    sources.firstOrNull { it.wire == pausing }?.let { s -> PauseDialog(s, onDismiss = { pausing = null }) { actions.pause(s, it); pausing = null } }
    sources.firstOrNull { it.wire == deleting }?.let { s ->
        DeleteTimeDialog(s, onDismiss = { deleting = null }) { from, to -> actions.deleteBetween(s, from, to); deleting = null }
    }
}

@Composable
private fun SourceGroup(
    source: CaptureSource,
    on: Boolean,
    state: CallsPlacesState,
    actions: CallsPlacesActions,
    onPause: (CaptureSource) -> Unit,
    onDelete: (CaptureSource) -> Unit,
    first: Boolean = false,
    extra: @Composable () -> Unit = {},
) {
    SettingsGroup(title = stringResource(source.labelRes()), first = first) {
        if (!on) NoteRow(stringResource(R.string.calls_places_off))
        val until = state.pausedUntil[source.wire]?.takeIf { on }
        if (until != null) {
            TextRow(
                if (until == Long.MAX_VALUE) stringResource(R.string.paused_until_resume) else stringResource(R.string.paused_until, Format.when_(LocalResources.current, until)),
                // the person chose the pause: said in the readable grey, not as an error
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary, small = true, live = true,
            )
        }
        if (on) {
            if (until == null) ArrowRow(title = stringResource(R.string.action_pause), onClick = { onPause(source) })
            else ArrowRow(title = stringResource(R.string.action_resume), onClick = { actions.resume(source) })
        }
        ArrowRow(title = stringResource(R.string.action_delete_time), onClick = { onDelete(source) })
        if (source == CaptureSource.CALL_LOG && on) ArrowRow(title = stringResource(R.string.action_read_calls_now), onClick = actions::readCallsNow)
        extra()
    }
}

@Composable
private fun NamedPlaces(places: List<Place>, actions: CallsPlacesActions) {
    var renaming by rememberSaveable { mutableStateOf<String?>(null) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    SettingsGroup(title = stringResource(R.string.places_named)) {
        if (places.isEmpty()) TextRow(stringResource(R.string.places_none), small = true, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        for (p in places) {
            PlainRow(onClick = null, modifier = Modifier.heightIn(min = 56.dp)) {
                Text(p.name, Modifier.weight(1f), fontSize = 17.sp, color = MiuixTheme.colorScheme.onSurface)
                RowMoreMenu(
                    description = stringResource(R.string.ui_more_for, p.name),
                    entries = listOf(
                        RowMenuEntry(stringResource(R.string.action_rename_place), Icons.Outlined.Edit) { renaming = p.id },
                        RowMenuEntry(stringResource(R.string.action_delete_place), Icons.Outlined.Delete, destructive = true) { removing = p.id },
                    ),
                )
            }
        }
    }
    places.firstOrNull { it.id == renaming }?.let { p ->
        NameDialog(stringResource(R.string.name_place_title), p.name, withLabels = true, onDismiss = { renaming = null }) { name, label ->
            actions.renamePlace(p.id, name, label); renaming = null
        }
    }
    places.firstOrNull { it.id == removing }?.let { p ->
        CalmConfirmDialog(
            title = stringResource(R.string.delete_place_title, p.name), text = stringResource(R.string.delete_place_body),
            confirmLabel = stringResource(R.string.action_delete_place), destructive = true,
            onConfirm = { actions.deletePlace(p.id); removing = null }, onDismiss = { removing = null },
        )
    }
}

@Composable
private fun PauseDialog(source: CaptureSource, onDismiss: () -> Unit, onPick: (PauseChoice) -> Unit) {
    val choices = listOf(PauseChoice.HOUR to R.string.pause_hour, PauseChoice.TOMORROW to R.string.pause_tomorrow, PauseChoice.UNTIL_RESUMED to R.string.pause_until_resume)
    CalmDialog(title = stringResource(R.string.pause_title, stringResource(source.labelRes())), onDismiss = onDismiss, buttons = dialogButtons(confirmLabel = stringResource(R.string.action_cancel), onConfirm = onDismiss, onCancel = null)) {
        for ((choice, res) in choices) ArrowRow(title = stringResource(res), onClick = { onPick(choice) })
    }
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
    val buttons = if (day != null && confirming) {
        dialogButtons(confirmLabel = stringResource(R.string.action_delete), onConfirm = { val (f, t) = range(); onDelete(f, t) }, onCancel = onDismiss, destructive = true)
    } else dialogButtons(confirmLabel = stringResource(R.string.action_cancel), onConfirm = onDismiss, onCancel = null)
    CalmDialog(title = stringResource(R.string.delete_time_title, sourceName), onDismiss = onDismiss, buttons = buttons) {
        when {
            day == null -> {
                DialogText(stringResource(R.string.delete_time_pick_day))
                val today = LocalDate.now(Format.clock)
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items((0L until 30L).map { today.minusDays(it) }, key = { it.toEpochDay() }) { d ->
                        ArrowRow(title = Format.dayHeading(resources, d), onClick = { dayEpoch = d.toEpochDay() })
                    }
                }
            }
            !confirming -> {
                DialogText(stringResource(R.string.delete_time_pick_hour))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item { ArrowRow(title = stringResource(R.string.delete_time_whole_day), onClick = { hour = null; confirming = true }) }
                    val hours = (0 until 24).filter { day.atStartOfDay(zone).plusHours(it.toLong()).toInstant().toEpochMilli() < now }
                    items(hours, key = { it }) { h ->
                        val start = day.atStartOfDay(zone).plusHours(h.toLong()).toInstant().toEpochMilli()
                        ArrowRow(title = stringResource(R.string.time_range, Format.time(start), Format.time(start + 3_600_000L)), onClick = { hour = h; confirming = true })
                    }
                }
            }
            else -> {
                val (from, to) = range()
                val dayText = Format.dayHeading(resources, day)
                DialogText(
                    if (hour == null) stringResource(R.string.delete_time_confirm_day, sourceName, dayText)
                    else stringResource(R.string.delete_time_confirm_hour, sourceName, dayText, stringResource(R.string.time_range, Format.time(from), Format.time(to))),
                    color = MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}
