package io.github.namanwtf.engram.ui.brief

import android.text.format.DateFormat
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.ChoiceRow
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.state.BriefModel
import io.github.namanwtf.engram.ui.theme.Spacing
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Settings, "Morning brief and night review", from the model; whether Android lets Engram post is looked at again on each return. */
@Composable
fun BriefSettingsScreen(model: BriefModel, onBack: (() -> Unit)?, onOpenSetup: () -> Unit) {
    val s by model.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var canPost by rememberSaveable { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canPost = BriefNotifier.allowed(context) }
    BriefSettingsContent(s, canPost, makerSettings = SystemScreens.maker != null, onSave = model::save, onOpenSetup = onOpenSetup, onBack = onBack)
}

/**
 * "Morning brief and night review" (D160, D162, D227): each brief a switch with its time under it, what the notification shows as one
 * choice, and whether Android lets Engram post at all. [makerSettings]: this phone's maker has its own settings that may stop the alarm.
 */
@Composable
fun BriefSettingsContent(
    s: BriefSettings,
    canPost: Boolean,
    makerSettings: Boolean,
    onSave: (BriefSettings) -> Unit,
    onOpenSetup: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf<BriefKind?>(null) }
    var moved by rememberSaveable { mutableStateOf<Int?>(null) }
    LargeTitlePage(title = stringResource(R.string.settings_briefs), onBack = onBack) {
        if (!canPost && s.anyOn) {
            item(key = "blocked") {
                SettingsGroup(first = true) {
                    TextRow(stringResource(R.string.brief_settings_blocked), color = MiuixTheme.colorScheme.error, live = true)
                    ArrowRow(title = stringResource(R.string.brief_settings_blocked_fix), onClick = onOpenSetup)
                }
            }
        }
        item(key = "briefs") {
            SettingsGroup(first = canPost || !s.anyOn, footer = stringResource(R.string.brief_settings_intro)) {
                for (kind in BriefKind.entries) {
                    val morning = kind == BriefKind.MORNING
                    SwitchRow(
                        title = stringResource(if (morning) R.string.brief_settings_morning else R.string.brief_settings_night),
                        summary = stringResource(if (morning) R.string.brief_settings_morning_body else R.string.brief_settings_night_body),
                        checked = s.on(kind),
                        onCheckedChange = { on -> onSave(if (morning) s.copy(morningOn = on) else s.copy(nightOn = on)) },
                    )
                    if (s.on(kind)) {
                        val range = BriefSchedule.range(kind)
                        ArrowRow(
                            title = stringResource(R.string.brief_settings_time, clock(context, s.minutes(kind))),
                            summary = stringResource(R.string.brief_settings_time_range, clock(context, range.first), clock(context, range.last)),
                            onClick = { picking = kind },
                        )
                    }
                }
                moved?.let { TextRow(stringResource(R.string.brief_settings_time_moved, clock(context, it)), small = true, live = true) }
            }
        }
        item(key = "mode") {
            SettingsGroup(title = stringResource(R.string.brief_settings_show), footer = stringResource(R.string.brief_settings_lock_screen), modifier = Modifier.selectableGroup()) {
                for ((mode, title, body) in listOf(
                    Triple(BriefMode.LINES, R.string.brief_settings_lines, R.string.brief_settings_lines_body),
                    Triple(BriefMode.COUNTS, R.string.brief_settings_counts, R.string.brief_settings_counts_body),
                )) {
                    ChoiceRow(title = stringResource(title), summary = stringResource(body), selected = s.mode == mode, onClick = { onSave(s.copy(mode = mode)) })
                }
            }
        }
        if (makerSettings) {
            item(key = "maker") {
                SettingsGroup {
                    ArrowRow(title = stringResource(R.string.brief_settings_open_setup), summary = stringResource(R.string.brief_settings_maker), onClick = onOpenSetup)
                }
            }
        }
    }
    picking?.let { kind ->
        TimeDialog(kind, s.minutes(kind), onDismiss = { picking = null }) { minutes ->
            val clamped = BriefSchedule.clamp(kind, minutes)
            moved = clamped.takeIf { it != minutes }
            onSave(if (kind == BriefKind.MORNING) s.copy(morningMinutes = clamped) else s.copy(nightMinutes = clamped))
            picking = null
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
