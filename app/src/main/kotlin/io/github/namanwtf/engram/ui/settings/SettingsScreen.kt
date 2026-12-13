package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.brief.BriefSettingsScreen
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.matters.MattersScreen
import io.github.namanwtf.engram.ui.privacy.AiSection
import io.github.namanwtf.engram.ui.privacy.AuditSection
import io.github.namanwtf.engram.ui.privacy.ConsentSection
import io.github.namanwtf.engram.ui.privacy.ForgetSection
import io.github.namanwtf.engram.ui.privacy.LinkSection
import io.github.namanwtf.engram.ui.privacy.LockSection
import io.github.namanwtf.engram.ui.privacy.MetricsSection
import io.github.namanwtf.engram.ui.privacy.ModelsSection
import io.github.namanwtf.engram.ui.setup.SetupScreen
import io.github.namanwtf.engram.ui.state.LockSettings
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing

/** The pages of Settings, in the order they are listed ([listed] false: reached from another page or a link only). */
enum class SettingsPage(val titleRes: Int, val bodyRes: Int, val icon: ImageVector, val listed: Boolean = true) {
    SETUP(R.string.settings_setup, R.string.settings_setup_body, Icons.Outlined.Checklist),
    MATTERS(R.string.settings_matters, R.string.settings_matters_body, Icons.Outlined.FavoriteBorder),
    BRIEFS(R.string.settings_briefs, R.string.settings_briefs_body, Icons.Outlined.WbSunny),
    SOURCES(R.string.settings_sources, R.string.settings_sources_body, Icons.Outlined.Tune),
    SCREENSHOTS(R.string.settings_screenshots, R.string.settings_screenshots_body, Icons.Outlined.Screenshot),
    BACKUP(R.string.settings_backup, R.string.settings_backup_body, Icons.Outlined.Key),
    MODELS(R.string.settings_models, R.string.settings_models_body, Icons.Outlined.Memory),
    PRIVACY(R.string.settings_privacy, R.string.settings_privacy_body, Icons.Outlined.Shield),
    FORGET(R.string.settings_forget, R.string.settings_forget_body, Icons.Outlined.DeleteSweep),
    /** "Old screenshots you may not need" (D190): from Settings, Screenshots, and from the night review ([io.github.namanwtf.engram.shots.OldScreenshots]). */
    OLD_SCREENSHOTS(R.string.shots_review_title, R.string.settings_screenshots_body, Icons.Outlined.Screenshot, listed = false),
}

/** Settings, reached from the gear on Home: plain rows, each opening its page ("Set up Engram" first, D120). */
@Composable
fun SettingsList(selected: SettingsPage?, onOpen: (SettingsPage) -> Unit, onBack: (() -> Unit)?) {
    ScreenFrame(title = stringResource(R.string.settings_title), onBack = onBack) {
        ReadableBox {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.m, vertical = Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                for (p in SettingsPage.entries) if (p.listed) SettingsRow(p, p == selected) { onOpen(p) }
                Spacer(Modifier.height(Spacing.m))
                Text(stringResource(R.string.privacy_promise), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.s))
            }
        }
    }
}

@Composable
private fun SettingsRow(p: SettingsPage, selected: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.clickable(role = Role.Button, onClick = onClick).semantics(mergeDescendants = true) {}.heightIn(min = 72.dp).padding(horizontal = Spacing.m, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(p.icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(p.titleRes), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(p.bodyRes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One page of Settings. [onOpenPage]: another page, opened from this one (the setup guide links to Sources, Models and Backup). */
@Composable
fun SettingsPageScreen(page: SettingsPage, models: SessionModels, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit = {}) {
    if (page == SettingsPage.BACKUP) { BackupScreen(models, onBack); return }
    if (page == SettingsPage.SETUP) { SetupScreen(models.setup, onBack, onOpenPage); return }
    if (page == SettingsPage.MATTERS) { MattersScreen(models.matters, onBack); return }
    if (page == SettingsPage.OLD_SCREENSHOTS) { OldScreenshotsScreen(models.shots, onBack); return }
    if (page == SettingsPage.BRIEFS) { BriefSettingsScreen(models.brief, onBack, onOpenSetup = { onOpenPage(SettingsPage.SETUP) }); return }
    val privacy = models.privacy
    val state by privacy.state.collectAsStateWithLifecycle()
    val lock by privacy.lockSettings.collectAsStateWithLifecycle()
    ScreenFrame(title = stringResource(page.titleRes), onBack = onBack) {
        ReadableBox {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xl)) {
                // reading the memory failed (not because it is locked): say so, and offer to read it again
                if (state.failed && page != SettingsPage.MODELS) {
                    EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.error_load_title), stringResource(R.string.error_load_body))
                    TextButton(onClick = privacy::retry, Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
                }
                when (page) {
                    SettingsPage.SOURCES -> ConsentSection(state, privacy, models.local)
                    SettingsPage.MODELS -> ModelsSection(models.controller.models)
                    SettingsPage.PRIVACY -> {
                        // where the key that opens the memory is kept (StrongBox or the phone's secure area), as Android reports it
                        if (state.keyProtection.isNotBlank()) {
                            Text(
                                stringResource(R.string.privacy_key, state.keyProtection), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s),
                            )
                        }
                        ScreenshotSwitch(lock, privacy::setHideInScreenshots)
                        LockSection(lock, privacy)
                        LinkSection(state, privacy)
                        AiSection(models.ai)
                        AuditSection(state)
                        MetricsSection(state.metrics)
                    }
                    SettingsPage.FORGET -> {
                        ForgetSection(state, privacy)
                        // after "forget everything": the backups made before it still hold what was forgotten (D134)
                        DeleteOldBackupsOffer(models.autoBackup)
                    }
                    SettingsPage.SCREENSHOTS -> ScreenshotsSection(models.shots) { onOpenPage(SettingsPage.OLD_SCREENSHOTS) }
                    SettingsPage.BACKUP, SettingsPage.SETUP, SettingsPage.MATTERS, SettingsPage.OLD_SCREENSHOTS, SettingsPage.BRIEFS -> Unit
                }
            }
        }
    }
}

/** D101: on by default; off lets the person take screenshots of Engram (the approval of another app stays hidden). */
@Composable
fun ScreenshotSwitch(lock: LockSettings, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).toggleable(value = lock.hideInScreenshots, role = Role.Switch, onValueChange = onChange).padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.privacy_hide_screens), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.privacy_hide_screens_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = lock.hideInScreenshots, onCheckedChange = null)
    }
}
