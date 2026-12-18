package io.github.namanwtf.engram.ui.privacy

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.runtime.Composable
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
import io.github.namanwtf.engram.ui.common.ActionRow
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.SwitchRow
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.ui.settings.DeleteOldBackupsOffer
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.settings.loadFailedItem
import io.github.namanwtf.engram.ui.state.LockSettings
import io.github.namanwtf.engram.ui.state.PrivacyState
import io.github.namanwtf.engram.ui.state.SessionModels

/** The Settings pages drawn from the privacy model: Sources, Privacy and lock, Lock, Other apps, Activity log and Forget. */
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
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { access = ToggleableSources.associateWith { SourceAccess.state(context, it) } }
            SourcesPage(state, access, actions, onBack, onOpenCallsPlaces = { onOpenPage(SettingsPage.CALLS_PLACES) })
            val picker by privacy.launchable.collectAsStateWithLifecycle()
            picker?.let { apps -> AppPicker(apps, state, actions, onClose = privacy::closeAppPicker) }
        }
        SettingsPage.PRIVACY -> PrivacyPage(state, lock, actions, onBack, onOpenPage) { AiSection(models.ai) }
        SettingsPage.LOCK -> LockPage(lock, actions, onBack)
        SettingsPage.LINK -> LinkPage(state, actions, onBack)
        SettingsPage.ACTIVITY -> ActivityPage(state, actions::retry, onBack)
        // after "forget everything": the backups made before it still hold what was forgotten (D134)
        SettingsPage.FORGET -> ForgetPage(state, actions, onBack) { DeleteOldBackupsOffer(models.autoBackup) }
        else -> Unit
    }
}

/**
 * Privacy and lock (D303): lock Engram now, and the pages of the lock, of the other apps (only once there is one: one that asked, was
 * let in, or read) and of the activity log; then whether Engram shows in screenshots and recent apps (D101), the AI from Atom ([ai]),
 * the counts that hold Engram to staying quiet, and at the foot where the key is kept and the promise.
 */
@Composable
fun PrivacyPage(
    state: PrivacyState, lock: LockSettings, actions: PrivacyActions, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit,
    ai: @Composable () -> Unit,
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
                if (hasOtherApps(state)) ArrowRow(
                    title = stringResource(R.string.privacy_apps), summary = stringResource(R.string.privacy_apps_row_body),
                    icon = Icons.Outlined.Apps, onClick = { onOpenPage(SettingsPage.LINK) },
                )
                ArrowRow(
                    title = stringResource(R.string.audit_log), summary = stringResource(R.string.audit_log_row_body),
                    icon = Icons.Outlined.History, onClick = { onOpenPage(SettingsPage.ACTIVITY) },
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
        item(key = "ai") { ai() }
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

/** Other apps has a row once there is something on it: an app that was let in, one waiting for an answer, or one that read. */
fun hasOtherApps(state: PrivacyState): Boolean = state.linkApps.isNotEmpty() || state.pending.isNotEmpty() || state.callers.isNotEmpty()
