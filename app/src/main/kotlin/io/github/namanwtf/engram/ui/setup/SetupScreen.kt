package io.github.namanwtf.engram.ui.setup

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.health.HealthReport
import io.github.namanwtf.engram.core.health.Rhythm
import io.github.namanwtf.engram.core.health.SourceHealth
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.setup.MakerPageKind
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.setup.SystemScreens
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogButtons
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.GroupCard
import io.github.namanwtf.engram.ui.common.GroupTitle
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.RowButtons
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SmallButton
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.state.SetupGuide
import io.github.namanwtf.engram.ui.state.SetupModel
import io.github.namanwtf.engram.ui.state.SetupState
import io.github.namanwtf.engram.ui.state.SetupStep
import io.github.namanwtf.engram.ui.state.StepId
import io.github.namanwtf.engram.ui.state.StepStatus
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The question on screen before Android is asked: why (then Android's own request), or where to go when it will not ask again. */
private enum class SetupDialog { NOTIFY_EXPLAIN, NOTIFY_SETTINGS, BATTERY_EXPLAIN, BATTERY_LIST }

/**
 * "Set up Engram" (D120): one list of steps, each with a one-line reason and a status, then how the sources are doing (D122). It looks
 * again whenever it comes back to the front, since most steps are changed in Android's settings.
 */
@Composable
fun SetupScreen(model: SetupModel, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        SystemScreens.returned(context) // back from a settings page the guide opened: the lock's grace for it ends (D95)
        model.refresh()
    }
    val host = LocalEngramHost.current
    var dialog by rememberSaveable { mutableStateOf<SetupDialog?>(null) }

    fun notifications() {
        val activity = context as? Activity
        val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else null
        val asked = permission != null && context.engram.prefs.asked(permission)
        val canAsk = permission != null && (!asked || (activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)))
        dialog = if (canAsk) SetupDialog.NOTIFY_EXPLAIN else SetupDialog.NOTIFY_SETTINGS
    }

    fun battery() { dialog = if (state.batteryAsked) SetupDialog.BATTERY_LIST else SetupDialog.BATTERY_EXPLAIN }

    val actions = object : StepActions {
        override fun step(s: SetupStep) {
            when (s.id) {
                StepId.CHOOSE_SOURCES, StepId.NOTIFICATION_APPS -> onOpenPage(SettingsPage.SOURCES)
                StepId.SOURCE_ACCESS -> s.source?.let(model::fixAccess)
                StepId.NOTIFICATIONS -> notifications()
                StepId.BATTERY -> battery()
                StepId.MODELS -> onOpenPage(SettingsPage.MODELS)
                StepId.BACKUP_WORDS, StepId.BACKUP_FOLDER -> onOpenPage(SettingsPage.BACKUP)
                StepId.SCREEN_LOCK -> SystemScreens.openScreenLockSettings(context)
                StepId.MAKER -> Unit
            }
        }
        override fun makerPage(kind: MakerPageKind) { SystemScreens.openMakerPage(context, kind) }
        override fun makerDone(done: Boolean) = model.markMakerDone(done)
        override fun fix(p: HealthProblem) {
            when (p.fix) {
                HealthFix.SOURCE_ACCESS -> model.fixAccess(CaptureSource.parse((p as? HealthProblem.AccessLost)?.source ?: p.key))
                HealthFix.RECONNECT_LISTENER -> model.reconnectListener()
                // the phone stops Engram: battery saving first, then the maker's own app-launch page
                HealthFix.BACKGROUND -> if (state.steps.any { it.id == StepId.BATTERY && it.status == StepStatus.NEEDED }) battery()
                else SystemScreens.openMakerPage(context, MakerPageKind.LAUNCH)
                HealthFix.AUTO_LAUNCH -> SystemScreens.openMakerPage(context, MakerPageKind.LAUNCH)
                HealthFix.READ_NOW -> model.readScreenshots()
                HealthFix.READ_AGAIN -> model.readScreenshotsAgain()
                HealthFix.MODELS -> onOpenPage(SettingsPage.MODELS)
            }
        }
        override fun normal(p: HealthProblem.Quiet) = model.markNormal(p)
        override fun leave(p: HealthProblem.TextFailed) = model.leaveFailedScreenshots()
    }

    SetupContent(state, actions, onBack)

    when (dialog) {
        SetupDialog.NOTIFY_EXPLAIN -> AskDialog(R.string.setup_notify_explain_title, R.string.setup_notify_explain_body, onDismiss = { dialog = null }) {
            dialog = null
            host.askNotifications() // the answer comes back as a resume: the step looks again then
        }
        SetupDialog.NOTIFY_SETTINGS -> AskDialog(R.string.setup_notify_explain_title, R.string.setup_notify_settings_body, R.string.action_open_settings, onDismiss = { dialog = null }) {
            dialog = null
            SystemScreens.openNotificationSettings(context)
        }
        SetupDialog.BATTERY_EXPLAIN -> AskDialog(R.string.setup_battery_explain_title, R.string.setup_battery_explain_body, onDismiss = { dialog = null }) {
            dialog = null
            model.batteryAsked()
            SystemScreens.requestIgnoreBatteryOptimizations(context)
        }
        SetupDialog.BATTERY_LIST -> AskDialog(R.string.setup_battery_explain_title, R.string.setup_battery_list_body, R.string.action_open_battery_settings, onDismiss = { dialog = null }) {
            dialog = null
            SystemScreens.openBatteryList(context)
        }
        null -> Unit
    }
}

/** What the rows of the guide do; the screenshot tests pass no-ops. */
interface StepActions {
    fun step(s: SetupStep)
    fun makerPage(kind: MakerPageKind)
    fun makerDone(done: Boolean)
    fun fix(p: HealthProblem)
    fun normal(p: HealthProblem.Quiet) {}
    fun leave(p: HealthProblem.TextFailed) {}
}

/**
 * The guide without Android (D228): how many steps are done, one card of steps (each a row with its status, its reason and the one
 * thing to do), then how the sources are doing.
 */
@Composable
fun SetupContent(state: SetupState, actions: StepActions, onBack: (() -> Unit)? = null) {
    LargeTitlePage(title = stringResource(R.string.settings_setup), onBack = onBack) {
        if (!state.loaded) {
            item(key = "loading") {
                SettingsGroup(first = true, footer = stringResource(R.string.setup_intro)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                }
            }
            return@LargeTitlePage
        }
        val (done, total) = SetupGuide.progress(state.steps)
        item(key = "steps") {
            SettingsGroup(title = pluralStringResource(R.plurals.setup_progress, total, done, total), first = true, footer = stringResource(R.string.setup_intro)) {
                for (s in state.steps) StepRow(s, state, actions)
            }
        }
        state.health?.let { h -> healthItems(h, state.labels, actions) }
    }
}

@Composable
private fun StepRow(s: SetupStep, state: SetupState, actions: StepActions) {
    val colors = MiuixTheme.colorScheme
    val (title, why) = stepText(s, state)
    val action = if (s.id == StepId.MAKER && state.makerId != null) null else actionRes(s)?.let { stringResource(it) }
    val status = stringResource(statusRes(s.status))
    val done = s.status == StepStatus.DONE
    Column {
        BasicComponent(
            modifier = Modifier.semantics(mergeDescendants = true) {}.let { m ->
                if (action != null) m.clickable(role = Role.Button, onClickLabel = action) { actions.step(s) } else m
            },
            startAction = { StatusIcon(s.status) },
            endActions = {
                if (action != null) Text(action, fontSize = 15.sp, color = colors.primary, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 140.dp))
            },
        ) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
            Text(why, fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
            extraLine(s, state)?.let { Text(it, fontSize = 14.sp, color = colors.onSurfaceVariantSummary) }
            Text(status, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = if (done) colors.primary else colors.onSurfaceVariantSummary)
        }
        if (s.id == StepId.MAKER && state.makerId != null) MakerPart(s, state, actions)
    }
}

/** The round mark of a step: a check when done, a dot of the accent when it is needed, grey otherwise. */
@Composable
private fun StatusIcon(s: StepStatus) {
    val colors = MiuixTheme.colorScheme
    val (icon, tint) = when (s) {
        StepStatus.DONE -> Icons.Outlined.CheckCircle to colors.primary
        StepStatus.NEEDED -> Icons.Outlined.ErrorOutline to colors.primary
        StepStatus.NOT_POSSIBLE -> Icons.Outlined.Block to colors.onSurfaceVariantSummary
        StepStatus.COMING -> Icons.Outlined.Schedule to colors.onSurfaceVariantSummary
    }
    Box(Modifier.padding(end = 12.dp).size(36.dp).clip(CircleShape).background(colors.tertiaryContainer), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** The maker's own steps, its pages (those that resolve on this phone, else App info) and "I changed these". */
@Composable
private fun MakerPart(s: SetupStep, state: SetupState, actions: StepActions) {
    val words = state.makerId?.let { MakerText.of(it) }
    if (words != null) TextRow(stringResource(words.second), small = true)
    if (state.makerPages.isEmpty()) NoteRow(stringResource(R.string.setup_maker_fallback))
    RowButtons {
        val launch = MakerPageKind.LAUNCH in state.makerPages
        val battery = MakerPageKind.BATTERY in state.makerPages
        if (launch || !battery) SmallButton(stringResource(if (launch) R.string.action_open_app_launch else R.string.action_open_app_info), onClick = { actions.makerPage(MakerPageKind.LAUNCH) })
        if (battery) SmallButton(stringResource(R.string.action_open_maker_battery), onClick = { actions.makerPage(MakerPageKind.BATTERY) })
        val done = s.status == StepStatus.DONE
        SmallButton(stringResource(if (done) R.string.action_maker_undo else R.string.action_maker_done), onClick = { actions.makerDone(!done) }, primary = !done)
    }
}

@Composable
private fun stepText(s: SetupStep, state: SetupState): Pair<String, String> = when (s.id) {
    StepId.CHOOSE_SOURCES -> stringResource(R.string.setup_sources_title) to stringResource(R.string.setup_sources_why)
    StepId.SOURCE_ACCESS -> {
        val source = s.source ?: CaptureSource.SCREENSHOT
        stringResource(source.labelRes()) to stringResource(
            when (source) {
                CaptureSource.NOTIFICATION -> R.string.setup_source_notification_why
                CaptureSource.CALENDAR -> R.string.setup_source_calendar_why
                else -> R.string.setup_source_screenshot_why
            },
        )
    }
    StepId.NOTIFICATION_APPS -> stringResource(R.string.setup_apps_title) to stringResource(R.string.setup_apps_why)
    StepId.NOTIFICATIONS -> stringResource(R.string.setup_notify_title) to stringResource(R.string.setup_notify_why)
    StepId.BATTERY -> stringResource(R.string.setup_battery_title) to stringResource(R.string.setup_battery_why)
    StepId.MAKER -> {
        val name = state.makerId?.let { MakerText.of(it) }?.let { stringResource(it.first) }
        (name ?: stringResource(R.string.setup_maker_title)) to stringResource(if (state.makerId == null) R.string.setup_maker_none else R.string.setup_maker_why)
    }
    StepId.MODELS -> stringResource(R.string.setup_models_title) to stringResource(R.string.setup_models_why)
    StepId.BACKUP_FOLDER -> stringResource(R.string.setup_backup_title) to stringResource(R.string.setup_backup_why)
    StepId.SCREEN_LOCK -> stringResource(R.string.setup_lock_title) to stringResource(R.string.setup_lock_why)
    StepId.BACKUP_WORDS -> stringResource(R.string.setup_words_title) to stringResource(R.string.setup_words_why)
}

@Composable
private fun extraLine(s: SetupStep, state: SetupState): String? = when {
    s.id == StepId.SOURCE_ACCESS && s.restrictedPossible && s.status == StepStatus.NEEDED -> stringResource(R.string.setup_source_restricted)
    s.id == StepId.BATTERY && s.status == StepStatus.NOT_POSSIBLE -> stringResource(R.string.setup_battery_unknown)
    s.id == StepId.MODELS && s.status == StepStatus.NEEDED && state.modelsSome -> stringResource(R.string.setup_models_some)
    s.id == StepId.BACKUP_FOLDER && s.status == StepStatus.COMING -> stringResource(R.string.setup_backup_coming)
    s.id == StepId.BACKUP_FOLDER && s.status == StepStatus.NEEDED && state.backupLateDays != null ->
        pluralStringResource(R.plurals.autobackup_last_days, state.backupLateDays, state.backupLateDays)
    else -> null
}

private fun actionRes(s: SetupStep): Int? = if (s.status != StepStatus.NEEDED) null else when (s.id) {
    StepId.CHOOSE_SOURCES -> R.string.action_open_sources
    StepId.SOURCE_ACCESS -> R.string.action_allow
    StepId.NOTIFICATION_APPS -> R.string.action_pick_apps
    StepId.NOTIFICATIONS -> R.string.action_allow_notifications
    StepId.BATTERY -> R.string.action_allow_background
    StepId.MODELS -> R.string.action_open_models
    StepId.SCREEN_LOCK -> R.string.action_open_security
    StepId.BACKUP_WORDS -> R.string.action_show_words
    StepId.BACKUP_FOLDER -> R.string.action_open_backup
    StepId.MAKER -> null
}

private fun statusRes(s: StepStatus): Int = when (s) {
    StepStatus.DONE -> R.string.setup_status_done
    StepStatus.NEEDED -> R.string.setup_status_needed
    StepStatus.NOT_POSSIBLE -> R.string.setup_status_not_possible
    StepStatus.COMING -> R.string.setup_status_coming
}

// ---- health ------------------------------------------------------------------------------------------------------------------

/** How the sources are doing (D122): what needs a tap first, each in its own card, then one card with every source's rhythm. */
private fun LazyListScope.healthItems(report: HealthReport, labels: Map<String, String>, actions: StepActions) {
    item(key = "health-title") { GroupTitle(stringResource(R.string.health_title)) }
    for (p in report.problems) {
        item(key = "problem-${p.key}-${p.fix}") {
            ProblemRow(
                p, labels, onFix = { actions.fix(p) }, modifier = Modifier.padding(bottom = 12.dp),
                onNormal = (p as? HealthProblem.Quiet)?.let { q -> { actions.normal(q) } },
                onLeave = (p as? HealthProblem.TextFailed)?.let { f -> { actions.leave(f) } },
            )
        }
    }
    item(key = "health-sources") {
        GroupCard {
            when {
                report.sources.isEmpty() -> TextRow(stringResource(R.string.health_none))
                report.checking -> TextRow(stringResource(R.string.health_checking), live = true)
                report.ok -> TextRow(stringResource(R.string.health_ok))
            }
            for (s in report.sources) SourceRow(s, labels)
        }
    }
}

/**
 * One problem in a plain line, with the one tap that may fix it, and for a quiet source [onNormal] ("That's normal": no verdict for it
 * until it keeps something new), so a wrong verdict is put right where it is shown.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ProblemRow(
    p: HealthProblem, labels: Map<String, String>, onFix: () -> Unit, modifier: Modifier = Modifier, onNormal: (() -> Unit)? = null,
    onLeave: (() -> Unit)? = null,
) {
    val subject = problemSubject(p, labels)
    val fix = stringResource(fixLabel(p.fix))
    val fixDescription = stringResource(R.string.action_fix_for, fix, subject)
    val normalDescription = stringResource(R.string.action_thats_normal_for, subject)
    val leaveDescription = stringResource(R.string.shots_leave_it_for, subject)
    val colors = MiuixTheme.colorScheme
    GroupCard(modifier) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = colors.primary, modifier = Modifier.padding(top = 2.dp).size(20.dp))
            Text(problemText(p, labels), Modifier.weight(1f), fontSize = 16.sp, color = colors.onSurface)
        }
        RowButtons {
            SmallButton(fix, onClick = onFix, primary = true, description = fixDescription)
            if (onNormal != null) SmallButton(stringResource(R.string.action_thats_normal), onClick = onNormal, description = normalDescription)
            // screenshots that could not be read: the person may give up on them, and the line goes (D191)
            if (onLeave != null) SmallButton(stringResource(R.string.shots_leave_it), onClick = onLeave, description = leaveDescription)
        }
    }
}

@Composable
private fun SourceRow(s: SourceHealth, labels: Map<String, String>) {
    val r = s.rhythm
    val state = when (r.rhythm) {
        Rhythm.LEARNING -> stringResource(R.string.health_learning)
        Rhythm.NOTHING_YET -> stringResource(R.string.health_nothing)
        Rhythm.NORMAL -> stringResource(R.string.health_normal)
        Rhythm.QUIET -> if (s.source.judgeQuiet) stringResource(R.string.health_quiet) else stringResource(R.string.health_normal)
        Rhythm.SILENT_LONG -> stringResource(R.string.health_silent_long)
    }
    val rate = when {
        r.captures == 0 -> null
        r.perDay < 1.0 -> stringResource(R.string.health_rate_less)
        else -> r.perDay.toInt().let { pluralStringResource(R.plurals.health_rate, it, it) }
    }
    val last = r.lastAt?.let { stringResource(R.string.last_kept, Format.ago(it)) }
    val colors = MiuixTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).semantics(mergeDescendants = true) {}) {
        Text(sourceName(s.source.source, s.source.app, labels), fontSize = 16.sp, color = colors.onSurface)
        Text(listOfNotNull(state, rate, last).joinToString(" · "), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
        if (!s.source.judgeQuiet) Text(stringResource(R.string.health_calendar_note), fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
    }
}

/** A short question before Android is asked, or before its settings open. */
@Composable
private fun AskDialog(title: Int, body: Int, confirm: Int = R.string.action_continue, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    CalmDialog(title = stringResource(title), onDismiss = onDismiss) {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { DialogText(stringResource(body)) }
        DialogButtons(confirmLabel = stringResource(confirm), onConfirm = onConfirm, onCancel = onDismiss, cancelLabel = stringResource(R.string.action_not_now))
    }
}
