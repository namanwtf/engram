package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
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

/** The Settings pages drawn from the privacy model: Sources, Apps and AIs, Privacy and lock, Lock, Activity log and Forget. */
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
        SettingsPage.PRIVACY -> PrivacyPage(state, lock, actions, onBack, onOpenPage)
        SettingsPage.LOCK -> LockPage(lock, actions, onBack)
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
        SettingsPage.FORGET -> ForgetPage(state, actions, onBack) { DeleteOldBackupsOffer(models.autoBackup) }
        else -> Unit
    }
}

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
 * Privacy and lock (D303, D422): lock Engram now and the lock's page; then whether Engram shows in screenshots and recent apps (D101),
 * the counts that hold Engram to staying quiet, and at the foot where the key is kept and the promise. The other apps and the activity
 * log moved to Apps and AIs (D422); Atom's AI has its own page, AI and reading (D370).
 */
@Composable
fun PrivacyPage(
    state: PrivacyState, lock: LockSettings, actions: PrivacyActions, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit,
) {
    LazyTitlePage(title = stringResource(R.string.settings_privacy), onBack = onBack) {
        loadFailedItem(state.failed, actions::retry)
        item(key = "lock") {
            SettingsGroup(first = true) {
                ActionRow(title = stringResource(R.string.privacy_lock_now), icon = Icons.Outlined.Lock, onClick = actions::lockNow)
                ArrowRow(
                    title = stringResource(R.string.settings_lock), summary = stringResource(R.string.privacy_lock_row_body),
                    icon = Icons.Outlined.Timer, onClick = { onOpenPage(SettingsPage.LOCK) },
                )
            }
        }
        item(key = "screens") {
            SettingsGroup {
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
