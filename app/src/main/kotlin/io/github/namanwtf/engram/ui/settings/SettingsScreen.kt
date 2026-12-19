package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Extension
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.brief.BriefSettingsScreen
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.Monogram
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.matters.MattersScreen
import io.github.namanwtf.engram.ui.privacy.CallsPlacesScreen
import io.github.namanwtf.engram.ui.privacy.ModelsScreen
import io.github.namanwtf.engram.ui.privacy.PrivacyPages
import io.github.namanwtf.engram.ui.setup.SetupScreen
import io.github.namanwtf.engram.ui.state.SessionModels
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The pages of Settings ([listed] false: reached from another page or a link only). The list shows them in groups ([SettingsGroups]);
 * the open page is saved by its name, so a saved page still opens when pages are added (D223).
 */
enum class SettingsPage(val titleRes: Int, val icon: ImageVector, val listed: Boolean = true) {
    SETUP(R.string.settings_setup, Icons.Outlined.Checklist),
    /** An extra (D300, D301): reached from Extras, and only while it is on. */
    MATTERS(R.string.settings_matters, Icons.Outlined.FavoriteBorder, listed = false),
    BRIEFS(R.string.settings_briefs, Icons.Outlined.WbSunny, listed = false),
    SOURCES(R.string.settings_sources, Icons.Outlined.Tune),
    SCREENSHOTS(R.string.settings_screenshots, Icons.Outlined.Screenshot),
    /** Pause, delete an hour or a day, and the named places (D144, D146): on their own page, no longer under the switches of Sources. */
    CALLS_PLACES(R.string.settings_calls_places, Icons.Outlined.Place),
    BACKUP(R.string.settings_backup, Icons.Outlined.Key),
    /** "Privacy and lock" (D303): the lock, other apps and the activity log are rows of its page. */
    PRIVACY(R.string.settings_privacy, Icons.Outlined.Shield),
    LOCK(R.string.settings_lock, Icons.Outlined.Lock, listed = false),
    /** Atom's AI and how Engram reads text in pictures and voice (D370): one page instead of the AI section and Models. */
    AI_READING(R.string.settings_ai_reading, Icons.Outlined.AutoAwesome),
    /** The reading files (D374): from the Reading row of AI and reading, and from the setup guide, until reading is built in. */
    MODELS(R.string.reading_files, Icons.Outlined.Memory, listed = false),
    LINK(R.string.privacy_apps, Icons.Outlined.Apps, listed = false),
    ACTIVITY(R.string.audit_log, Icons.Outlined.History, listed = false),
    /** The extras, each one switch, off for a new memory (D300). */
    EXTRAS(R.string.settings_extras, Icons.Outlined.Extension),
    FORGET(R.string.settings_forget, Icons.Outlined.DeleteSweep),
    /** "Old screenshots you may not need" (D190): from Settings, Screenshots, and from the night review ([io.github.namanwtf.engram.shots.OldScreenshots]). */
    OLD_SCREENSHOTS(R.string.shots_review_title, Icons.Outlined.Screenshot, listed = false),
}

/**
 * The groups of the list, in order (D303, after D223): "Set up Engram" alone, then Capture, AI and Safety, and Forget alone, in red.
 * Eight rows (Quick capture makes it nine later); the extras, the lock, other apps and the activity log are one level down.
 */
internal val SettingsGroups: List<Pair<Int?, List<SettingsPage>>> = listOf(
    null to listOf(SettingsPage.SETUP),
    R.string.settings_group_capture to listOf(SettingsPage.SOURCES, SettingsPage.SCREENSHOTS, SettingsPage.CALLS_PLACES),
    R.string.settings_group_ai to listOf(SettingsPage.AI_READING),
    R.string.settings_group_safety to listOf(SettingsPage.BACKUP, SettingsPage.PRIVACY, SettingsPage.EXTRAS),
    null to listOf(SettingsPage.FORGET),
)

/**
 * Settings, reached from the round button on Home: a large title, Engram's monogram (never a photo) with "Only on this phone", then
 * groups of rows, each opening its page ("Set up Engram" first, D120), and the promise at the foot. [selected]: the page open beside
 * the list on a wide screen. "Lock Engram now" is on the page "Privacy and lock" (D303).
 */
@Composable
fun SettingsList(selected: SettingsPage?, onOpen: (SettingsPage) -> Unit, onBack: (() -> Unit)?) {
    LazyTitlePage(title = stringResource(R.string.settings_title), onBack = onBack) {
        item(key = "who") {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Monogram(stringResource(R.string.app_name), size = 64.dp)
                MiuixText(stringResource(R.string.app_name), fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                MiuixText(stringResource(R.string.ui_only_on_phone), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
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
        SettingsPage.EXTRAS -> ExtrasScreen(models.extras, onBack, onOpenPage)
        SettingsPage.OLD_SCREENSHOTS -> OldScreenshotsScreen(models.shots, onBack)
        SettingsPage.BRIEFS -> BriefSettingsScreen(models.brief, onBack, onOpenSetup = { onOpenPage(SettingsPage.SETUP) })
        SettingsPage.SCREENSHOTS -> ScreenshotsScreen(models.shots, onBack) { onOpenPage(SettingsPage.OLD_SCREENSHOTS) }
        SettingsPage.AI_READING -> AiReadingScreen(models.ai, models.controller.models, onBack, onOpenPage)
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
