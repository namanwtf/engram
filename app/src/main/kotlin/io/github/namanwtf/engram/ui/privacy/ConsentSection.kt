package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.AccessState
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.state.CallsPlacesModel
import io.github.namanwtf.engram.ui.state.LaunchableApp
import io.github.namanwtf.engram.ui.state.PrivacyModel
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * One switch per way of adding things that exists, with what Android allows it, when it last kept something, and for notifications and
 * the calendar the apps and calendars it may read. Turning off stops new things; it does not delete what is there (Forget does).
 */
@Composable
fun ConsentSection(state: PrivacyState, model: PrivacyModel, local: CallsPlacesModel? = null) {
    val context = LocalContext.current
    // access can be taken away in Android's settings at any time: look again each time the screen comes back
    var access by remember { mutableStateOf(ToggleableSources.associateWith { SourceAccess.state(context, it) }) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = ToggleableSources.associateWith { SourceAccess.state(context, it) } }

    SectionHeader(stringResource(R.string.privacy_sources))
    Text(stringResource(R.string.privacy_sources_body), Modifier.padding(horizontal = Spacing.m), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.padding(horizontal = Spacing.m)) {
        for (source in ToggleableSources) {
            val on = state.consents[source] ?: false
            SourceSwitch(source = source, checked = on, onChange = { model.setConsent(source, it) })
            Column(Modifier.padding(start = 40.dp, bottom = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                LastKept(state.lastCaptured[source.wire])
                access[source]?.takeIf { it != AccessState.NOT_NEEDED }?.let { AccessLine(it, on, onFix = { model.fixAccess(source) }) }
                if (source == CaptureSource.NOTIFICATION && on) NotificationApps(state, model)
                if (source == CaptureSource.CALENDAR && on) Calendars(state, model, access[source] == AccessState.GRANTED)
                if ((source == CaptureSource.CALL_LOG || source == CaptureSource.PLACES) && on && local != null) CallsPlacesControls(source, local)
            }
        }
    }
    val picker by model.launchable.collectAsStateWithLifecycle()
    picker?.let { apps -> AppPicker(apps, state, model) }
}

@Composable
private fun LastKept(at: Long?) {
    Text(
        if (at == null) stringResource(R.string.last_kept_never) else stringResource(R.string.last_kept, Format.ago(at)),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun AccessLine(state: AccessState, on: Boolean, onFix: () -> Unit) {
    val text = when {
        state == AccessState.GRANTED -> stringResource(R.string.access_granted)
        on -> stringResource(R.string.access_lost) + " " + stringResource(if (state == AccessState.NEEDS_RESTRICTED_SETTINGS) R.string.access_needs_restricted else R.string.access_needs_permission)
        state == AccessState.NEEDS_RESTRICTED_SETTINGS -> stringResource(R.string.access_needs_restricted)
        else -> stringResource(R.string.access_needs_permission)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(
            text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
            color = if (on && state != AccessState.GRANTED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state != AccessState.GRANTED) TextButton(onClick = onFix, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_fix)) }
    }
}

/** The apps whose notifications are kept. An app stays in the list after it is switched off, so it can be switched on again. */
@Composable
private fun NotificationApps(state: PrivacyState, model: PrivacyModel) {
    Text(stringResource(R.string.privacy_notification_apps), Modifier.padding(top = Spacing.xs), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.notif_apps_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (state.notificationApps.isEmpty()) Text(stringResource(R.string.notif_apps_none), style = MaterialTheme.typography.bodyMedium)
    for (app in state.notificationApps) {
        ChoiceRow(
            title = app.label, subtitle = app.pkg.takeIf { it != app.label }, checked = app.enabled,
            lastKept = state.lastCaptured["notification:${app.pkg}"], onChange = { model.setNotificationApp(app.pkg, it) },
        )
    }
    if (state.droppedNotifications > 0) {
        val n = state.droppedNotifications.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        Text(pluralStringResource(R.plurals.notif_dropped, n, n), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    OutlinedButton(onClick = model::openAppPicker, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_add_apps)) }
}

@Composable
private fun Calendars(state: PrivacyState, model: PrivacyModel, hasAccess: Boolean) {
    Text(stringResource(R.string.privacy_calendars), Modifier.padding(top = Spacing.xs), style = MaterialTheme.typography.titleSmall)
    when {
        !hasAccess -> Text(stringResource(R.string.calendar_no_access), style = MaterialTheme.typography.bodyMedium)
        state.calendars.isEmpty() -> Text(stringResource(R.string.calendar_none), style = MaterialTheme.typography.bodyMedium)
        else -> {
            Text(stringResource(R.string.calendar_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (cal in state.calendars) {
                ChoiceRow(
                    title = cal.name.ifBlank { cal.account }, subtitle = cal.account.takeIf { it.isNotBlank() && it != cal.name }, checked = cal.enabled,
                    lastKept = state.lastCaptured["calendar:${cal.id}"], onChange = { model.setCalendar(cal.id, it) },
                    note = if (cal.needsChoosing) stringResource(R.string.calendar_needs_choosing) else null,
                )
            }
            OutlinedButton(onClick = model::readCalendarNow, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_read_calendar_now)) }
        }
    }
}

/** A row that is a switch as a whole (easy to hit, one item for a screen reader). */
@Composable
private fun ChoiceRow(title: String, subtitle: String?, checked: Boolean, lastKept: Long?, onChange: (Boolean) -> Unit, note: String? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (lastKept != null) Text(stringResource(R.string.last_kept, Format.ago(lastKept)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** Picks apps to keep notifications from, among the apps that have a launcher icon. */
@Composable
private fun AppPicker(apps: List<LaunchableApp>, state: PrivacyState, model: PrivacyModel) {
    val on = state.notificationApps.filter { it.enabled }.map { it.pkg }.toSet()
    AlertDialog(
        onDismissRequest = model::closeAppPicker,
        title = { Text(stringResource(R.string.notif_picker_title)) },
        text = {
            if (apps.isEmpty()) Text(stringResource(R.string.notif_picker_empty))
            else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(apps, key = { it.pkg }) { app ->
                    ChoiceRow(title = app.label, subtitle = app.pkg, checked = app.pkg in on, lastKept = null, onChange = { model.setNotificationApp(app.pkg, it) })
                }
            }
        },
        confirmButton = { TextButton(onClick = model::closeAppPicker, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_done)) } },
    )
}
