package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.dialogButtons
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.CallsPlacesModel
import io.github.namanwtf.engram.ui.state.CallsPlacesState
import io.github.namanwtf.engram.ui.state.PauseChoice
import io.github.namanwtf.engram.ui.state.PrivacyModel
import java.time.LocalDate
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The call log's kept data, from the models: whether the source is on comes from Privacy, the rest from [local]. */
@Composable
fun CallsPlacesScreen(local: CallsPlacesModel, privacy: PrivacyModel, onBack: (() -> Unit)?) {
    val state by local.state.collectAsStateWithLifecycle()
    val consents by privacy.state.collectAsStateWithLifecycle()
    val actions = remember(local) { local.actions() }
    CallsPlacesPage(
        state, callsOn = consents.consents[CaptureSource.CALL_LOG] == true,
        actions = actions, onBack = onBack,
    )
}

/**
 * The call log (D144, D146): that it stays on this phone; pause with an end (or resume), delete an hour or a day, and read the call log
 * now. Deleting is offered with the source off too: what was kept can be deleted whatever the switch says. (Places was removed in D444,
 * so no location is read; see docs/decisions.md.)
 */
@Composable
fun CallsPlacesPage(state: CallsPlacesState, callsOn: Boolean, actions: CallsPlacesActions, onBack: (() -> Unit)?) {
    var pausing by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    LazyTitlePage(title = stringResource(CaptureSource.CALL_LOG.labelRes()), onBack = onBack) {
        item(key = "calls") {
            SourceGroup(CaptureSource.CALL_LOG, callsOn, state, actions, onPause = { pausing = it.wire }, onDelete = { deleting = it.wire }, first = true)
        }
        item(key = "foot") { io.github.namanwtf.engram.ui.common.Footnote(stringResource(R.string.local_only_note)) }
    }
    val sources = listOf(CaptureSource.CALL_LOG)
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
