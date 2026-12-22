package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.health.HealthFix
import io.github.namanwtf.engram.core.health.HealthProblem
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ActionRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.settings.DeleteOldBackupsOffer
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.settings.actions
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.LockSettings
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.state.SessionModels
import java.time.LocalDate

/** The Settings pages drawn from the privacy model: Sources, Apps and AIs, Lock and security, Activity log, Forget and Forget by date. */
@Composable
fun PrivacyPages(page: SettingsPage, models: SessionModels, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit) {
    val privacy = models.privacy
    val state by privacy.state.collectAsStateWithLifecycle()
    val lock by privacy.lockSettings.collectAsStateWithLifecycle()
    val actions = remember(privacy) { privacy.actions() }
    when (page) {
        SettingsPage.SOURCES -> {
            val context = LocalContext.current
            // access can be taken away in Android's settings at any time: look again each time the screen comes back
            var access by remember { mutableStateOf(ToggleableSources.associateWith { SourceAccess.state(context, it) }) }
            val setup by models.setup.state.collectAsStateWithLifecycle()
            val shots by models.shots.state.collectAsStateWithLifecycle()
            val reading by models.shots.reading.collectAsStateWithLifecycle()
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                access = ToggleableSources.associateWith { SourceAccess.state(context, it) }
                models.setup.refresh() // the health report too: the person may have changed something in Android's settings
            }
            val healthActions = remember(models) { sourceHealthActions(models, onOpenPage) }
            val shotsActions = remember(models) { models.shots.actions() }
            SourcesPage(
                state, access, actions, onBack, onOpenCallsPlaces = { onOpenPage(SettingsPage.CALLS_PLACES) },
                health = setup.health, labels = setup.labels, healthActions = healthActions,
                shots = shots, reading = reading, shotsActions = shotsActions,
            )
            val picker by privacy.launchable.collectAsStateWithLifecycle()
            picker?.let { apps -> AppPicker(apps, state, actions, onClose = privacy::closeAppPicker) }
        }
        SettingsPage.PRIVACY -> PrivacyPage(state, lock, actions, onBack)
        SettingsPage.LINK -> {
            val ai by models.ai.settings.collectAsStateWithLifecycle()
            val aiStatus by models.ai.status.collectAsStateWithLifecycle()
            LaunchedEffect(Unit) { models.ai.pageShown() } // Atom is looked up when the page is shown (D373)
            AccessPage(
                state, actions, onBack, ai = ai, aiStatus = aiStatus, aiActions = remember(models) { accessAiActions(models, onOpenPage) },
                onOpenActivity = { onOpenPage(SettingsPage.ACTIVITY) },
            )
        }
        SettingsPage.ACTIVITY -> ActivityPage(state, actions::retry, onBack)
        // after "forget everything": the backups made before it still hold what was forgotten (D134)
        SettingsPage.FORGET -> ForgetPage(state, actions, onBack, onOpenDates = { onOpenPage(SettingsPage.FORGET_DATES) }) {
            DeleteOldBackupsOffer(models.autoBackup)
        }
        SettingsPage.FORGET_DATES -> ForgetDatesScreen(models, state, actions, onBack)
        else -> Unit
    }
}

/**
 * Forget by date in the app (D423): the two days are kept as day numbers (no time of day), the count is made again whenever they or
 * the memory change, and the forget uses the very range that was counted, so the number in the question is the number that goes.
 */
@Composable
private fun ForgetDatesScreen(models: SessionModels, state: PrivacyState, actions: PrivacyActions, onBack: (() -> Unit)?) {
    val today = LocalDate.now(Format.clock)
    var fromDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var toDay by rememberSaveable { mutableLongStateOf(today.toEpochDay()) }
    val from = fromDay?.let(LocalDate::ofEpochDay)
    val to = LocalDate.ofEpochDay(minOf(toDay, today.toEpochDay()))
    var counted by remember { mutableStateOf<DatesCount?>(null) }
    LaunchedEffect(fromDay, toDay, state) {
        counted = null // "Counting…", and nothing to forget, until the count for these days is in
        val (start, end) = keptRange(from, to, Format.clock.zone, Format.clock.millis())
        counted = DatesCount(fromDay, toDay, start, end, models.privacy.countKeptBetween(start, end))
    }
    // only a count made for the days picked now is shown or acted on: the number asked about and the range forgotten are one
    fun current() = counted?.takeIf { it.fromDay == fromDay && it.toDay == toDay }
    ForgetDatesPage(
        from = from, to = to, count = current()?.n, today = today, onBack = onBack, failed = state.failed, onRetry = actions::retry,
        actions = object : ForgetDatesActions {
            override fun pickFrom(day: LocalDate?) { fromDay = day?.toEpochDay() }
            override fun pickTo(day: LocalDate) { toDay = day.toEpochDay() }
            override fun forget() {
                val c = current() ?: return
                if ((c.n ?: 0) > 0) actions.forgetKeptBetween(c.from, c.until)
            }
        },
    )
}

/** A count of Forget by date with the days it was made for ([fromDay], [toDay] as picked) and the range they gave. */
private data class DatesCount(val fromDay: Long?, val toDay: Long, val from: Long, val until: Long, val n: Int?)

/** The health buttons of Sources in the app: the same taps as the problem on Memory (D420). */
private fun sourceHealthActions(models: SessionModels, onOpenPage: (SettingsPage) -> Unit) = object : SourceHealthActions {
    override fun fix(p: HealthProblem) {
        when (p.fix) {
            HealthFix.SOURCE_ACCESS -> models.setup.fixAccess(CaptureSource.parse((p as? HealthProblem.AccessLost)?.source ?: p.key))
            HealthFix.RECONNECT_LISTENER -> models.setup.reconnectListener()
            // battery saving and the maker's own settings, auto-launch among them, are on "Keep Engram running" (D417)
            HealthFix.BACKGROUND, HealthFix.AUTO_LAUNCH -> onOpenPage(SettingsPage.RUNNING)
            HealthFix.READ_NOW -> models.shots.readNow()
            HealthFix.READ_AGAIN -> models.shots.readAgain()
            HealthFix.MODELS -> onOpenPage(SettingsPage.MODELS)
        }
    }
    override fun normal(p: HealthProblem.Quiet) = models.setup.markNormal(p)
    override fun openRunning() = onOpenPage(SettingsPage.RUNNING)
}

/** Atom's part of Apps and AIs in the app: the switches of AI and reading, and its page for the rest. */
private fun accessAiActions(models: SessionModels, onOpenPage: (SettingsPage) -> Unit) = object : AccessAiActions {
    override fun setUse(on: Boolean) = models.ai.setUse(on)
    override fun setAllowCloud(on: Boolean) = models.ai.setAllowCloud(on)
    override fun openAiReading() = onOpenPage(SettingsPage.AI_READING)
}

/**
 * Lock and security (D423; Privacy and lock of D303 and D422 before): "Ask to unlock Engram" (D436), and while it is on, lock Engram now;
 * when it locks after it is left, and on screen off
 * (the Lock page folded in); whether Engram shows in screenshots and recent apps (D101); the counts that hold Engram to staying quiet;
 * and at the foot where the key is kept and the promise. The other apps and the activity log are on Apps and AIs (D422), Atom's AI on
 * AI and reading (D370).
 */
@Composable
fun PrivacyPage(state: PrivacyState, lock: LockSettings, actions: PrivacyActions, onBack: (() -> Unit)?) {
    LazyTitlePage(title = stringResource(R.string.settings_security), onBack = onBack) {
        loadFailedItem(state.failed, actions::retry)
        item(key = "ask") { AskToUnlockGroup(lock.askToUnlock, actions, first = !state.failed) }
        // locking by hand means something only while opening asks who it is (D436)
        if (lock.askToUnlock) item(key = "lock-now") {
            SettingsGroup {
                ActionRow(title = stringResource(R.string.privacy_lock_now), icon = Icons.Outlined.Lock, onClick = actions::lockNow)
            }
        }
        item(key = "lock") { LockGroup(lock, actions) }
        item(key = "screens") {
            SettingsGroup(title = stringResource(R.string.security_screens)) {
                SwitchRow(
                    title = stringResource(R.string.privacy_hide_screens), checked = lock.hideInScreenshots, onCheckedChange = actions::setHideInScreenshots,
                    summary = stringResource(R.string.privacy_hide_screens_body),
                )
            }
        }
        item(key = "metrics") { MetricsGroup(state.metrics) }
        item(key = "foot") {
            // where the key that opens the memory is kept (StrongBox or the phone's secure area), as Android reports it
            Column {
                if (state.keyProtection.isNotBlank()) Footnote(stringResource(R.string.privacy_key, state.keyProtection))
                Footnote(stringResource(R.string.privacy_promise))
            }
        }
    }
}
