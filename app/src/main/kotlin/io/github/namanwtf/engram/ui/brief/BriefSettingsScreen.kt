package io.github.namanwtf.engram.ui.brief

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.brief.BriefNotifier
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefMode
import io.github.namanwtf.engram.core.brief.BriefSchedule
import io.github.namanwtf.engram.core.brief.BriefSettings
import io.github.namanwtf.engram.setup.SystemScreens
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.state.BriefModel
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * Settings, "Morning brief and night review" (D160, D162): each brief on or off with its own time, what the notification shows, and
 * whether Android lets Engram post at all.
 */
@Composable
fun BriefSettingsScreen(model: BriefModel, onBack: (() -> Unit)?, onOpenSetup: () -> Unit) {
    val s by model.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var canPost by rememberSaveable { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canPost = BriefNotifier.allowed(context) }
    var picking by rememberSaveable { mutableStateOf<BriefKind?>(null) }
    var moved by rememberSaveable { mutableStateOf<Int?>(null) }
    ScreenFrame(title = stringResource(R.string.settings_briefs), onBack = onBack) {
        ReadableBox {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.m).padding(bottom = Spacing.xl)) {
                Text(stringResource(R.string.brief_settings_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = Spacing.s))
                if (!canPost && s.anyOn) {
                    Text(stringResource(R.string.brief_settings_blocked), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = Spacing.s))
                    OutlinedButton(onClick = onOpenSetup, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.brief_settings_blocked_fix)) }
                }
                for (kind in BriefKind.entries) {
                    BriefSwitch(kind, s, onChange = { on -> model.save(if (kind == BriefKind.MORNING) s.copy(morningOn = on) else s.copy(nightOn = on)) })
                    if (s.on(kind)) {
                        val time = clock(context, s.minutes(kind))
                        TextButton(
                            onClick = { picking = kind },
                            modifier = Modifier.padding(start = Spacing.s).heightIn(min = Spacing.minTouch),
                        ) { Text(stringResource(R.string.brief_settings_time, time)) }
                        val range = BriefSchedule.range(kind)
                        Text(
                            stringResource(R.string.brief_settings_time_range, clock(context, range.first), clock(context, range.last)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = Spacing.m),
                        )
                    }
                }
                moved?.let { Text(stringResource(R.string.brief_settings_time_moved, clock(context, it)), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = Spacing.s)) }
                SectionHeader(stringResource(R.string.brief_settings_show))
                Column(Modifier.selectableGroup()) {
                    ModeRow(BriefMode.LINES, s.mode, R.string.brief_settings_lines, R.string.brief_settings_lines_body) { model.save(s.copy(mode = it)) }
                    ModeRow(BriefMode.COUNTS, s.mode, R.string.brief_settings_counts, R.string.brief_settings_counts_body) { model.save(s.copy(mode = it)) }
                }
                Text(stringResource(R.string.brief_settings_lock_screen), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = Spacing.s))
                if (SystemScreens.maker != null) {
                    Text(stringResource(R.string.brief_settings_maker), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = Spacing.s))
                    TextButton(onClick = onOpenSetup, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.brief_settings_open_setup)) }
                }
            }
        }
    }
    picking?.let { kind ->
        TimeDialog(kind, s.minutes(kind), onDismiss = { picking = null }) { minutes ->
            val clamped = BriefSchedule.clamp(kind, minutes)
            moved = clamped.takeIf { it != minutes }
            model.save(if (kind == BriefKind.MORNING) s.copy(morningMinutes = clamped) else s.copy(nightMinutes = clamped))
            picking = null
        }
    }
}

@Composable
private fun BriefSwitch(kind: BriefKind, s: BriefSettings, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(value = s.on(kind), role = Role.Switch, onValueChange = onChange).padding(vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(if (kind == BriefKind.MORNING) R.string.brief_settings_morning else R.string.brief_settings_night), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (kind == BriefKind.MORNING) R.string.brief_settings_morning_body else R.string.brief_settings_night_body),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = s.on(kind), onCheckedChange = null)
    }
}

@Composable
private fun ModeRow(mode: BriefMode, current: BriefMode, title: Int, body: Int, onPick: (BriefMode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).selectable(selected = mode == current, role = Role.RadioButton, onClick = { onPick(mode) }).padding(vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        RadioButton(selected = mode == current, onClick = null)
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeDialog(kind: BriefKind, minutes: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    val state = rememberTimePickerState(minutes / 60, minutes % 60, DateFormat.is24HourFormat(context))
    val name = stringResource(if (kind == BriefKind.MORNING) R.string.brief_settings_morning else R.string.brief_settings_night)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.brief_settings_time_change, name)) },
        text = { TimePicker(state) },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_ok_time)) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) } },
    )
}

private fun clock(context: android.content.Context, minutes: Int): String {
    val t = LocalTime.of(minutes / 60, minutes % 60)
    return if (DateFormat.is24HourFormat(context)) t.format(DateTimeFormatter.ofPattern("HH:mm")) else t.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
}
