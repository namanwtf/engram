package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.retention.RetentionReport
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.Monogram
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.privacy.CallsPlacesScreen
import io.github.namanwtf.engram.ui.privacy.ModelsScreen
import io.github.namanwtf.engram.ui.privacy.PrivacyPages
import io.github.namanwtf.engram.ui.setup.SetupScreen
import io.github.namanwtf.engram.ui.state.SessionModels
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The pages of Settings ([listed] false: reached from another page or a link only). The list shows them in groups ([SettingsGroups]);
 * the open page is saved by its name, so a saved page still opens when pages are added (D223), and one that was folded into another
 * opens that one ([parse], D422).
 */
enum class SettingsPage(val titleRes: Int, val icon: ImageVector, val listed: Boolean = true) {
    /** "Keep Engram running" (D417; the setup checklist of D120 before): from Sources, and from the problem on Memory. */
    RUNNING(R.string.settings_keep_running, Icons.Outlined.BatteryChargingFull, listed = false),
    /** Sources (plan screen 4, D422): every way of adding things, each on or off, what the phone stopped, and the screenshots' text. */
    SOURCES(R.string.settings_sources, Icons.Outlined.Tune),
    /** Pause, delete an hour or a day, and read the call log now (D144, D146): from Sources. */
    CALLS_PLACES(R.string.settings_calls_places, Icons.Outlined.Call, listed = false),
    /**
     * Apps and AIs that can read your memory (plan screen 5, D422): every grant, Atom's AI, and who read what. On More (D434); also in
     * the list itself while an app's request waits for the person.
     */
    LINK(R.string.settings_access, Icons.Outlined.Apps, listed = false),
    /** The whole activity log: from Apps and AIs, and from More (D434). */
    ACTIVITY(R.string.audit_log, Icons.Outlined.History, listed = false),
    /** Atom's AI and how Engram reads text in pictures and voice (D370): one page instead of the AI section and Models. On More (D434). */
    AI_READING(R.string.settings_ai_reading, Icons.Outlined.AutoAwesome, listed = false),
    /** The reading files (D374): from the Reading row of AI and reading, and from a health problem, until reading is built in. */
    MODELS(R.string.reading_files, Icons.Outlined.Memory, listed = false),
    BACKUP(R.string.settings_backup, Icons.Outlined.Key),
    /**
     * Lock and security (D423; "Privacy and lock" of D303 before, saved under its old name): lock now, when it locks (the Lock page
     * folded in), whether Engram shows in screenshots, and where the key is kept.
     */
    PRIVACY(R.string.settings_security, Icons.Outlined.Shield),
    /** Forget (plan screen 7, D224, D423): a source, the days chosen, everything, or the memory itself. */
    FORGET(R.string.settings_forget, Icons.Outlined.DeleteSweep),
    /** Forget by date (D423): from Forget. */
    FORGET_DATES(R.string.forget_dates, Icons.Outlined.DateRange, listed = false),
    /** Appearance (D446): the "Translucent bars" switch over the glass look. On More (D434). */
    APPEARANCE(R.string.settings_appearance, Icons.Outlined.BlurOn, listed = false),
    /** About (D423): the version, the licence, the source code and the open-source parts. On More (D434). */
    ABOUT(R.string.settings_about, Icons.Outlined.Info, listed = false),
    /** What the retention of originals would free, a trial run (D427): on More (D434), no longer on Sources. */
    RETENTION(R.string.retention_title, Icons.Outlined.PhotoLibrary, listed = false),
    /** More (D434): the settings most people never need, one row in the list. */
    MORE(R.string.settings_more, Icons.Outlined.MoreHoriz);

    companion object {
        /** Pages that were folded into another (D422): a saved place on one opens the page it is part of now. */
        private val FOLDED = mapOf("SCREENSHOTS" to SOURCES, "LOCK" to PRIVACY)

        /** The page saved under [name], or the page it was folded into; null for a page that is gone (an extra, What matters, D420). */
        fun parse(name: String): SettingsPage? = entries.firstOrNull { it.name == name } ?: FOLDED[name]
    }
}

/**
 * The groups of the list, in order (D434, after D423): your memory (what Engram keeps, its backup), Safety (Lock and security),
 * Forget alone, in red, and More. Five rows; everything else is on More ([MorePages]) or one level down from a page.
 */
internal val SettingsGroups: List<Pair<Int?, List<SettingsPage>>> = listOf(
    R.string.settings_group_memory to listOf(SettingsPage.SOURCES, SettingsPage.BACKUP),
    R.string.settings_group_safety to listOf(SettingsPage.PRIVACY),
    null to listOf(SettingsPage.FORGET),
    null to listOf(SettingsPage.MORE),
)

/** The rows of More (D434), in order: who can read the memory and what they read, AI, what Engram keeps over time, and About. */
internal val MorePages: List<SettingsPage> = listOf(
    SettingsPage.LINK, SettingsPage.ACTIVITY, SettingsPage.AI_READING, SettingsPage.CALLS_PLACES, SettingsPage.APPEARANCE,
    SettingsPage.RETENTION, SettingsPage.RUNNING, SettingsPage.ABOUT,
)

/**
 * Settings, reached from the gear on Memory (D420): a large title, Engram's monogram (never a photo) with "Only on this phone", then
 * groups of rows, each opening its page, and the promise at the foot. [selected]: the page open beside
 * the list on a wide screen. "Lock Engram now" is on Lock and security (D303, D423).
 */
@Composable
fun SettingsList(selected: SettingsPage?, onOpen: (SettingsPage) -> Unit, onBack: (() -> Unit)?, waiting: Int = 0) {
    LazyTitlePage(title = stringResource(R.string.settings_title), onBack = onBack) {
        item(key = "who") {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp).semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
                Monogram(stringResource(R.string.app_name), size = 64.dp)
                MiuixText(stringResource(R.string.app_name), fontSize = 20.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                MiuixText(stringResource(R.string.ui_only_on_phone), fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        // an app's request that waits for the person is not hidden on More (D434): Apps and AIs comes to the top while one waits
        if (waiting > 0) item(key = "waiting") {
            SettingsGroup(first = true) {
                ArrowRow(
                    title = stringResource(SettingsPage.LINK.titleRes), icon = SettingsPage.LINK.icon, onClick = { onOpen(SettingsPage.LINK) },
                    selected = selected == SettingsPage.LINK, summary = pluralStringResource(R.plurals.settings_waiting, waiting, waiting),
                )
            }
        }
        SettingsGroups.forEachIndexed { i, (title, pages) ->
            item(key = "group-$i") {
                SettingsGroup(title = title?.let { stringResource(it) }, first = i == 0 && waiting == 0) {
                    for (p in pages) {
                        ArrowRow(
                            title = stringResource(p.titleRes), icon = p.icon, onClick = { onOpen(p) },
                            // a page opened from More keeps More lit beside it
                            selected = p == selected || (p == SettingsPage.MORE && selected in MorePages && !(waiting > 0 && selected == SettingsPage.LINK)),
                            destructive = p == SettingsPage.FORGET,
                        )
                    }
                }
            }
        }
        item(key = "promise") { Footnote(stringResource(R.string.privacy_promise), center = true) }
    }
}

/** One page of Settings. [onOpenPage]: another page, opened from this one (AI and reading links to the reading files). */
@Composable
fun SettingsPageScreen(page: SettingsPage, models: SessionModels, onBack: (() -> Unit)?, onOpenPage: (SettingsPage) -> Unit = {}) {
    when (page) {
        SettingsPage.BACKUP -> BackupScreen(models, onBack)
        SettingsPage.RUNNING -> SetupScreen(models.setup, onBack, onOpenPage)
        SettingsPage.AI_READING -> AiReadingScreen(models.ai, models.controller.models, onBack, onOpenPage)
        SettingsPage.MODELS -> ModelsScreen(models.controller.models, onBack)
        SettingsPage.CALLS_PLACES -> CallsPlacesScreen(models.local, models.privacy, onBack)
        SettingsPage.APPEARANCE -> AppearanceScreen(models.appearance, onBack)
        SettingsPage.ABOUT -> AboutScreen(models, onBack)
        SettingsPage.MORE -> MorePage(onOpenPage, onBack)
        SettingsPage.RETENTION -> RetentionScreen(models, onBack)
        SettingsPage.SOURCES, SettingsPage.PRIVACY, SettingsPage.LINK, SettingsPage.ACTIVITY, SettingsPage.FORGET, SettingsPage.FORGET_DATES ->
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

/** More (D434): one row for each page most people never need. Each opens on top of More, and back comes here. */
@Composable
fun MorePage(onOpen: (SettingsPage) -> Unit, onBack: (() -> Unit)?) {
    LazyTitlePage(title = stringResource(R.string.settings_more), onBack = onBack) {
        item(key = "more") {
            SettingsGroup(first = true, footer = stringResource(R.string.settings_more_body)) {
                for (p in MorePages) ArrowRow(title = stringResource(p.titleRes), icon = p.icon, onClick = { onOpen(p) })
            }
        }
    }
}

/** Old pictures and recordings (D427, on More since D434): the trial run of the retention of originals, counted when shown. */
@Composable
private fun RetentionScreen(models: SessionModels, onBack: (() -> Unit)?) {
    val shots by models.shots.state.collectAsStateWithLifecycle()
    RetentionContent(shots.originals, onBack)
}

/** [RetentionScreen] drawn from the report alone (null: still counting), and so in the screenshots. */
@Composable
internal fun RetentionContent(report: RetentionReport?, onBack: (() -> Unit)?) {
    LazyTitlePage(title = stringResource(R.string.retention_title), onBack = onBack) {
        item(key = "originals") {
            if (report == null) SettingsGroup(first = true) { TextRow(stringResource(R.string.retention_counting)) }
            else OriginalsTrial(report, first = true)
        }
    }
}
