package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.brief.BriefSettingsScreen
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.RowMenuEntry
import io.github.namanwtf.engram.ui.common.RowMoreMenu
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.matters.MattersScreen
import io.github.namanwtf.engram.ui.privacy.CallsPlacesScreen
import io.github.namanwtf.engram.ui.privacy.ModelsScreen
import io.github.namanwtf.engram.ui.privacy.PrivacyPages
import io.github.namanwtf.engram.ui.setup.SetupScreen
import io.github.namanwtf.engram.ui.state.SessionModels
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The pages of Settings ([listed] false: reached from another page or a link only). The list shows them in groups ([SettingsGroups]);
 * the open page is saved by its name, so a saved page still opens when pages are added (D223).
 */
enum class SettingsPage(val titleRes: Int, val icon: ImageVector, val listed: Boolean = true) {
    SETUP(R.string.settings_setup, Icons.Outlined.Checklist),
    MATTERS(R.string.settings_matters, Icons.Outlined.FavoriteBorder),
    BRIEFS(R.string.settings_briefs, Icons.Outlined.WbSunny),
    SOURCES(R.string.settings_sources, Icons.Outlined.Tune),
    SCREENSHOTS(R.string.settings_screenshots, Icons.Outlined.Screenshot),
    /** Pause, delete an hour or a day, and the named places (D144, D146): on their own page, no longer under the switches of Sources. */
    CALLS_PLACES(R.string.settings_calls_places, Icons.Outlined.Place),
    BACKUP(R.string.settings_backup, Icons.Outlined.Key),
    PRIVACY(R.string.settings_privacy, Icons.Outlined.Shield),
    LOCK(R.string.settings_lock, Icons.Outlined.Lock),
    MODELS(R.string.settings_models, Icons.Outlined.Memory),
    LINK(R.string.privacy_apps, Icons.Outlined.Apps),
    ACTIVITY(R.string.audit_log, Icons.Outlined.History),
    FORGET(R.string.settings_forget, Icons.Outlined.DeleteSweep),
    /** "Old screenshots you may not need" (D190): from Settings, Screenshots, and from the night review ([io.github.namanwtf.engram.shots.OldScreenshots]). */
    OLD_SCREENSHOTS(R.string.shots_review_title, Icons.Outlined.Screenshot, listed = false),
}

/** The groups of the list, in order (D223): an untitled first group, then You, What Engram keeps, Safety and Advanced; Forget alone, in red. */
internal val SettingsGroups: List<Pair<Int?, List<SettingsPage>>> = listOf(
    null to listOf(SettingsPage.SETUP),
    R.string.settings_group_you to listOf(SettingsPage.MATTERS, SettingsPage.BRIEFS),
    R.string.settings_group_keeps to listOf(SettingsPage.SOURCES, SettingsPage.SCREENSHOTS, SettingsPage.CALLS_PLACES),
    R.string.settings_group_safety to listOf(SettingsPage.BACKUP, SettingsPage.PRIVACY, SettingsPage.LOCK),
    R.string.settings_group_advanced to listOf(SettingsPage.MODELS, SettingsPage.LINK, SettingsPage.ACTIVITY),
    null to listOf(SettingsPage.FORGET),
)

/**
 * Settings, reached from the gear on Home: a large title over groups of rows, each opening its page ("Set up Engram" first, D120), and
 * the promise at the foot. [selected]: the page open beside the list on a wide screen. [onLock]: "Lock Engram now", in the menu of the
 * title bar (D274; it left Home's top).
 */
@Composable
fun SettingsList(selected: SettingsPage?, onOpen: (SettingsPage) -> Unit, onBack: (() -> Unit)?, onLock: (() -> Unit)? = null) {
    LazyTitlePage(
        title = stringResource(R.string.settings_title), onBack = onBack,
        actions = {
            if (onLock != null) {
                RowMoreMenu(stringResource(R.string.settings_more), listOf(RowMenuEntry(stringResource(R.string.home_lock_now), Icons.Outlined.Lock, onClick = onLock)))
            }
        },
    ) {
        SettingsGroups.forEachIndexed { i, (title, pages) ->
            item(key = "group-$i") {
                SettingsGroup(title = title?.let { stringResource(it) }, first = i == 0) {
                    for (p in pages) {
                        ArrowRow(
                            title = stringResource(p.titleRes), icon = p.icon, onClick = { onOpen(p) }, selected = p == selected,
                            destructive = p == SettingsPage.FORGET,
                        )
                    }
                }
            }
        }
        item(key = "promise") { Footnote(stringResource(R.string.privacy_promise), center = true) }
    }
}

/** One page of Settings. [onOpenPage]: another page, opened from this one (the setup guide links to Sources, Models and Backup). */
@Composable
fun SettingsPageScreen(page: SettingsPage, models: SessionModels, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit = {}) {
    when (page) {
        SettingsPage.BACKUP -> BackupScreen(models, onBack)
        SettingsPage.SETUP -> SetupScreen(models.setup, onBack, onOpenPage)
        SettingsPage.MATTERS -> MattersScreen(models.matters, onBack)
        SettingsPage.OLD_SCREENSHOTS -> OldScreenshotsScreen(models.shots, onBack)
        SettingsPage.BRIEFS -> BriefSettingsScreen(models.brief, onBack, onOpenSetup = { onOpenPage(SettingsPage.SETUP) })
        SettingsPage.SCREENSHOTS -> ScreenshotsScreen(models.shots, onBack) { onOpenPage(SettingsPage.OLD_SCREENSHOTS) }
        SettingsPage.MODELS -> ModelsScreen(models.controller.models, onBack)
        SettingsPage.CALLS_PLACES -> CallsPlacesScreen(models.local, models.privacy, onBack)
        SettingsPage.SOURCES, SettingsPage.PRIVACY, SettingsPage.LOCK, SettingsPage.LINK, SettingsPage.ACTIVITY, SettingsPage.FORGET ->
            PrivacyPages(page, models, onBack, onOpenPage)
    }
}

/** Reading the memory failed (not because it is locked): say so, and offer to read it again. The first item of a page. */
fun LazyListScope.loadFailedItem(failed: Boolean, onRetry: () -> Unit) {
    if (!failed) return
    item(key = "load-failed") {
        SettingsGroup(first = true) {
            TextRow(stringResource(R.string.error_load_title), color = MiuixTheme.colorScheme.error, live = true)
            TextRow(stringResource(R.string.error_load_body), small = true, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            ArrowRow(title = stringResource(R.string.action_try_again), onClick = onRetry)
        }
    }
}
