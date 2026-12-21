package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.AccessState
import io.github.namanwtf.engram.capture.CaptureWidget
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.InfoDialog
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.PlainRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.common.dialogButtons
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.shortRes
import io.github.namanwtf.engram.ui.common.whyRes
import io.github.namanwtf.engram.ui.settings.OriginalsTrial
import io.github.namanwtf.engram.ui.settings.ScreenshotsReading
import io.github.namanwtf.engram.ui.settings.ShotsActions
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.settings.shownOnSources
import io.github.namanwtf.engram.ui.setup.ProblemRow
import io.github.namanwtf.engram.ui.state.ShotsState
import io.github.namanwtf.engram.ui.state.LaunchableApp
import io.github.namanwtf.engram.ui.state.PrivacyState
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the health part of Sources can ask for (D122, D417); nothing by default. */
interface SourceHealthActions {
    /** The one tap that may fix a problem. */
    fun fix(p: HealthProblem) {}
    /** "That's normal" on a quiet source. */
    fun normal(p: HealthProblem.Quiet) {}
    /** "Keep Engram running": battery saving and the maker's own settings. */
    fun openRunning() {}
}

/**
 * What the phone stopped, shown on Sources (D422): every problem of the health report but the screenshots' text, which has its own
 * group there. Empty when nothing is wrong, or before the report is made.
 */
fun sourceProblems(health: HealthReport?): List<HealthProblem> =
    health?.problems.orEmpty().filter { it !is HealthProblem.TextWaiting && it !is HealthProblem.TextFailed }

/**
 * Sources, what Engram keeps, each on or off (plan screen 4, D422; D222 before). On top, what the phone stopped (D122), each in its own
 * card with the one tap that may fix it. Then one card of switches, one per way of adding things, each with one plain line, when it
 * last kept something, and an About button for the longer reason; a source that is on but no longer allowed by Android says so in red,
 * with Fix. Then the screenshots' text ([shots], its own page before), what the retention of originals would free (D427, a trial run that
 * deletes nothing), the apps whose notifications are kept and the calendars that
 * are read, each a switch; rows to Calls and places and to "Keep Engram running"; and the home-screen widget. Turning off stops new
 * things; it does not delete what is there (Forget does). [access]: what Android allows each source now.
 */
@Composable
fun SourcesPage(
    state: PrivacyState,
    access: Map<CaptureSource, AccessState>,
    actions: PrivacyActions,
    onBack: (() -> Unit)?,
    onOpenCallsPlaces: () -> Unit,
    health: HealthReport? = null,
    labels: Map<String, String> = emptyMap(),
    healthActions: SourceHealthActions = object : SourceHealthActions {},
    shots: ShotsState? = null,
    reading: Boolean = false,
    shotsActions: ShotsActions = object : ShotsActions {},
) {
    var about by rememberSaveable { mutableStateOf<String?>(null) }
    var widgetSteps by rememberSaveable { mutableStateOf(false) }
    val problems = sourceProblems(health)
    LazyTitlePage(title = stringResource(R.string.settings_sources), onBack = onBack) {
        loadFailedItem(state.failed, actions::retry)
        for (p in problems) {
            item(key = "problem-${p.key}-${p.fix}") {
                ProblemRow(
                    p, labels, onFix = { healthActions.fix(p) }, modifier = Modifier.padding(bottom = 12.dp),
                    onNormal = (p as? HealthProblem.Quiet)?.let { q -> { healthActions.normal(q) } },
                )
            }
        }
        item(key = "sources") {
            SettingsGroup(
                title = stringResource(R.string.privacy_sources), footer = stringResource(R.string.privacy_sources_body),
                first = problems.isEmpty() && !state.failed,
            ) {
                for (source in ToggleableSources) {
                    val on = state.consents[source] ?: false
                    val a = access[source] ?: AccessState.NOT_NEEDED
                    val at = state.lastCaptured[source.wire]
                    val label = stringResource(source.labelRes())
                    SwitchRow(
                        title = label,
                        checked = on,
                        onCheckedChange = { actions.setConsent(source, it) },
                        summary = stringResource(source.shortRes()) + "\n" +
                            (if (at == null) stringResource(R.string.last_kept_never) else stringResource(R.string.last_kept, Format.ago(at))),
                        icon = source.icon(),
                        info = { about = source.wire },
                        infoDescription = stringResource(R.string.ui_about_source, label),
                    )
                    if (a != AccessState.NOT_NEEDED && a != AccessState.GRANTED) AccessRow(a, on) { actions.fixAccess(source) }
                }
            }
        }
        if (shots != null && shots.shownOnSources()) item(key = "screenshots") { ScreenshotsReading(shots, reading, shotsActions) }
        shots?.originals?.let { report -> item(key = "originals") { OriginalsTrial(report) } }
        if (state.consents[CaptureSource.NOTIFICATION] == true) item(key = "notification-apps") { NotificationApps(state, actions) }
        if (state.consents[CaptureSource.CALENDAR] == true) {
            item(key = "calendars") { Calendars(state, actions, access[CaptureSource.CALENDAR] == AccessState.GRANTED) }
        }
        item(key = "calls-places") {
            SettingsGroup {
                ArrowRow(
                    title = stringResource(R.string.settings_calls_places), summary = stringResource(R.string.local_only_note),
                    icon = Icons.Outlined.Place, onClick = onOpenCallsPlaces,
                )
                ArrowRow(
                    title = stringResource(R.string.settings_keep_running), summary = stringResource(R.string.running_row_body),
                    icon = Icons.Outlined.BatteryChargingFull, onClick = healthActions::openRunning,
                )
            }
        }
        // the home-screen widget (D402): the launcher is asked to add it; when it cannot be asked, the steps are shown
        item(key = "widget") {
            val context = LocalContext.current
            SettingsGroup {
                ArrowRow(
                    title = stringResource(R.string.widget_row_title), summary = stringResource(R.string.widget_row_summary),
                    icon = Icons.Outlined.Widgets, onClick = { if (!CaptureWidget.requestPin(context)) widgetSteps = true },
                )
            }
        }
    }
    if (widgetSteps) {
        InfoDialog(title = stringResource(R.string.widget_row_title), body = stringResource(R.string.widget_steps)) { widgetSteps = false }
    }
    ToggleableSources.firstOrNull { it.wire == about }?.let { s ->
        InfoDialog(title = stringResource(s.labelRes()), body = stringResource(s.whyRes()), onDismiss = { about = null })
    }
}

/** What Android allows a source that needs a system access, when it does not allow it: red when the source is on (nothing new is kept). */
@Composable
private fun AccessRow(state: AccessState, on: Boolean, onFix: () -> Unit) {
    val restricted = state == AccessState.NEEDS_RESTRICTED_SETTINGS
    val text = (if (on) stringResource(R.string.access_lost) + " " else "") +
        stringResource(if (restricted) R.string.access_needs_restricted else R.string.access_needs_permission)
    val fix = stringResource(R.string.action_fix)
    PlainRow(onClick = onFix, onClickLabel = fix, modifier = Modifier.heightIn(min = 48.dp)) {
        Text(text, Modifier.weight(1f), fontSize = 14.sp, color = if (on) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Spacer(Modifier.width(12.dp))
        Text(fix, fontSize = 15.sp, color = MiuixTheme.colorScheme.primary)
    }
}

/** The apps whose notifications are kept. An app stays in the list after it is switched off, so it can be switched on again. */
@Composable
private fun NotificationApps(state: PrivacyState, actions: PrivacyActions) {
    SettingsGroup(title = stringResource(R.string.privacy_notification_apps), footer = stringResource(R.string.notif_apps_hint)) {
        if (state.notificationApps.isEmpty()) NoteRow(stringResource(R.string.notif_apps_none))
        for (app in state.notificationApps) {
            val at = state.lastCaptured["notification:${app.pkg}"]
            SwitchRow(
                title = app.label, checked = app.enabled, onCheckedChange = { actions.setNotificationApp(app.pkg, it) },
                summary = listOfNotNull(app.pkg.takeIf { it != app.label }, at?.let { stringResource(R.string.last_kept, Format.ago(it)) }).joinToString("\n").ifEmpty { null },
            )
        }
        if (state.droppedNotifications > 0) {
            val n = state.droppedNotifications.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            NoteRow(pluralStringResource(R.plurals.notif_dropped, n, n))
        }
        ArrowRow(title = stringResource(R.string.action_add_apps), icon = Icons.Outlined.Add, onClick = actions::openAppPicker)
    }
}

@Composable
private fun Calendars(state: PrivacyState, actions: PrivacyActions, hasAccess: Boolean) {
    SettingsGroup(title = stringResource(R.string.privacy_calendars), footer = if (hasAccess && state.calendars.isNotEmpty()) stringResource(R.string.calendar_hint) else null) {
        when {
            !hasAccess -> TextRow(stringResource(R.string.calendar_no_access))
            state.calendars.isEmpty() -> TextRow(stringResource(R.string.calendar_none))
            else -> {
                for (cal in state.calendars) {
                    val at = state.lastCaptured["calendar:${cal.id}"]
                    SwitchRow(
                        title = cal.name.ifBlank { cal.account }, checked = cal.enabled, onCheckedChange = { actions.setCalendar(cal.id, it) },
                        summary = listOfNotNull(
                            cal.account.takeIf { it.isNotBlank() && it != cal.name }, at?.let { stringResource(R.string.last_kept, Format.ago(it)) },
                        ).joinToString("\n").ifEmpty { null },
                        warning = if (cal.needsChoosing) stringResource(R.string.calendar_needs_choosing) else null,
                    )
                }
                ArrowRow(title = stringResource(R.string.action_read_calendar_now), onClick = actions::readCalendarNow)
            }
        }
    }
}

/** Picks apps to keep notifications from, among the apps that have a launcher icon. */
@Composable
fun AppPicker(apps: List<LaunchableApp>, state: PrivacyState, actions: PrivacyActions, onClose: () -> Unit) {
    val on = state.notificationApps.filter { it.enabled }.map { it.pkg }.toSet()
    CalmDialog(title = stringResource(R.string.notif_picker_title), onDismiss = onClose, buttons = dialogButtons(confirmLabel = stringResource(R.string.action_done), onConfirm = onClose, onCancel = null)) {
        if (apps.isEmpty()) DialogText(stringResource(R.string.notif_picker_empty))
        else LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(apps, key = { it.pkg }) { app ->
                SwitchRow(title = app.label, summary = app.pkg, checked = app.pkg in on, onCheckedChange = { actions.setNotificationApp(app.pkg, it) })
            }
        }
    }
}
